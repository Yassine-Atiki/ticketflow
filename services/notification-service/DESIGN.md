# Conception de Notification Service

FR-014 prévoit les confirmations, rappels et changements importants via les canaux configurés, en respectant les préférences et désabonnements. Customer Service possède les coordonnées et préférences. Notification Service possède les futures demandes de notification, leur canal, les tentatives et le résultat.

## Intégration Customer (contrat convenu, côté Notification)

- Endpoint appelé : `GET /api/v1/internal/customers/{customerId}/notification-recipient`, où `customerId` est le sujet Keycloak (claim `sub`) du client.
- Authentification machine-to-machine : client OAuth2 `notification-service-m2m` (registration locale `notification-m2m`, scopes `customer-api` et `roles`), rôle realm attendu côté Customer : `customer:notification:read`. Le secret vient uniquement de `NOTIFICATION_M2M_CLIENT_SECRET` dans l'environnement.
- Réponse attendue : `{"email": "...", "bookingConfirmationEnabled": true}`. Les deux champs sont obligatoires : une préférence absente ou nulle est une réponse incomplète, réessayée selon la politique de livraison, jamais interprétée comme un accord d'envoi.
- Sémantique des échecs : un 404 signifie un destinataire définitivement inconnu et fait passer la demande à `SKIPPED` sans envoi ; toute autre erreur HTTP, temporarité ou réponse incomplète laisse la demande `PENDING`, avec au maximum trois tentatives puis `FAILED`, et `REVIEW_REQUIRED` après la fenêtre sûre de reprise de 23 heures. Aucun corps de réponse Customer ou jeton n'est repris dans les messages d'erreur.
- Bascules : `notification.customer.enabled` active l'intégration Feign/OAuth2 ; `notification.delivery.enabled` exige à la fois l'intégration Customer et un `EmailSender`, sinon le démarrage échoue explicitement plutôt que d'ignorer silencieusement des confirmations. `notification.email.provider=resend` sélectionne l'adaptateur Resend (`NOTIFICATION_RESEND_API_KEY`, `NOTIFICATION_EMAIL_FROM` en environnement uniquement).
- Sécurité HTTP locale : les chemins techniques (actuator, OpenAPI, Swagger UI) restent ouverts ; tout autre chemin HTTP est refusé tant qu'aucune API métier autorisée n'est définie. Le consommateur Kafka reste désactivé par défaut (`notification.booking-listener.enabled`).

## Intégration Booking (contrats validés)

- `GET /api/v1/internal/bookings/{bookingId}/notification-snapshot` et
  `GET /api/v1/internal/events/{eventId}/bookings?status=CONFIRMED&page=0&size=50` sont consommés
  par le client `notificationBookingClient` avec la registration `notification-booking-m2m`
  (client `notification-service-m2m`, audience JWT `booking-service`, scope OAuth2 `booking-api`, rôle realm
  `booking:notification:read`).
- L'écriture paginée reste une lecture à un instant donné : ce n'est pas un instantané durable
  des réservations affectées. La rétention durable avant compensation d'une annulation doit
  être coordonnée entre équipes, et chaque réservation est revalidée avant tout envoi.
- La page retournée doit échoer la requête (`page`, `size`), rester cohérente avec
  `totalElements`/`totalPages`, autoriser une page finale partielle et refuser une page hors
  limites ; un doublon de `bookingId` au sein d'une même page est une réponse invalide.
- Seul le statut `CONFIRMED` est accepté sur la consultation paginée ; toute erreur HTTP,
  timeout, réponse incomplète ou incohérente reste réessayable bornée sans jamais supposer
  l'absence de réservations ni une confirmation.
- Un test réel Resend optionnel et isolé (`ResendEmailSenderLiveTest`) est documenté dans le
  README : désactivé par défaut, il n'envoie qu'un email fictif unique à une adresse de test
  contrôlée, avec clé d'idempotence existante et sans nouvelle tentative aveugle.

## Intégration Event (contrat validé)

- `GET /api/v1/internal/events/{eventId}/notification-snapshot` est consommé par le client
  `notificationEventClient` avec la registration `notification-event-m2m` (client
  `notification-service-m2m`, secret environnement). La réponse est validée champ par champ :
  `eventId` doit échoer la requête, le statut doit être l'un des quatre statuts validés
  (`DRAFT`, `PUBLISHED`, `CLOSED`, `CANCELLATION_PENDING`, `CANCELLED`), les dates ISO 8601 UTC doivent être
  cohérentes (`endDate` après `startDate`) et le lieu doit être complet. Un 404 contractuel
  donne `Optional.empty` ; toute autre erreur HTTP, timeout ou réponse invalide reste
  réessayable bornée sans jamais supposer l'événement absent.

