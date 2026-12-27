# Booking Service : Conception technique

## 1. Architecture interne

Architecture en couches, avec séparation stricte entre API, logique métier et persistance.

```
Client / Gateway
      │
      ▼
┌────────────────┐
│  controller    │  REST, validation des entrées, DTO
├────────────────┤
│  service       │  règles métier, transitions, idempotence
├────────────────┤
│  repository    │  Spring Data JPA
├────────────────┤
│  PostgreSQL    │  booking_db (Flyway)
└────────────────┘

Sorties :  client/ (OpenFeign) → Event Service, Customer Service
           messaging/ (Kafka producer / consumer)
           scheduler/ (expiration)
```

### Structure des packages

```
com.ticketflow.booking
├── controller/        BookingController
├── service/           BookingService, BookingExpirationService
├── repository/        BookingRepository
├── domain/            Booking, BookingLine, BookingStatus
├── dto/               CreateBookingRequest, BookingResponse, ErrorResponse...
├── mapper/            BookingMapper
├── client/            EventClient, CustomerClient (OpenFeign + fallbacks)
├── messaging/         producers, consumers, events
├── scheduler/         ExpirationScheduler
├── security/          résolution de l'identité (JWT / profil dev)
├── exception/         exceptions métier, GlobalExceptionHandler
└── config/            Feign, Kafka, OpenAPI
```

### Principes
- **DTO séparés des entités** : les entités JPA ne sont jamais exposées par l'API.
- **Gestion d'erreurs globale** via `@RestControllerAdvice`, réponse `ErrorResponse` structurée, sans stack trace.
- **Identité issue du JWT** : jamais de `customerId` fourni par le client.
- **Base propriétaire** : aucune jointure ni écriture vers les tables d'un autre service.

---

## 2. Modèle de données

### Entité `Booking`

| Champ | Type | Contraintes |
|---|---|---|
| `id` | UUID | PK |
| `customer_id` | UUID | NOT NULL, issu du JWT |
| `event_id` | UUID | NOT NULL |
| `status` | VARCHAR | NOT NULL (`BookingStatus`) |
| `total_amount` | NUMERIC(12,2) | NOT NULL, figé à la création |
| `currency` | CHAR(3) | NOT NULL (ex. `MAD`) |
| `expires_at` | TIMESTAMPTZ | NOT NULL, utile pour `PENDING_PAYMENT` |
| `idempotency_key` | VARCHAR(100) | NOT NULL, **UNIQUE** (par client) |
| `payment_reference` | VARCHAR(100) | nullable, rempli à la confirmation |
| `cancel_reason` | VARCHAR(255) | nullable |
| `version` | BIGINT | verrouillage optimiste |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

### Entité `BookingLine`

| Champ | Type | Contraintes |
|---|---|---|
| `id` | UUID | PK |
| `booking_id` | UUID | FK → `booking.id`, NOT NULL |
| `ticket_tier_id` | UUID | NOT NULL |
| `quantity` | INT | NOT NULL, `>= 1` |
| `unit_price_snapshot` | NUMERIC(12,2) | NOT NULL, prix à la date de réservation |

Relation : un `Booking` possède 1..n `BookingLine`.

### Table de traitement idempotent des événements consommés

| Champ | Type |
|---|---|
| `event_id` | UUID (PK) : identifiant du message Kafka déjà traité |
| `processed_at` | TIMESTAMPTZ |

### Index recommandés
- `UNIQUE (customer_id, idempotency_key)`
- `INDEX (customer_id, created_at DESC)` pour `/me/bookings`
- `INDEX (status, expires_at)` pour le job d'expiration

### Migration Flyway
`src/main/resources/db/migration/V1__init_booking.sql`

---

## 3. Statuts et transitions

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT : création
    PENDING_PAYMENT --> CONFIRMED : PaymentSucceeded
    PENDING_PAYMENT --> EXPIRED : délai dépassé
    PENDING_PAYMENT --> CANCELLED : annulation / PaymentFailed
    CONFIRMED --> CANCELLED : selon politique
    EXPIRED --> [*]
    CANCELLED --> [*]
    CONFIRMED --> [*]
