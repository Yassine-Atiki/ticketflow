# Booking Service

Microservice de **réservation** de la plateforme TicketFlow.
Il gère le cycle de vie des réservations : création, contrôle de disponibilité, retenue temporaire, expiration, confirmation et annulation.

> Statut : fonctionnalités Booking implémentées et testées ; intégrations Customer, Event et Ticket validées dans les scénarios isolés décrits ci-dessous. Payment réel et Saga collective restent à valider (voir [DESIGN.md](DESIGN.md) et [openapi.yml](openapi.yml)).

---

## 1. Rôle et responsabilités

- Gérer les réservations des clients.
- Vérifier la disponibilité des places et **empêcher la surréservation**.
- Gérer les **réservations temporaires** (statut `PENDING_PAYMENT`), leur **expiration** et leur **confirmation**.
- Publier les événements métier de réservation sur Kafka (`BookingCreated`, `BookingConfirmed`, `BookingExpired`).
- Réagir aux résultats de paiement (`PaymentSucceeded`, `PaymentFailed`).

**Ce que le service ne fait pas** : il ne gère pas les événements/capacités du catalogue (Event Service), ni les paiements (Payment Service), ni l'émission des billets (Ticket Service), ni l'envoi des notifications (Notification Service).

## 2. Fonctionnalités

| # | Fonctionnalité | Priorité | État |
|---|---|---|---|
| 1 | Créer une réservation (`PENDING_PAYMENT`, durée limitée) | P1 | Implémentée et validée en HTTP réel |
| 2 | Vérifier la capacité de façon atomique | P1 | Implémentée et validée avec Event |
| 3 | Calculer et figer le prix (snapshot) | P1 | Implémentée et testée |
| 4 | Expirer automatiquement les réservations non payées | P1 | Implémentée et validée avec Event |
| 5 | Confirmer une réservation après paiement réussi (une seule fois) | P1 | Implémentée et testée avec paiement simulé |
| 6 | Annuler une réservation selon la politique | P2 | Implémentée et testée ; Saga collective à valider |
| 7 | Lister mes réservations (`/api/v1/me/bookings`) | P1 | Implémentée et testée |
| 8 | Consulter le détail d'une réservation (propriétaire uniquement) | P1 | Implémentée et testée |
| 9 | Idempotence de la création via l'en-tête `Idempotency-Key` | P1 | Implémentée et validée en HTTP réel |
| 10 | Publication / consommation d'événements Kafka | P1 | Implémentée ; confirmation Kafka validée avec Ticket |

## 3. Technologies

| Domaine | Technologie |
|---|---|
| Langage | Java 21 |
| Framework | Spring Boot 4.x, Spring Cloud |
| Persistance | Spring Data JPA, PostgreSQL 17 (`booking_db`) |
| Migrations | Flyway |
| Appels synchrones | OpenFeign |
| Résilience | Resilience4j (timeouts, circuit breaker, retry borné) |
| Asynchrone | Apache Kafka (Spring for Apache Kafka) |
| Découverte / config | Eureka Client, Spring Cloud Config Client |
| Documentation API | springdoc-openapi (Swagger UI) |
| Observabilité | Spring Boot Actuator |
| Tests | JUnit 5, Spring Boot Test, Testcontainers |

## 4. Dépendances avec les autres microservices

| Service | Type | Utilisation |
|---|---|---|
| **Event Service** | OpenFeign (sortant) | Lire l'événement, les catégories de billets et les prix ; réserver / libérer la capacité |
| **Customer Service** | OpenFeign (sortant) | Valider l'existence et l'éligibilité du client |
| **Payment Service** | HTTP M2M entrant + Kafka entrant | Lecture interne d'une réservation avant paiement ; consommation de `PaymentSucceeded` et `PaymentFailed` |
| **Ticket Service** | Kafka (sortant) | Consomme `BookingConfirmed` pour émettre les billets |
| **Notification Service** | Kafka (sortant) | Consomme `BookingConfirmed`, `BookingExpired`, etc. |
| **API Gateway** | Routage | Expose `/api/v1/bookings/**` et `/api/v1/me/bookings/**` |
| **Eureka / Config Server** | Infrastructure | Enregistrement et configuration |