- Sécurité OAuth2 M2M :
  - Client Keycloak : `notification-service-m2m`.
  - Registration : `notification-event-m2m`.
  - Scope OAuth2 : `event-api`.
  - Audience JWT : `event-service`.
  - Rôle realm : `event:notification:read`.

  La génération du jeton et ses claims ont été validés
  dans un environnement Keycloak local isolé.

  Le scope OAuth2 et l'audience JWT sont deux éléments distincts.
  L'intégration définitive dans le realm partagé reste à vérifier.
- Aucune décision de rappel n'est prise ici : les statuts autorisant les rappels et les
  changements restent à valider avec Oumaima ; les deux traitements demeurent désactivés.

## Flux cible

1. Consommer un événement dont le producteur et le schéma versionné sont confirmés, avec un identifiant d'événement stable.
2. Résoudre le destinataire et ses préférences via un contrat Customer Service. En cas d'échec de résolution, différer l'envoi selon une politique bornée.
3. Persister une demande dédupliquée avant d'acquitter l'événement Kafka. Lors d'une redélivrance, retrouver la demande existante.
4. Traiter la demande avec un adaptateur de canal. Consigner le résultat, borner les reprises et prévoir un traitement des messages invalides ou épuisés. Définir avec le fournisseur la stratégie d'idempotence pour les cas où une réponse d'envoi est perdue.


## Conception des rappels automatiques

### Règles métier

- Un seul rappel par réservation confirmée.
- Le rappel est programmé 24 heures avant le début de l'événement, en UTC.
- Une réservation confirmée moins de 24 heures avant le début ne génère pas de rappel supplémentaire.
- Les événements annulés ou déjà commencés sont exclus.
- Le statut PUBLISHED est accepté.
- Les statuts PUBLISHED et CLOSED sont éligibles aux rappels avant le début de l'événement. CANCELLATION_PENDING et CANCELLED bloquent l'envoi.
- Les préférences du client sont vérifiées avant chaque tentative de livraison.

### Architecture technique

Les composants responsables des rappels sont :

| Composant | Responsabilité |
|---|---|
| BookingConfirmedListener | Consommation des confirmations Kafka |
| EventReminderPlanner | Application des règles métier |
| EventReminderPlanningWorker | Traitement des demandes de planification |
| EventReminderRepository | Persistance et gestion des rappels |
| EventReminderContextLookup | Revalidation du contexte avant envoi |
| EventReminderWorker | Traitement et livraison des rappels |
| BookingNotificationLookup | Consultation sécurisée de Booking |
| EventNotificationLookup | Consultation sécurisée d'Event |

### Flux de planification et de livraison

1. Booking publie un événement BookingConfirmed.
2. Notification consomme et persiste la demande.
3. Le worker de planification consulte Event Service.
4. Le planificateur vérifie l'éligibilité et calcule la date du rappel.
5. Le rappel est enregistré dans PostgreSQL.
6. À échéance, le worker vérifie la réservation, l'événement et les préférences du destinataire.
7. Si toutes les conditions sont satisfaites, le worker transmet l'email au fournisseur.
8. Le résultat de la tentative est enregistré.

### Persistance et idempotence

La migration V7__one_reminder_per_booking.sql garantit l'unicité du rappel par réservation.

La migration V8__add_reminder_planning.sql introduit la persistance des demandes de planification.

La clé d'idempotence de livraison est dérivée de l'identifiant de la réservation et de la date de début de l'événement.

### Gestion des statuts de livraison

| Statut | Signification |
|---|---|
| SCHEDULED | Rappel programmé ou en attente de reprise |
| SENT | Email accepté par le fournisseur |
| SKIPPED | Conditions d'envoi non satisfaites |
| FAILED | Nombre maximal de tentatives atteint |
| REVIEW_REQUIRED | Vérification nécessaire avant toute nouvelle livraison |

### Fiabilité

- Trois tentatives de livraison au maximum.
- Délai de reprise de 30 secondes.
- Fenêtre de sécurité de 23 heures.
- Persistance du premier démarrage avant l'envoi.
- Vérification des identifiants Booking, Customer et Event.
- Aucun envoi si les préférences nécessaires sont absentes.
- Aucun envoi de l'ancien rappel si la date de l'événement a changé.

### Dépendances restantes

La livraison automatique nécessite encore le raccordement de l'adaptateur aux préférences réelles de Customer Service et sa déclaration dans la configuration Spring.

La replanification des rappels existants est raccordée au consommateur EventUpdated. La validation réelle avec Event Service reste nécessaire.

