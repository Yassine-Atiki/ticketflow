
# Payment Service — Technical Design

## 1. Objectif

Le Payment Service gère le cycle de vie des tentatives de paiement associées aux réservations TicketFlow.

Il sépare les règles métier de paiement des fournisseurs externes.

Ses responsabilités principales sont :

- Initier une tentative de paiement.
- Suivre le statut d'un paiement.
- Simuler un paiement dans un environnement de démonstration.
- Gérer les annulations. Les compensations de remboursement passent par Kafka.
- Publier les résultats métier via Kafka.

Le service ne stocke jamais les numéros de cartes bancaires.

## 2. Architecture interne

Architecture en couches :

```text
Payment Service
│
├── controllers/
│   └── PaymentController
│
├── service/
│   ├── PaymentService
│   ├── PaymentRefundCompensationService
│   ├── PaymentOutboxService
│   ├── PaymentOutboxPublisher
│   ├── PaymentRefundRequestedListener
│   └── BookingLifecycleListener
│
├── repos/
│   ├── PaymentRepo
│   ├── PaymentOutboxRepo
│   ├── PaymentRefundRequestRepo
│   └── PaymentBookingCompensationRepo
│
├── entities/
│   ├── Payment
│   ├── PaymentOutbox
│   ├── PaymentRefundRequest
│   └── PaymentBookingCompensation
│
├── dto/
│   ├── PaymentRequest
│   ├── PaymentResponse
│   ├── SimulatePaymentRequest
│   └── RefundRequest
│
├── client/
│   ├── BookingClient
│   └── BookingFeignConfig
│
├── config/
│   ├── PaymentSecurityConfiguration
│   ├── PaymentKafkaErrorConfiguration
│   └── PaymentFlywaySchemaConfiguration
│
└── exceptions/
    └── ApiExceptionHandler
```

Cette structure décrit l'implémentation actuelle. Les webhooks et l'adaptateur prestataire restent une évolution ultérieure.

## 3. Modèle de données

### Entité : Payment

| Attribut | Type | Description |
|---|---|---|
| id | UUID | Identifiant du paiement |
| customerId | UUID | Sujet JWT du payeur |
| bookingId | UUID | Référence de réservation |
| activeBookingId | UUID | Réservation encore tenue ; unique tant que le paiement est ouvert ou encaissé |
| payerName | String | Nom affiché, issu du jeton |
| amount | BigDecimal | Montant lu depuis Booking |
| refundedAmount | BigDecimal | Montant déjà compensé |
| currency | String | Devise lue depuis Booking |
| status | Enum | Statut du paiement |
| provider | String | `SIMULATED` par défaut |
| idempotencyKey | String | Clé d'idempotence unique |
| correlationId | String | Corrélation de la tentative |
| createdAt | Instant | Date de création |
| updatedAt | Instant | Dernière modification |

Le schéma est créé par Flyway (`V1` à `V5`). Hibernate valide le schéma. Les tables associées sont `payment_outbox`, `payment_refund_requests`, `payment_refund_operations`, `payment_booking_compensations` et `payment_processed_event`.

### Statuts

Statuts de paiement :

- PENDING
- SUCCEEDED
- FAILED
- CANCELLED
- PARTIALLY_REFUNDED
- REFUNDED

Statuts d'une demande de compensation Kafka :

- WAITING
- COMPLETED
- FAILED

Les transitions sont contrôlées par le service métier. Un remboursement manuel HTTP répond 403.

## 4. Règles métier

1. Un paiement doit être associé à une réservation valide.
2. Le montant doit être strictement positif.
3. Le montant et la devise doivent être cohérents avec les informations validées de la réservation.
4. Le montant définitif ne doit pas être fourni librement par le client : il doit être vérifié auprès de Booking Service.
5. Une même demande idempotente ne doit pas créer plusieurs effets de paiement.
6. Un paiement réussi ne doit pas être marqué comme échoué par une nouvelle requête.
7. La simulation est autorisée uniquement dans un environnement de démonstration.
8. Les callbacks externes doivent être authentifiés et vérifiés.
9. Un paiement n'entraîne pas directement la création d'un billet : Booking Service coordonne la confirmation de réservation.
10. Un remboursement ne peut pas dépasser le montant restant remboursable.
11. Les remboursements partiels et multiples doivent être contrôlés.

## 5. Communication interservices

### Communication synchrone

Payment lit Booking avec OpenFeign :

- `GET /api/v1/internal/bookings/{id}`
- Jeton client-credentials `payment-service-m2m`, audience `booking-service`, scope `booking-api`
- Réponse : `id`, `customerId`, `status`, `totalAmount`, `currency`, `expiresAt`

Payment vérifie l'existence, le statut payable, le propriétaire, le montant et la devise. Timeouts Feign : connexion 1 s, lecture 2 s. Un fallback n'invente pas une réservation.

Payment Service n'accède pas à la base de données de Booking Service. L'endpoint interne appartient à Booking et est disponible sur `develop`. Un `404` métier n'ouvre pas le circuit breaker.

### Communication asynchrone

Kafka permet de publier les résultats métier.