## 5. Configuration et lancement

### Prérequis

Depuis la racine du dépôt, démarrer PostgreSQL et Kafka avec Docker Desktop.

```powershell
docker compose -f infra/docker-compose.yml up -d --wait postgres kafka
```

Démarrer Eureka et Config Server depuis IntelliJ, ou lancer les commandes suivantes dans deux terminaux séparés avec le JDK 21.

```powershell
.\mvnw.cmd -pl services/discovery-server spring-boot:run
.\mvnw.cmd -pl services/config-server spring-boot:run
```

Si le dépôt de configuration requiert une authentification, fournir au processus Config Server les variables `SPRING_CLOUD_CONFIG_SERVER_GIT_USERNAME` et `SPRING_CLOUD_CONFIG_SERVER_GIT_PASSWORD` avec des identifiants GitHub autorisés.

Config Server charge les paramètres de Booking depuis `booking-service.yml`, sur la branche `main` de `ticketflow-config`. Vérifier que `http://localhost:8888/booking-service/default` renvoie ce fichier dans `propertySources` avant de lancer Booking.

### Lancement depuis IntelliJ ou Maven

Configurer `BOOKING_DB_USER` et `BOOKING_DB_PASSWORD` avec les identifiants de la base de développement créée par Compose. Depuis IntelliJ, exécuter `BookingServiceApplication` avec ces variables et le JDK 21. En terminal, définir les mêmes variables dans la session puis lancer le service depuis la racine.

```powershell
.\mvnw.cmd -pl services/booking-service spring-boot:run
```

L'import Config Server est obligatoire. `CONFIG_SERVER_URL` vaut par défaut `http://localhost:8888`. La configuration distante utilise PostgreSQL sur `127.0.0.1:5433`, Kafka sur `localhost:9092` et Eureka sur `localhost:8761`.

### Lancement de Booking dans Docker

Laisser Config Server et Eureka démarrés sur l'hôte. Compose les joint via `host.docker.internal` et utilise les noms de services `postgres` et `kafka` pour les connexions internes.

```powershell
docker compose -f infra/docker-compose.yml up -d --build booking-service
```

### Vérifications

- Santé de Booking sur `http://localhost:8083/actuator/health`.
- Instance `BOOKING-SERVICE` au statut `UP` sur `http://localhost:8761/eureka/apps/BOOKING-SERVICE`.
- Swagger UI sur `http://localhost:8083/swagger-ui/index.html` et contrat statique sur `http://localhost:8083/openapi.yml`.

Le test de démarrage tourne avec H2 en mémoire et sans Config Server, Eureka ou Kafka.

```powershell
.\mvnw.cmd -B -ntp -pl services/booking-service -am verify
```

## 6. API (résumé)

| Méthode | Endpoint | Description |
|---|---|---|
| POST | `/api/v1/bookings` | Créer une réservation |
| GET | `/api/v1/bookings/{id}` | Détail (propriétaire uniquement) |
| GET | `/api/v1/me/bookings` | Mes réservations (paginé) |
| POST | `/api/v1/bookings/{id}/cancel` | Annuler une réservation |

Contrat complet : [openapi.yml](openapi.yml).

### Lecture interne par Payment Service

Payment lit une réservation avec `GET /api/v1/internal/bookings/{id}`. La réponse
est un DTO limité à `id`, `customerId`, `status`, `totalAmount`, `currency` et
`expiresAt`; l'entité JPA et ses lignes ne sont pas exposées. L'appel exige un
jeton client-credentials dont l'identité `azp` (ou `client_id`) est
`payment-service-m2m` et dont l'audience est `booking-service`. Le client demande
le scope `booking-api`. La validation de signature, d'émetteur et d'expiration
reste assurée par le resource server configuré centralement. Le realm examiné ne
définit pas de rôle Payment Booking distinct. Cette route est interne et ne doit
pas être publiée par la Gateway.