Les traitements non entièrement intégrés restent désactivés par défaut.


## Contrats à valider

- Rappels : accès autorisé à la réservation et à la date/statut de l'événement, préférence de rappel et délai retenu.
- Rappels : la planification automatique depuis BookingConfirmed, la prise en compte des préférences Customer et la replanification des rappels existants sont implémentées et testées. Le statut CLOSED est validé. Les intégrations réelles Customer et Event ainsi que la livraison de bout en bout restent à valider.

- Changements importants : le planificateur interne compare deux versions du même événement (annulation, date, lieu). Il faut un événement métier versionné ou un autre mécanisme autorisé fournissant ces versions et les réservations affectées. Pour une annulation, les destinataires doivent être déterminés à partir des réservations concernées avant les éventuelles compensations ; ne pas supposer qu'une réservation reste confirmée après annulation. Le contrat des préférences de changements importants doit être validé.
- La file locale `event_change_notice` déduplique par identifiant stable du changement et réservation. Le traitement planifié (désactivé par défaut, `notification.changes.enabled=true` pour l'activer après intégration) exige une résolution autorisée du destinataire, de sa préférence actuelle et de l'applicabilité du changement. Trois tentatives au maximum et délai de 30 secondes ; après la fenêtre sûre de reprise de 23 heures, vérification manuelle. Aucun topic de changement n'est supposé sans contrat producteur.
- Événement de confirmation initial, producteur, topic, version et identifiant permettant de retrouver le destinataire. Le cahier des charges cite notamment `BookingConfirmed`, `TicketIssued` et `NotificationRequested` à titre indicatif.
- API Customer Service pour les préférences et les désabonnements.
- Canaux retenus et moyen de vérifier les envois en développement sans contacter de vrais destinataires.

Le broker partagé est disponible sur `localhost:9092` depuis l'hôte et `kafka:29092` depuis Docker. Le raccordement du consommateur et les migrations métier dépendent de la validation des contrats ci-dessus.


## Consommation versionnée de EventUpdated

- Topic Kafka : event.updated.
- Clé Kafka attendue : aggregateId.
- Type : EventUpdated.
- Version du schéma : 1.
- Version métier générale : eventVersion.
- Version du planning : scheduleVersion.
- Persistance séparée des deux versions dans event_change_version.
- Déduplication selon la version du planning.
- Consultation du planning complet le plus récent.
- Conservation des dates et du lieu lors des modifications successives.
- Consultation du snapshot Event via OpenFeign et OAuth2 M2M.
- Replanification des rappels existants non envoyés.
- Consultation paginée des réservations confirmées.
- Création idempotente des notifications de changement.
- Vérification du contexte et des préférences avant envoi.
- Rollback transactionnel en cas d'échec.
- Trois nouvelles tentatives configurées avec un délai de trois secondes.
- DLT : event.updated.DLT.
- Activation : notification.event-updated.enabled.
- Désactivation par défaut avant validation collective.

Les tests réels Kafka ont validé le DLT, les offsets et le rollback.
Le nombre exact de nouvelles tentatives reste à mesurer.

L'intégration avec le snapshot Event versionné et la publication
réelle de EventUpdated reste à valider de bout en bout.

La Saga d'annulation est traitée séparément.


## Consommation de EventCancelled

**Statut : implémenté, désactivé par défaut. Contrat Event Service à valider avant activation.**

### Hypothèse de contrat

Event Service ne publie pas encore de message `EventCancelled` sur Kafka. L'implémentation suppose une extension de `EventLifecycleMessage` :

```json
{
  "eventId": "uuid-du-message",
  "eventType": "EventCancelled",
  "schemaVersion": 1,
  "occurredAt": "2025-01-15T10:30:00Z",
  "aggregateId": "uuid-de-l-evenement-metier",
  "correlationId": "uuid-de-la-saga",
  "payload": {
    "status": "CANCELLED",
    "cancellationId": "uuid-de-la-saga-booking"
  }
}
```

Le champ `payload.cancellationId` est une extension hypothétique à valider avec Oumaima. Sans ce champ, Notification ne peut pas interroger Booking pour la liste des destinataires. Cette fonctionnalité restera désactivée (`notification.event-cancelled.enabled=false`) tant que le contrat n'est pas confirmé.

### Flux de traitement

1. `EventCancelledListener` désérialise le message depuis `${notification.kafka.topics.event-cancelled:event.cancelled}`.
2. Validation : `eventType="EventCancelled"`, `schemaVersion=1`, `payload.status="CANCELLED"`, `payload.cancellationId` non-null, `correlationId` non-blank. Toute violation → `IllegalArgumentException` → DLT direct.
3. `EventCancelledProcessor.process()` :
   a. Neutralise tous les rappels SCHEDULED non encore démarrés pour cet événement (`EventReminderRepository.cancelPendingForEvent()`).
   b. Interroge `CancellationRecipientLookup.findAll(eventId, cancellationId)` → liste durable pré-compensation.
   c. Pour chaque destinataire, appelle `EventChangeNoticeRepository.enqueueCancellation()` (idempotent, PK `(cancellationId, bookingId)`).
4. `EventChangeNoticeWorker` livre les notices `CANCELLED` comme les notices `UPDATED` (lit `subject`/`body` depuis la DB).

### Neutralisation des rappels

La méthode `EventReminderRepository.cancelPendingForEvent(eventId, cancelledAt)` (migration V11) passe en `SKIPPED` tous les rappels `SCHEDULED` dont `attempt_count = 0` et `first_delivery_started_at IS NULL`. Les rappels déjà commencés ou terminaux sont intentionnellement conservés en l'état.

Cette neutralisation a lieu **avant** la récupération des destinataires, ce qui garantit qu'aucun rappel ne peut être envoyé après l'annulation même en cas de concurrence entre le worker de rappel et le processor.

### Protection contre EventUpdated obsolètes

Un `EventUpdated` reçu après un `EventCancelled` ne peut pas réactiver un rappel : `EventUpdatedProcessor` vérifie que le statut du snapshot est `PUBLISHED` ou `CLOSED` et sort silencieusement pour `CANCELLED`. Un rappel en `SKIPPED` n'est jamais ramené en `SCHEDULED` par `reschedulePendingForEvent`.

### Coexistence des consommateurs

| Propriété | Consommateur activé |
|---|---|
| `notification.booking-listener.enabled=true` | `BookingConfirmedListener` (groupe `notification-service-booking`) |
| `notification.event-updated.enabled=true` | `EventUpdatedListener` (factory `eventUpdatedKafkaListenerContainerFactory`) |
| `notification.event-cancelled.enabled=true` | `EventCancelledListener` (factory `eventCancelledKafkaListenerContainerFactory`) |

Les trois consommateurs utilisent des `ContainerFactory` distincts avec leur propre `DefaultErrorHandler` et DLT. Ils partagent le même `ConsumerFactory` et `KafkaTemplate` Spring Boot auto-configurés.

### Idempotence et fiabilité

- Clé de notice : `(cancellationId, bookingId)` — un rejeu complet produit zéro doublon.
- La neutralisation des rappels est idempotente (UPDATE WHERE status='SCHEDULED' ne touche rien la seconde fois).
- La transaction Spring inclut la neutralisation des rappels + toutes les insertions de notices. Un rollback laisse le message Kafka non acquitté → retry automatique par le `DefaultErrorHandler`.
- Booking 409 (saga encore PENDING) → `CancellationStillPendingException` → retryable, 3 reprises avec un délai de 3 s par défaut (4 tentatives au total), puis DLT.
- Booking 404 → `IllegalStateException` retryable.
- Booking 5xx/timeout → `IllegalStateException` retryable.

### Migration V11

La migration `V11__add_reminder_cancellation.sql` ajoute la colonne `cancelled_at` à `event_reminder` et un index sur `(event_id, status)` pour accélérer `cancelPendingForEvent`.

## Livraison des notifications d'annulation collective (Mission 4)

### Chemin CANCELLED dans EventChangeContextLookup

`EventChangeContextLookup.resolve()` délègue au chemin approprié selon `notice_type` :

| `notice_type` | Chemin |
|---|---|
| `UPDATED` | `resolveUpdated` — booking CONFIRMED requis, vérification de version |
| `CANCELLED` | `resolveCancelled` — booking peut être CANCELLED, event doit être CANCELLED |
| autre | `IllegalStateException` non-retryable |

**Chemin CANCELLED :**

1. Récupère le snapshot Event via OpenFeign (M2M).
2. Si statut ≠ `CANCELLED` → SKIPPED (retryable si `CANCELLATION_PENDING`, définitif si `PUBLISHED`/`CLOSED`).
3. Consulte Customer pour l'adresse email et `eventChangesEnabled`.
4. Si `eventChangesEnabled=false` → SKIPPED.
5. Si Customer 404 → SKIPPED.
6. Si Customer indisponible → `IllegalStateException` (retryable).
7. Retourne `Recipient(email, changesEnabled=true, stillApplicable=true)`.

**Différences clés par rapport à UPDATED :**
- La réservation n'est pas interrogée. Elle peut déjà être CANCELLED : c'est attendu.
- Aucune vérification de `eventVersion` (les notices CANCELLED n'ont pas de version).
- Le statut cible de l'événement est `CANCELLED` (et non `PUBLISHED`/`CLOSED`).

### Contenu de l'email d'annulation

Stocké par `EventChangeNoticeRepository.enqueueCancellation()` :

```
Objet : Annulation de votre événement — TicketFlow

Bonjour,

Nous vous informons que l'événement associé à votre réservation
a été annulé.

Référence de réservation : {bookingId}

Nous vous remercions pour votre compréhension.

L'équipe TicketFlow.
```

Le corps ne contient aucune mention de remboursement. Les remboursements relèvent de
Payment Service dont le contrat (PaymentRefundRequested) n'est pas encore finalisé.

### Clé d'idempotence pour l'envoi email

Le worker calcule :
```java
UUID deliveryId = UUID.nameUUIDFromBytes(
    ("event-change/" + cancellationId + "/" + bookingId).getBytes(UTF_8));
```

Cette clé est stable entre les reprises et les redémarrages. Elle est transmise au
fournisseur email (header `Idempotency-Key`). Dans la fenêtre d'idempotence du fournisseur,
un double envoi est absorbé. Au-delà de la fenêtre sûre (23 h), le statut passe en
`REVIEW_REQUIRED` pour vérification manuelle.

### Protection contre les EventUpdated obsolètes

Un `EventUpdated` reçu après annulation :
- `EventUpdatedProcessor` vérifie que le snapshot est `PUBLISHED` ou `CLOSED` (garde ligne 3).
- Si le snapshot est `CANCELLED`, le processor sort silencieusement sans écriture.
- Les rappels en `SKIPPED` ne sont jamais ramenés en `SCHEDULED`.

### Remboursements

Notification Service n'annonce ni ne déclenche de remboursement. L'email informe
uniquement de l'annulation de l'événement. Payment Service est responsable
du flux payment.refund.requested / PaymentRefunded / PaymentRefundFailed, dont le
contrat reste à valider.

## Validation finale des rappels et des versions Event

Le contrat Event distingue eventVersion, version générale de
l'événement, et scheduleVersion, version du planning.

Une fermeture augmente la version générale sans invalider
une notification portant sur un planning inchangé.

Le processor utilise le snapshot actuel faisant autorité
et prépare une notification contenant les horaires et le lieu,
même si le dernier message Kafka ne modifie qu'un seul champ.

La migration V12 ajoute :

- last_processed_schedule_version dans event_change_version.
- schedule_version dans event_change_notice.
- Une contrainte d'unicité par événement, réservation et version du planning.

Le curseur du planning progresse de manière atomique et monotone.
Le curseur, la replanification des rappels et l'enregistrement des notices
participent à la même transaction.

L'identifiant de notice est déterministe pour chaque événement
et version du planning.

Avant livraison :

- Un planning inchangé reste applicable après fermeture de l'événement.
- Un snapshot en retard entraîne une erreur permettant une nouvelle tentative.
- Une notice ancienne est ignorée si une notice plus récente existe
  pour la même réservation.
- Si le planning est plus récent mais que la notice de remplacement
  n'est pas encore persistée, le worker applique sa politique de retry.
- Les événements annulés ne déclenchent pas de notification de modification.

La migration conserve les anciennes notices sans schedule_version.
Leur contrôle de version historique reste applicable.

Les anciens messages Kafka dépourvus de scheduleVersion ne satisfont
pas le nouveau contrat et sont traités par la politique DLT.
Avant activation collective, coordonner le déploiement du producteur
Event et le traitement des anciens messages, sans inventer de version.

Les tests PostgreSQL valident la concurrence, la déduplication,
les rollbacks et les modifications successives avec rejeu.

Les rappels SCHEDULED dont la livraison n'a pas commence peuvent
etre replanifies ou neutralises par une annulation.

Un rappel dont le traitement a deja commence conserve son historique
et sa fenetre d'idempotence. Si sa date change, il passe en
REVIEW_REQUIRED plutot que de risquer un double envoi.

Le worker enregistre first_delivery_started_at avant la revalidation
du contexte. Les reprises normales possedent donc deja ce marqueur.
Elles ne sont pas automatiquement replanifiees.

Une annulation en cours ou definitive bloque les nouveaux envois
lors de la revalidation du contexte. Une requete deja transmise
au fournisseur ne peut toutefois pas etre retiree.

Le cas d'une reservation initialement confirmee moins de 24 heures
avant un evenement, puis devenue eligible apres un report,
reste soumis a validation metier.