```

| De | Vers | Déclencheur |
|---|---|---|
| `PENDING_PAYMENT` | `CONFIRMED` | `PaymentSucceeded` |
| `PENDING_PAYMENT` | `EXPIRED` | `expires_at` dépassé (scheduler) |
| `PENDING_PAYMENT` | `CANCELLED` | annulation client ou `PaymentFailed` |
| `CONFIRMED` | `CANCELLED` | annulation selon la politique configurée |

**Toute autre transition est refusée** (HTTP 409, code `INVALID_STATE_TRANSITION`). `EXPIRED` et `CANCELLED` sont des états terminaux.

---

## 4. Règles métier

| # | Règle |
|---|---|
| R1 | Quantité par commande limitée (`booking.max-quantity-per-order`, défaut 10) et `>= 1` |
| R2 | Le stock ne devient jamais négatif ; la réservation de capacité est **atomique** |
| R3 | Seuls les événements au statut **publié** et ouverts à la vente sont réservables |
| R4 | Le prix est **figé à la création** (`unit_price_snapshot`, `total_amount`) |
| R5 | Une réservation `PENDING_PAYMENT` expire après `booking.hold-duration` (défaut 15 min) |
| R6 | L'expiration et l'annulation **restituent la capacité** |
| R7 | La confirmation ne se produit **qu'une seule fois** (idempotente) |
| R8 | L'identité vient du JWT ; un client ne voit que **ses** réservations (403/404 sinon) |
| R9 | `Idempotency-Key` : même clé + même corps → même réponse ; même clé + corps différent → 409 |
| R10 | Les événements Kafka consommés sont traités de façon idempotente (déduplication par `event_id`) |
| R11 | Les événements Kafka ne contiennent pas de données personnelles superflues |

---

## 5. Interactions avec les autres services

### 5.1 OpenFeign sortant (synchrone)

Tous les appels ont des **timeouts explicites**, un **circuit breaker** et des **reprises bornées**. Si une dépendance est indisponible : HTTP 503 (`DEPENDENCY_UNAVAILABLE`), sans créer de réservation.

**Event Service** *(contrat proposé, à valider avec le responsable du service)*

| Appel | Usage |
|---|---|
| `GET /api/v1/events/{id}` | Statut de l'événement, catégories de billets, prix, limites |
| `POST /api/v1/internal/events/{id}/capacity/reservations` | Réserver la capacité (atomique) : corps `{bookingId, lines[{ticketTierId, quantity}]}` ; 201, ou 409 `INSUFFICIENT_CAPACITY` / `IDEMPOTENCY_CONFLICT` / `RESERVATION_ALREADY_RELEASED` |
| `DELETE /api/v1/internal/events/{id}/capacity/reservations/{bookingId}` | Libérer la capacité (expiration, annulation) ; 204 sans corps ou 200 avec une confirmation `RELEASED` cohérente |

> **Sémantique de libération convenue avec Event :** une libération arrivée avant la retenue est enregistrée durablement pour le couple `eventId / bookingId` et confirmée par un HTTP 204 sans corps. Une retenue ultérieure avec les mêmes identifiants est refusée par un HTTP 409 `RESERVATION_ALREADY_RELEASED`, que Booking traite comme un refus définitif : la tentative est clôturée (`release_event_id`, `released_at`), aucune nouvelle retenue n'est tentée avec ce `bookingId`, et aucun appel de libération n'est rejoué. Les libérations répétées ne restituent les places qu'une seule fois côté Event. Seuls un HTTP 204 ou un HTTP 200 porteur d'une confirmation `RELEASED` confirment une libération ; tout autre statut (404, 409, 5xx, timeout) la laisse en attente et rejouée par le planificateur de résilience.

**Customer Service** *(contrat convenu avec le responsable Customer)*

| Appel | Usage |
|---|---|
| `GET /api/v1/internal/customers/{customerId}/eligibility` | Vérifier l'existence et l'éligibilité du client |

Le customerId est le UUID du claim sub du JWT utilisateur,
et non l'identifiant métier Long de Customer.

La réponse nominale est `{"customerId":"<uuid>","eligible":true}`.

Booking utilise la registration OAuth2 booking-customer-m2m
avec le client booking-service-m2m, les scopes customer-api
et roles, l'audience customer-service et le rôle realm
customer:eligibility:read.

La réponse doit contenir l'identifiant demandé et un statut
d'éligibilité non nul. En cas de refus ou d'erreur, aucune
nouvelle retenue n'est effectuée.

> Les routes `/internal/**` ne sont **pas exposées** par le Gateway.

### 5.2 Kafka publié

| Topic (proposé) | Événement | Déclencheur |
|---|---|---|
| `booking.created` | `BookingCreated` | création d'une réservation |
| `booking.confirmed` | `BookingConfirmed` | confirmation après paiement |
| `booking.expired` | `BookingExpired` | expiration automatique |
| `booking.cancelled` | `BookingCancelled` *(à valider)* | annulation |

### 5.3 Kafka consommé

| Topic | Événement | Action |
|---|---|---|
| `payment.succeeded` | `PaymentSucceeded` | `PENDING_PAYMENT` → `CONFIRMED` (idempotent) |
| `payment.failed` | `PaymentFailed` | `PENDING_PAYMENT` → `CANCELLED` + libération de capacité |

Les consommateurs sont **idempotents**, avec reprise bornée et une file d'échec (DLT).

> **Politique appliquée pour `payment.succeeded` :** reprise bornée configurable
> (`booking.kafka.payment-retry.backoff-ms`, `booking.kafka.payment-retry.max-attempts`),
> puis publication du message original (valeur, clé, en-têtes et identifiants
> conservés) vers `booking.kafka.topics.payment-succeeded-dlt` (`payment.succeeded-dlt`
> par défaut), dans la même partition. L'offset n'est validé qu'après confirmation
> broker de la publication DLT ; un échec de publication laisse le message non
> acquitté, donc redélivré sans perte. Un message illisible ou une enveloppe
> invalide est non reessayable et rejoint directement le DLT. Le retraitement du
> DLT est contrôlé et manuel : republier la valeur d'origine sur le topic source
> après correction ; l'idempotence Booking (référence de paiement, contrainte
> unique `(booking_id, event_type)` sur l'outbox) interdit toute double
> confirmation ou duplication de `BookingConfirmed`.

> **CorrelationId :** PaymentSucceeded exige un UUID serialise
> sous forme de chaine JSON. Booking valide son format avant
> toute modification metier.
>
> La valeur originale est persistee dans booking_outbox.correlation_id,
> puis transmise dans BookingConfirmed. Les republications conservent
> exactement cette valeur.
>
> Un identifiant absent ou invalide provoque un rejet non reessayable
> vers le DLT. Aucun identifiant de remplacement n'est genere pour
> les messages Kafka invalides.
>
> Les confirmations internes sans correlationId entrant generent
> un UUID lors de la creation de l'enveloppe Outbox.
>
> Le format est convenu avec Ticket Service. La validation avec Payment
> Service et la gestion des anciens messages restent a coordonner.


### 5.4 Format commun des événements (proposition)

```json
{
  "eventId": "7d1f2c0e-5b1a-4e7c-9a3f-0c2b1d4e8f10",
  "eventType": "BookingConfirmed",
  "schemaVersion": 1,
  "occurredAt": "2026-11-11T10:15:30Z",
  "aggregateId": "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b",
  "correlationId": "c9a8b7d6-e5f4-4a3b-9c2d-1e0f9a8b7c6d",
  "payload": {
    "bookingId": "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b",
    "customerId": "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
    "eventId": "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8",
    "totalAmount": 300.00,
    "currency": "MAD",
    "lines": [{ "bookingLineId": "3f9d7e26-493b-4d05-8506-63e22ec4623a", "ticketTierId": "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity": 2 }]
  }
}
```

Clé de partition Kafka : `aggregateId` (ordre garanti par réservation).

`bookingLineId` est l'`id` de la ligne persistée dans Booking (voir §2). Il reste
identique lors d'une nouvelle publication de la même réservation. Ticket utilise
`(bookingId, bookingLineId, unitIndex)` pour émettre un billet par unité sans
doublon. Cet exemple constitue le contrat proposé ; vérifier la sortie du
producteur Booking lors de son implémentation.

---

## 6. Flux principaux

### Création d'une réservation
```
1. Client → Gateway → POST /api/v1/bookings (JWT + Idempotency-Key)
2. Valider la demande et rechercher un rejeu existant.
   - Réservation existante avec même corps : répondre 200.
   - Clé incompatible ou tentative en libération : répondre 409.
3. Customer Service : vérifier l'éligibilité via OAuth2 M2M.
   - Refus métier : 422.
   - Erreur interservices ou indisponibilité : 503.
4. Enregistrer ou retrouver durablement la tentative.
5. Sous verrou de la tentative, revérifier l'idempotence,
   consulter Event et réserver la capacité.
6. Persister Booking, ses lignes et l'événement BookingCreated
   dans la transaction métier.
7. Publier BookingCreated via l'outbox.
8. Répondre 201.
```
Si l'étape 5 réussit mais que la transaction (étape 6) échoue, la capacité est libérée par compensation.

> **Clôture des tentatives refusées :** seul le refus HTTP 409 `RESERVATION_ALREADY_RELEASED` sur une retenue prouve, par enregistrement durable côté Event, qu'aucune retenue ne peut exister ni réapparaître pour ce `bookingId`. Booking clôture alors la ligne `booking_attempt` dans une transaction distincte de celle, annulée, qui porte l'erreur métier : `release_event_id` et `released_at` sont renseignés. Cette clôture interdit toute nouvelle retenue avec le même `bookingId` et retire la tentative des recoveries du planificateur.
>
> Les autres refus définitifs d'Event (`INSUFFICIENT_CAPACITY`, `EVENT_NOT_BOOKABLE`, `EVENT_NOT_FOUND`) ne clôturent rien : une demande antérieure ayant subi un timeout peut encore être en cours côté Event, et une clôture hâtive supprimerait la libération compensatoire. La tentative reste donc éligible à la récupération des tentatives abandonnées, et la libération compensatoire est rejouée jusqu'à la confirmation durable d'Event par HTTP 204 (une retenue tardive étant de toute façon refusée par `RESERVATION_ALREADY_RELEASED`). Il en va de même pour `DEPENDENCY_UNAVAILABLE` (timeout, indisponibilité).
>
> **Concurrence rollback / clôture :** la création et la clôture se sérialisent sur le verrou `FOR UPDATE` de la ligne `booking_attempt`. La clôture reverrouille la tentative puis revérifie l'absence de réservation (`markDefinitivelyClosed` porte en plus une clause SQL `NOT EXISTS` sur `booking`). Une réservation créée par une demande concurrente entre le rollback de la création et la clôture n'est donc jamais clôturée à tort ; réciproquement, une tentative clôturée ne peut plus servir à une nouvelle retenue.

> **Fiabilité de la publication Kafka :** les étapes 6a et 6b sont dans la même transaction PostgreSQL (pattern Outbox). Le relayeur lit la table outbox et publie sur Kafka ; en cas de panne entre la persistance et la publication, le relayeur reprend sans perte. Les consommateurs sont idempotents (déduplication par `event_id` dans `processed_event`). Cette mécanique s'applique à tous les événements publiés (`BookingConfirmed`, `BookingExpired`, `BookingCancelled`). L'implémentation du relayeur est prévue dans une PR dédiée.

### Confirmation
```
Payment Service → Kafka PaymentSucceeded
→ déduplication (event_id)
→ si PENDING_PAYMENT et non expirée : CONFIRMED + publier BookingConfirmed
→ sinon : ignorer / signaler (paiement tardif à traiter, voir points à discuter)
```

### Expiration
```
@Scheduled (toutes les minutes)
→ SELECT PENDING_PAYMENT WHERE expires_at < now() (avec verrou, SKIP LOCKED)
→ EXPIRED + libérer la capacité + publier BookingExpired
```

---

## 7. Sécurité

- Authentification OIDC/JWT (Keycloak) validée côté Gateway **et** côté service.
- Rôle realm `CUSTOMER` requis sur les endpoints clients, extrait de `realm_access.roles` et converti en autorité `ROLE_CUSTOMER` ; 401 sans jeton valide, 403 sans rôle requis.
- `customerId` est extrait du claim `sub` du JWT et correspond à l'identité Keycloak utilisée par l'endpoint d'éligibilité Customer.
- Les appels internes Customer et Event utilisent le compte de service `booking-service-m2m`, avec deux registrations OAuth2 et deux jetons distincts.
- L'accès Customer nécessite l'audience `customer-service` et le rôle `customer:eligibility:read`.
- Les endpoints internes de Notification exigent le client `notification-service-m2m`, le role `booking:notification:read` et une audience `booking-service`.
- Profil `dev` : identité simulée via un en-tête (`X-Dev-Customer-Id`), **interdit hors développement**.
- Autorisation : propriétaire de la réservation uniquement (vérifiée à chaque appel).
- Aucun secret en clair dans le dépôt.

## 8. Gestion des erreurs

Format `ErrorResponse` : `code`, `message`, `timestamp`, `path`, `details[]` (erreurs de validation).

| Code métier | HTTP | Cas |
|---|---|---|
| `VALIDATION_ERROR` | 400 | Corps ou paramètres invalides |
| `UNAUTHORIZED` | 401 | JWT absent ou invalide |
| `FORBIDDEN` | 403 | Réservation d'un autre client |
| `BOOKING_NOT_FOUND` / `EVENT_NOT_FOUND` | 404 | Ressource inconnue |
| `INSUFFICIENT_CAPACITY` | 409 | Stock insuffisant |
| `IDEMPOTENCY_CONFLICT` | 409 | Même clé, corps différent |
| `RESERVATION_ALREADY_RELEASED` | 409 | Tentative déjà libérée durablement côté Event |
| `INVALID_STATE_TRANSITION` | 409 | Transition interdite |
| `EVENT_NOT_BOOKABLE` / `QUANTITY_LIMIT_EXCEEDED` | 422 | Règle de vente non respectée |
| `CUSTOMER_NOT_FOUND` | 422 | Aucun profil Customer associé au sub Keycloak |
| `CUSTOMER_NOT_ELIGIBLE` | 422 | Client non éligible à la réservation |
| `CUSTOMER_AUTHENTICATION_FAILED` | 503 | Échec de l'authentification OAuth2 interservices |
| `DEPENDENCY_UNAVAILABLE` | 503 | Event/Customer Service indisponible |

---

## 9. Choix techniques et points à discuter

| # | Sujet | Proposition | À valider avec |
|---|---|---|---|
| 1 | **Qui décrémente la capacité ?** | Event Service reste propriétaire du stock ; Booking demande la réservation via un endpoint interne atomique | Responsable Event Service |
| 2 | **Verrouillage** | Atomicité de la capacité côté Event Service ; **optimiste** (`@Version`) sur `Booking` ; verrou pessimiste (`SKIP LOCKED`) pour le job d'expiration | Équipe |
| 3 | **Durée de rétention** | 15 minutes, configurable (`booking.hold-duration`) | Équipe |
| 4 | **Paiement tardif** | Si `PaymentSucceeded` arrive après expiration : rembourser ou reconfirmer si la capacité existe encore ? | Responsable Payment Service |
| 5 | **Politique d'annulation / remboursement** | Délai avant l'événement, frais éventuels | Équipe / enseignant |
| 6 | **Format et noms des topics Kafka** | Format du §5.4, topics `domaine.evenement` | Toute l'équipe |
| 7 | **Type des identifiants** | UUID partout (alternative : `Long`) | Toute l'équipe |
| 8 | **Initiation du paiement** | Qui crée le `PaymentAttempt` : le client via Payment Service, ou Booking après création ? | Responsable Payment Service |
| 9 | **Identité en développement** | Profil `dev` avec en-tête simulé jusqu'à Keycloak | Équipe |
| 10 | **Version de Java** | Alignement 17 / 21 | Équipe |

---

## 10. Tests prévus

- Unitaires : règles de transition, calcul du total, idempotence.
- Concurrence : N réservations simultanées sur une capacité limitée, sans surréservation.
- Intégration : PostgreSQL via Testcontainers, Kafka embarqué ou Testcontainers.
- Contrat : clients Feign contre un mock (WireMock) des services Event et Customer.

## Saga d'annulation collective - Implémentation et validation

### Déroulement

1. Booking consomme EventCancellationRequested et enregistre
   une Saga PENDING identifiée par cancellationId.
2. Le verrou transactionnel par eventId sérialise la création,
   la confirmation et les opérations d'annulation.
3. Les réservations éligibles passent au statut CANCELLED.
4. Les destinataires des réservations confirmées sont conservés
   avant leur changement de statut.
5. Les opérations de libération et de compensation financière
   sont enregistrées durablement.
6. Les workers rejouent les opérations de libération non terminées.
7. Lorsque les réservations et les libérations sont traitées,
   Booking marque la Saga COMPLETED et écrit son message Outbox.
8. Le publisher émet BookingEventCancellationCompleted.

### Persistance

| Migration | Responsabilité |
|---|---|
| V10 | Saga et liste persistante des destinataires |
| V11 | Outbox de finalisation de la Saga |
| V12 | Demandes de remboursement par référence de paiement |
| V13 | Verrou transactionnel par événement |
| V14 | Compensations des paiements sans référence connue |

La création des messages Outbox et les transitions métier
correspondantes sont réalisées dans les transactions PostgreSQL.

### Paiements tardifs et compensation

Un PaymentSucceeded reçu après le début de l'annulation ne peut
pas confirmer une réservation encore en attente.

Les paiements tardifs nécessitant une revue sont enregistrés
avec le motif LATE_PAYMENT.

Les commandes PaymentRefundRequested possèdent une enveloppe
versionnée et contiennent :

- requestId : identifiant durable de la demande ;
- cancellationId : identifiant de la Saga ;
- bookingId : identifiant de la réservation ;
- paymentId : UUID du paiement, lorsqu'il est connu.

La clé Kafka est bookingId.

La déduplication durable conserve le requestId lors des rejeux
d'une même opération.

Les commandes avec et sans paymentId peuvent cependant avoir
des requestId différents. Payment Service doit empêcher un
double remboursement effectif du même paiement.

Les références de paiement transmises au publisher de remboursement
doivent être des UUID compatibles avec le contrat Payment.

Le traitement idempotent des résultats PaymentRefunded et PaymentRefundFailed
est implémenté dans Booking. La validation avec Payment Service reste nécessaire.
La finalisation de la Saga n'attend pas le remboursement financier effectif.

### Intégration Notification et Ticket

La liste des destinataires confirmés reste disponible après
annulation des réservations et finalisation de la Saga.

L'accès interne paginé aux destinataires nécessite une Saga COMPLETED
et les autorisations OAuth2 M2M prévues.

BookingCancelled transporte le cancellationId pour une annulation
collective. Sa consommation effective par Ticket Service reste
à valider avec le responsable du service.

Notification Service doit attendre l'annulation définitive émise
par Event Service avant de traiter les notifications collectives.

### Fiabilité Kafka

- Clé eventId pour les messages de coordination de la Saga,
  correspondant à l'identifiant métier de l'événement.
- Clé bookingId pour BookingCancelled et PaymentRefundRequested.
- Validation de l'enveloppe, de schemaVersion et de la clé entrante.
- Erreur de contrat non réessayable : transfert vers le DLT.
- Erreur temporaire : nouvelles tentatives bornées.
- Publication Outbox confirmée par Kafka avant marquage published_at.
- Configuration du gestionnaire d'erreurs selon les listeners activés.

Le test d'intégration a détecté puis permis de corriger l'utilisation
du DefaultErrorHandler standard au lieu du gestionnaire personnalisé.

### Validation du 26 décembre 2026

| Domaine | Résultat |
|---|---|
| Enregistrement et finalisation | Validé |
| Rollback transactionnel | Validé |
| Annulation des réservations | Validé |
| Conservation des destinataires | Validé |
| Paiements tardifs et rejeu | Validé |
| Publication des demandes de compensation | Validé |
| Concurrence PostgreSQL réelle | Validé |
| Récupération des tentatives abandonnées | Validé |
| Kafka embarqué et PostgreSQL | Validé |
| Mauvaise clé Kafka et JSON invalide | Validé |
| Routage vers le DLT d'annulation | Validé |
| Libération distante réelle de capacité | À valider collectivement |
| Remboursement réel par Payment Service | À valider collectivement |
| Invalidation des tickets | À valider collectivement |
| Notification collective réelle | À valider collectivement |

Suite Maven : 166 tests recensés, 162 réussis, 4 ignorés,
0 échec, 0 erreur, BUILD SUCCESS.

Les tests distinguent les publications Kafka réelles sur un broker
embarqué et les appels interservices simulés. Ils ne constituent
pas une validation de bout en bout de tous les microservices.

## Compensation des paiements tardifs et suivi des remboursements

### Paiements tardifs hors annulation collective

Un PaymentSucceeded recu pour une reservation expiree ou annulee
est conserve dans booking_payment_review avec le motif LATE_PAYMENT.

Lorsque le paiement possede un identifiant UUID valide et ne releve
pas d'une annulation collective, une demande de remboursement est
enregistree dans booking_late_payment_refund au sein de la meme
transaction PostgreSQL.

Une contrainte unique sur payment_id protege contre la creation
de demandes tardives multiples pour le meme paiement.

Les conflits PAYMENT_ALREADY_ASSIGNED et DIFFERENT_PAYMENT
ne declenchent pas automatiquement cette compensation.

Les anciens enregistrements LATE_PAYMENT ne sont pas automatiquement
rejoues par la migration V16. Leur regularisation doit etre coordonnee.

### Transactional Outbox

LatePaymentRefundPublisher publie PaymentRefundRequested sur le
topic payment.refund.requested avec bookingId comme cle Kafka.

Le message conserve durablement :

- eventId et requestId stables.
- bookingId.
- paymentId.
- correlationId.
- reason = LATE_PAYMENT.

Le champ cancellationId est absent hors annulation collective.

La demande est marquee publiee uniquement apres confirmation Kafka.
Un echec de publication laisse la demande disponible pour reprise.

### Resultats des remboursements

PaymentRefundResultListener consomme les evenements PaymentRefunded
et PaymentRefundFailed, puis delegue la persistance a
PaymentRefundResultService.

Les resultats sont valides par rapport aux demandes existantes :
reservation, paiement, annulation eventuelle et correlationId.

La table booking_payment_refund_result conserve :

- requestId et paymentId.
- eventId.
- bookingId.
- cancellationId lorsque applicable.
- correlationId.
- status REFUNDED ou FAILED.
- failureCode lorsque applicable.
- Dates de reception et de production.

Les rejeux identiques ne creent aucun nouveau resultat.
Un resultat contradictoire ne remplace pas le resultat existant.

Les messages invalides sont diriges vers leur DLT.
Les erreurs temporaires beneficient des retries Kafka configures.

### Responsabilites de Booking et Payment

Booking assure la persistance et le suivi des demandes et resultats.

Payment garantit un seul remboursement integral effectif par paymentId,
meme lorsque plusieurs requestId concernent le meme paiement.

Une demande sans paymentId peut etre conservee par Payment en attente
d'un paiement tardif.

Les resultats de plusieurs demandes concernant le meme paiement peuvent
etre suivis independamment dans Booking sans representer plusieurs
remboursements financiers.

La Saga collective ne doit pas attendre le remboursement financier
effectif avant sa finalisation lorsque les demandes de compensation
sont durablement enregistrees.

La Saga collective reste desactivee par defaut jusqu'a validation
avec Event, Booking, Payment, Ticket et Notification.