### Contrat de capacité Event (retenue / libération)

- Retenue : `POST /api/v1/internal/events/{id}/capacity/reservations` ; refus `409 INSUFFICIENT_CAPACITY`, `409 IDEMPOTENCY_CONFLICT` et `409 RESERVATION_ALREADY_RELEASED`.
- Libération : `DELETE /api/v1/internal/events/{id}/capacity/reservations/{bookingId}` ; confirmée uniquement par un `204` sans corps ou un `200` portant une confirmation `RELEASED` cohérente. Tout autre statut (`404`, `409`, `5xx`) laisse la libération en attente et rejouée (`booking.release-retry`).
- `RESERVATION_ALREADY_RELEASED` reçu sur une retenue clôture définitivement la tentative (`booking_attempt.release_event_id`, `released_at`) : plus aucune retenue ni libération n'est rejouée pour ce `bookingId`.
- `INSUFFICIENT_CAPACITY`, `EVENT_NOT_BOOKABLE` et `EVENT_NOT_FOUND` ne clôturent pas la tentative : la libération compensatoire est conservée jusqu'à la confirmation durable d'Event par `204`, car une demande antérieure ayant subi un timeout peut encore être en cours.
- La clôture et la création se sérialisent sur le verrou de ligne `booking_attempt` ; la clôture revérifie l'absence de réservation avant de s'appliquer, et `markReleasePending` / `markDefinitivelyClosed` portent une clause SQL `NOT EXISTS` sur `booking`.

### Sécurité des endpoints

Les endpoints clients (`POST /api/v1/bookings`, `GET /api/v1/bookings/{id}`,
`GET /api/v1/me/bookings`, `POST /api/v1/bookings/{id}/cancel`) exigent un JWT
Keycloak valide portant le rôle realm `CUSTOMER` (`realm_access.roles`, converti
en autorité `ROLE_CUSTOMER`). L'identité du client reste le claim `sub`. Sans jeton
ou avec un jeton invalide : `401` ; sans rôle `CUSTOMER` : `403`. Les endpoints
techniques (`/actuator/health`, Swagger UI, `/v3/api-docs/**`, `/openapi.yml`)
restent publics et toute autre route est refusée. La validation issuer/audience/
signature reste portée par la configuration OAuth2 du dépôt de configuration.

> Les routes internes Notification disposent de leurs propres autorisations M2M. Les routes clients conservent l'exigence ROLE_CUSTOMER et les routes non autorisees restent refusees.

### Consommateur `payment.succeeded` : reprise bornée et DLT

Le consommateur applique une reprise bornée : `booking.kafka.payment-retry.backoff-ms`
(délai entre tentatives) et `booking.kafka.payment-retry.max-attempts` (nombre de
reprises) ; en cas d'épuisement, le message est publié sur
`booking.kafka.topics.payment-succeeded-dlt` (`payment.succeeded-dlt` par défaut),
dans la même partition, avec sa valeur, sa clé et ses en-têtes d'origine
(`kafka_dlt-original-topic`, `kafka_dlt-exception-message`, etc.). L'offset
d'un message en échec n'est validé qu'après confirmation broker de la publication
dans le DLT ; si cette publication échoue, le message reste non acquitté et sera
redélivré au redémarrage du consommateur. Un message illisible ou une enveloppe
`PaymentSucceeded` invalide est une erreur non reessayable : il rejoint
directement le DLT, sans reprise. Le topic DLT doit exister et rester surveillé.