Événements publiés par l'outbox :

- PaymentSucceeded (`payment.succeeded`)
- PaymentFailed (`payment.failed`)
- PaymentRefunded (`payment.refunded`)
- PaymentRefundFailed (`payment.refund.failed`)

Événements consommés :

- PaymentRefundRequested (`payment.refund.requested`)
- BookingCancelled (`booking.cancelled`)
- BookingExpired (`booking.expired`)

Chaque événement doit contenir au minimum :

- eventId
- eventType
- schemaVersion
- occurredAt
- paymentId
- bookingId
- correlationId

Les événements doivent être versionnés et les consommateurs doivent être idempotents.

Booking Service reste responsable de la confirmation de la réservation après réception et validation de PaymentSucceeded.

Le Ticket Service pourra ensuite traiter l'événement de confirmation de réservation selon le contrat défini par l'équipe.

## 6. API REST

Les endpoints prévus sont :

| Méthode | Endpoint | Description |
|---|---|---|
| POST | /api/payments | Initier un paiement |
| GET | /api/payments | Lister les paiements |
| GET | /api/payments/booking/{bookingId} | Consulter les paiements d'une réservation |
| GET | /api/payments/{id} | Consulter un paiement |
| POST | /api/payments/{id}/simulate | Simuler un paiement |
| POST | /api/payments/{id}/cancel | Annuler un paiement |
| POST | /api/payments/{id}/refund | Désactivé : répond 403. Les compensations passent par Kafka |

La simulation est réservée aux environnements de démonstration et doit être désactivée en production.

La spécification détaillée est définie dans `openapi.yaml`.

## 7. Sécurité

Les appels API exigent un JWT Keycloak avec l'audience `payment-service`.

- Un `CUSTOMER` ne voit et ne modifie que ses paiements.
- Un `ADMIN` peut lister, consulter, simuler et annuler les paiements de tous les clients sur `/api/payments`.
- La création reste liée au sujet du jeton et à la réservation correspondante.
- Payment lit Booking via `GET /api/v1/internal/bookings/{id}` avec le client `payment-service-m2m`.
- La simulation est réservée à la démonstration.
- Aucun numéro de carte bancaire n'est stocké.
- Aucun secret n'est versionné.

## 8. Gestion des erreurs

| Situation | HTTP |
|---|---|
| Paiement trouvé | 200 |
| Paiement créé | 201 |
| Demande acceptée pour traitement | 202 |
| Identifiant inexistant | 404 |
| Données invalides | 400 |
| Utilisateur non authentifié | 401 |
| Accès interdit | 403 |
| Conflit de statut | 409 |
| Erreur interne | 500 |

Les codes 401 et 403 sont renvoyés par le filtre JWT et par le remboursement manuel désactivé.

## 9. Résilience

- Timeouts pour les appels externes.
- Circuit Breaker avec Resilience4j.
- Retries limités et uniquement lorsque l'opération est sûre.
- Idempotence des requêtes.
- Corrélation des logs.
- Gestion des événements Kafka en échec.
- Prévention des traitements multiples des événements Kafka.

## 10. Contrats externes encore requis

1. Booking expose déjà `GET /api/v1/internal/bookings/{id}` sur `develop`. La validation live M2M avec les identités Payment, `CUSTOMER` et Notification reste à confirmer avec le propriétaire Booking.
2. Config PR `#22` doit publier Flyway, `ddl-auto: validate`, Kafka, JWT et le client M2M sur `main`.
3. Un prestataire réel (Stripe ou autre) reste hors périmètre. La simulation de démonstration reste le fournisseur actuel.

## 11. État actuel

### Infrastructure

- Spring Boot : opérationnel.
- PostgreSQL : opérationnel.
- Config Server : obligatoire au démarrage (`spring.config.import` et `fail-fast`).
- Eureka : opérationnel.
- API Gateway : hors de cette branche Payment. Les appels live de cette livraison visent `localhost:8086`.
- Flyway actif : Hibernate `validate`. Les secrets `PAYMENT_DB_PASSWORD` et `PAYMENT_M2M_CLIENT_SECRET` sont obligatoires.

### Métier

- API JSON `/api/payments` uniquement. Pas de formulaire HTML : le frontend est réalisé séparément.
- Création `PENDING` : montant et devise lus depuis Booking Service via OpenFeign.
- Simulation et annulation, avec idempotence. Le remboursement manuel HTTP est désactivé ; les compensations passent par `PaymentRefundRequested`.
- Un seul paiement `PENDING`, `SUCCEEDED` ou `PARTIALLY_REFUNDED` par réservation.
- JWT Keycloak (audience `payment-service`, rôles `CUSTOMER` / `ADMIN`).
- Outbox Kafka : `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded`.
- Consommation de `PaymentRefundRequested` pour compenser une annulation ou un paiement tardif.
- Aucun numéro de carte. `SUCCEEDED` + `simulated: true` ne signifie pas un encaissement.
- Aucun prestataire externe (Stripe ou autre) n'est branché. Les webhooks restent une évolution ultérieure.

Cette conception constitue une première proposition technique à valider collectivement.