**Retraitement contrôlé du DLT** : après correction de la cause, relire le message
du DLT (valeur et clé d'origine, `correlationId` et `eventId` conservés) et le
republier tel quel sur `payment.succeeded` avec la même clé de partition. Booking
étant idempotent (référence de paiement, contrainte unique `(booking_id, event_type)`
sur l'outbox), une reinjection unique ou répétée ne produit ni double confirmation
ni second `BookingConfirmed`.

### Propagation du correlationId

Le contrat PaymentSucceeded exige un correlationId au format UUID,
serialise sous forme de chaine JSON.

Booking valide cet identifiant avant tout traitement metier.
Un identifiant absent, vide ou non conforme est traite comme une
erreur non reessayable et le message original est conserve dans le DLT.

La valeur recue est conservee sans modification dans :

- booking_outbox.correlation_id ;
- l'enveloppe BookingConfirmed ;
- les republications de cette meme enveloppe.

Les confirmations internes sans identifiant entrant utilisent un
nouvel UUID, persiste une seule fois dans l'Outbox.

Aucun UUID de remplacement n'est genere pour un message Kafka invalide.

Le contrat UUID est convenu avec Ticket Service. Sa validation finale
avec Payment Service reste necessaire avant l'integration collective.

Les anciens messages Kafka contenant un identifiant non conforme
doivent faire l'objet d'un traitement coordonne avec Payment.
Un rejeu a l'identique ne corrige pas un identifiant invalide.

Les contrats de correlation des autres evenements, notamment ceux
de la Saga collective, restent distincts de cette correction.


### Vérification de l'éligibilité Customer

Avant toute nouvelle retenue de places, Booking vérifie
l'éligibilité du client auprès de Customer Service via OpenFeign.

Endpoint interne :

`GET /api/v1/internal/customers/{customerId}/eligibility`

Le customerId correspond au claim sub du JWT utilisateur.

| Réponse Customer | Résultat Booking |
|---|---|
| 200 avec eligible=true | Poursuite de la réservation |
| 200 avec eligible=false | 422 CUSTOMER_NOT_ELIGIBLE |
| 404 | 422 CUSTOMER_NOT_FOUND |
| 401 ou 403 | 503 CUSTOMER_AUTHENTICATION_FAILED |
| Timeout, 5xx ou réponse invalide | 503 DEPENDENCY_UNAVAILABLE |

Un refus Customer empêche toute nouvelle retenue auprès d'Event.
Un rejeu d'une réservation existante ne nécessite pas de nouvel
appel Customer. Les compensations des anciennes tentatives restent
indépendantes de la disponibilité de Customer.

#### Authentification interservices

Le client technique booking-service-m2m est partagé, avec deux
registrations OAuth2 distinctes :

- booking-m2m : scope event-api, audience event-service.
- booking-customer-m2m : scopes customer-api et roles,
  audience customer-service, rôle customer:eligibility:read.

Les deux registrations utilisent client_credentials et
client_secret_basic. Le secret est fourni par la variable
BOOKING_M2M_CLIENT_SECRET.

## 7. Documentation associée

- [DESIGN.md](DESIGN.md) : conception technique détaillée
- [openapi.yml](openapi.yml) : contrat OpenAPI

## 8. Règles de contribution

- Branche de contribution actuelle : `feature/booking-notification-integration` (PR #23 vers `develop`).
- Aucun mot de passe, token ou fichier `.env` dans Git.
- Aucun accès direct aux tables d'un autre service.

## Saga d'annulation collective

Booking Service prend en charge l'annulation collective d'un événement
à la réception de `EventCancellationRequested`.

### Fonctionnalités implémentées

- Enregistrement idempotent de la demande d'annulation.
- Blocage des nouvelles réservations pour un événement en annulation.
- Annulation des réservations CONFIRMED et PENDING_PAYMENT.
- Conservation des destinataires confirmés avant compensation.
- Libération durable des capacités réservées.
- Récupération des tentatives de réservation non finalisées.
- Enregistrement et publication des demandes de remboursement.
- Gestion des paiements tardifs sans reconfirmation.
- Finalisation après libération des capacités.
- Publication transactionnelle via le pattern Outbox.
- Gestion de la concurrence par verrou PostgreSQL.
- Retry borné et routage des messages invalides vers le DLT.

### Configuration

La Saga est désactivée par défaut.

Pour l'activer dans un environnement d'intégration coordonné :

    BOOKING_EVENT_CANCELLATION_ENABLED=true

La configuration centrale définit les topics, le groupe consommateur,
les intervalles de traitement et le délai des nouvelles tentatives.

### Topics Kafka

| Topic | Message | Direction |
|---|---|---|
| event.cancellation.requested | EventCancellationRequested | Consommation |
| booking.cancelled | BookingCancelled | Publication |
| payment.refund.requested | PaymentRefundRequested | Publication |
| booking.event-cancellation.completed | BookingEventCancellationCompleted | Publication |
| event.cancellation.requested-dlt | Messages d'annulation en échec | Publication |

### Validation technique

Date : 26 décembre 2026.

| Indicateur | Résultat |
|---|---:|
| Tests recensés | 166 |
| Tests réussis | 162 |
| Échecs | 0 |
| Erreurs | 0 |
| Tests ignorés | 4 |

Commande : `mvn clean verify`.

Résultat : BUILD SUCCESS.

Les validations comprennent PostgreSQL 17, les 14 migrations Flyway,
Kafka embarqué, les transactions concurrentes, les rejeux idempotents
et le routage vers le DLT.

### Limites d'intégration

Les appels distants de libération de capacité sont simulés dans
les nouveaux tests Saga.

La publication des commandes de remboursement est validée,
mais aucun remboursement réel n'a été exécuté.

L'activation collective reste soumise à la validation des contrats
et des consommateurs Event, Payment, Ticket et Notification.

## Remboursements des paiements tardifs et suivi des compensations

Booking enregistre durablement les demandes de remboursement des
paiements recus apres expiration ou annulation individuelle d'une
reservation, independamment de la Saga collective.

La migration Flyway V16 introduit :

- booking_late_payment_refund : demandes de remboursement tardif.
- booking_payment_refund_result : suivi durable des resultats.

### Configuration centralisee

| Variable d'environnement | Valeur par defaut |
|---|---|
| BOOKING_LATE_PAYMENT_REFUND_ENABLED | false |
| BOOKING_LATE_PAYMENT_REFUND_PUBLISHER_DELAY | PT5S |
| BOOKING_REFUND_RESULT_ENABLED | false |
| BOOKING_EVENT_CANCELLATION_ENABLED | false |

La persistance des demandes tardives reste active meme lorsque
les publishers et consommateurs Kafka sont desactives.

### Topics Kafka

| Topic | Responsabilite |
|---|---|
| payment.refund.requested | Publication des demandes |
| payment.refunded | Reception des remboursements reussis |
| payment.refund.failed | Reception des echecs definitifs |
| payment.refunded-dlt | Messages de succes non traitables |
| payment.refund.failed-dlt | Messages d'echec non traitables |

Le groupe de consommation est booking-service-refund-results.

Les parametres de retry existants sont reutilises.
Les DLT doivent disposer d'au moins autant de partitions que
leurs topics sources respectifs.

Ne pas activer les echanges de remboursement avant la validation
du contrat avec Payment Service.

### Validation

Les tests automatises couvrent :

- La persistance des demandes tardives.
- La publication transactionnelle et les rejeux.
- La reception idempotente des resultats.
- Les erreurs definitives et leurs codes.
- Les deux demandes distinctes pour un meme paiement.
- Les messages recus dans le desordre.
- Le routage vers les DLT.
- Kafka embarque et PostgreSQL Testcontainers.
- Le fonctionnement sans activation de la Saga collective.

Les reponses Payment sont simulees dans les tests Booking.
L'integration avec le veritable Payment Service reste necessaire.

### Contrat Payment valide le 31 decembre 2026

Le remboursement d'un paiement encaisse est declenche uniquement
par une demande Booking `PaymentRefundRequested`.

- `requestId` doit correspondre a une demande Booking persistante.
- `bookingId`, `correlationId` et `cancellationId` doivent correspondre
  a la demande d'origine.
- `PaymentRefunded` et `PaymentRefundFailed` exigent un `paymentId`.
- `LATE_PAYMENT` exige un `paymentId`.
- Une compensation sans paiement resolu est terminee sans resultat
  Kafka lorsque la reservation est annulee ou expiree.
- Si un paiement est ensuite identifie, son remboursement fait
  l'objet d'une compensation avec un `paymentId`.
- Le rejeu ne doit pas provoquer de double remboursement.
- `BookingCancelled` et `BookingExpired` ne declenchent plus
  directement le remboursement d'un paiement encaisse.

La finalisation de la Saga Booking attend l'annulation des
reservations et la liberation des places, mais pas le resultat
du remboursement financier.

Les migrations a publier restent V1 a V16.
La migration experimentale V17 n'est pas retenue.

## Bilan de validation — 29 décembre 2026

Suite Booking au commit `a6f54b7` : **189 tests recensés, 185 réussis, 4 ignorés, 0 échec, 0 erreur (BUILD SUCCESS)**. Les tests live conditionnels sont distincts de cette suite. Le schéma isolé Booking utilise les migrations Flyway V1 à V16.

| Scénario isolé | Résultat observé |
|---|---|
| Booking–Customer, éligibilité OAuth2 M2M | HTTP 200, client éligible |
| Création de réservation via HTTP | 201 ; capacité Event 50 → 49 |
| Rejeu même clé et même payload | 200, même réservation, capacité 49, aucune nouvelle ligne ni retenue |
| Client inconnu | 422 `CUSTOMER_NOT_FOUND`, aucune écriture métier |
| Customer indisponible | 503 `DEPENDENCY_UNAVAILABLE`, aucune écriture métier |
| JWT Event présenté à Booking | 401, aucune écriture métier ; le jeton portait aussi un rôle ORGANIZER |
| Expiration d'une réservation ancienne | `EXPIRED`, retenue libérée, capacité 49 → 50, une ligne `BookingExpired` non publiée |
| Confirmation Kafka avec Ticket réel | Paiement simulé, deux billets émis avec le même `bookingLineId` et des index distincts |
| Rejeu de la confirmation chez Ticket | Aucun doublon ; UUID des deux billets inchangés |

La preuve HTTP/SQL de création, rejeu et refus est conservée dans le rapport local `booking-customer-live-evidence-20261229112628-1e703c3e93d14f7c8b7d256444362680.json`. Le test Booking–Ticket utilise une confirmation produite par Booking via Kafka, mais **pas** un paiement réel. Les annulations Ticket ont été vérifiées avec des messages synthétiques distincts de la Saga collective.

Restent à valider : Payment réel, remboursements, livraison des résultats de remboursement et Saga collective coordonnée. Les fonctionnalités désactivées par défaut restent protégées par leurs indicateurs de configuration. L'éligibilité d'un événement dont la date de fin est passée malgré le statut `PUBLISHED` est un point de contrat à clarifier ; les tests de création utilisent un événement futur.

## Validation Booking-Payment - 31 decembre 2026

- Booking : 196 tests, 192 reussis, 4 ignores,
  aucun echec ni erreur.
- Payment commit `9e135f2` : 43 tests reussis sur 43, aucun echec ni erreur.
- Trois tests de non-regression protegent le contrat strict
  des resultats de remboursement.
- Port Payment : 8086, valide dans la configuration centrale.
- Les integrations live precedentes ont ete validees avec
  Payment `c1f607b` dans un environnement isole.
- La validation live du nouveau contrat `9e135f2` et la Saga
  collective restent a effectuer.

Voir [BOOKING_PAYMENT_VALIDATION.md](BOOKING_PAYMENT_VALIDATION.md)
pour le bilan detaille.
