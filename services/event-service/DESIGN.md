
# Event Service : Conception technique

## Architecture interne
Couches : controller → service → repository.
DTO séparés des entités, mappers, gestion globale des exceptions (`@RestControllerAdvice`).

## Modèle de données
| Entité | Champs principaux |
|---|---|
| Event | id, title, description, categoryId, venueId, startDate, endDate, status, imageUrl, organizerDisplayName, attendanceInstructions, archivedAt, createdBy, createdAt, updatedAt |
| Category | id, name (unique), description |
| Venue | id, name, address, city, capacity |
| TicketTier | id, event_id, name, price, currency, totalCapacity, availableCapacity, version |

Relations : Event N—1 Category, Event N—1 Venue, Event 1—N TicketTier.

## Statuts et transitions
- DRAFT → PUBLISHED (publication)
- PUBLISHED → CLOSED (fermeture)
- PUBLISHED ou CLOSED avant le début → CANCELLATION_PENDING → CANCELLED (annulation Saga activée)
- PUBLISHED → CANCELLED (annulation directe lorsque la Saga est désactivée)
- CLOSED avant le début → CANCELLED (annulation directe lorsque la Saga est désactivée)
- DRAFT → supprimé (seul cas de suppression)

Toute autre transition est refusée (409).

## Règles métier
- Publication possible seulement si les champs obligatoires sont renseignés et qu'au moins une catégorie de billet existe.
- startDate dans le futur, endDate postérieure à startDate.
- Prix ≥ 0, capacité > 0, availableCapacity jamais négative ni supérieure à totalCapacity.
- Un événement non PUBLISHED ou archivé n'est plus réservable.
- Seuls les événements PUBLISHED et non archivés apparaissent dans le catalogue public.
- Le nom, l'adresse et la ville d'un lieu ne peuvent pas être modifiés lorsqu'un
  événement PUBLISHED ou CLOSED non terminé l'utilise. Publication et déplacement
  d'événement prennent le même verrou de lieu; la capacité reste soumise à ses
  contrôles de quota.
- La fiche publique expose `organizerDisplayName` et `attendanceInstructions`, jamais le `sub` Keycloak.
- Création/modification réservées aux rôles ORGANIZER et ADMIN ; l'identité vient du JWT.
- L'archivage conserve le statut; il est permis après la fin d'un événement
  CLOSED ou après finalisation de la Saga d'un événement CANCELLED. Une trace
  `EVENT_CANCELLED` seule ne permet pas l'archivage; les anciens CANCELLED sans
  Saga terminée restent protégés. Toute prise en charge future exigera une preuve
  durable de Booking liée à `eventId`, confirmant la vérification des réservations
  et des tentatives, la libération des retenues et l'absence de compensation
  restante.

## Interactions avec les autres services
**Appelé par OpenFeign (Booking Service)** :
- `GET /api/v1/events/{id}` : détail, statut, prix, disponibilité
- `POST /api/v1/internal/events/{id}/capacity/reservations` : réserve toutes les lignes
- `DELETE /api/v1/internal/events/{id}/capacity/reservations/{bookingId}` : libère toutes les lignes

**Kafka publié via l'outbox** : `EventPublished`, `EventClosed`, `EventUpdated`,
`EventCancellationRequested` et `EventCancelled`. Les messages utilisent une enveloppe
v1 et `aggregateId` comme clé Kafka.

**Kafka consommé** : `BookingEventCancellationCompleted` (enveloppe v1, clé et
`aggregateId` égaux à l'identifiant Event, avec `cancellationId` et `correlationId`
correspondant à la Saga). Cet événement signifie que Booking a terminé son traitement
d'annulation; les remboursements et l'invalidation des billets restent asynchrones et
ne sont pas confirmés par ce message.

La Saga est pilotée par `event.cancellation.enabled`, désactivé par défaut. Lorsqu'elle
est activée, Event passe à `CANCELLATION_PENDING`, bloque les nouvelles retenues et
publie `event.cancellation.requested`. Event ne passe à `CANCELLED` qu'après le retour
valide de Booking et la libération des retenues actives; il publie alors
`event.cancelled`. Les retries du listener sont bornés (3 retries après le premier
essai); les messages invalides ou épuisés sont dirigés vers le DLT configuré.

## Choix techniques et points à discuter
- Qui décrémente la capacité : proposition = l'Event Service (source de vérité), appelé par le Booking via `reserve`/`release`.
- Concurrence quota/lieu : Event verrouille l'événement et le lieu lors des changements de capacité; `@Version` reste présent sur TicketTier.
- Libération à l'expiration/annulation : Booking appelle l'API Event `DELETE` pour libérer une retenue; la Saga attend ce traitement avant de finaliser.
- Les enveloppes Kafka v1 et les clés `aggregateId` sont implémentées localement; leur adoption par les consommateurs réels reste à valider collectivement.
- Endpoints internes : comment les protéger (rôle de service, non exposés par la Gateway).
- Stockage des images : URL simple ou service dédié.

## Alignement du contrat avec Booking

- `eventId`, `ticketTierId` et `bookingId` sont des UUID. Les identifiants de
  catégorie et de lieu restent des entiers 64 bits.
- La retenue de places utilise
  `POST /api/v1/internal/events/{id}/capacity/reservations` avec le corps
  `{bookingId, lines: [{ticketTierId, quantity}]}`. Le premier succès renvoie
  `201 Created`. Le rejeu identique d'une retenue active renvoie `200 OK`.
  Les deux réponses contiennent `CapacityResponse` avec le statut `RESERVED`.
  La disponibilité renvoyée lors d'un rejeu correspond à l'instantané initial.
- Chaque ligne doit avoir une quantité positive et un `ticketTierId` distinct.
  Une requête invalide renvoie `400`. Un tarif introuvable ou rattaché à un autre
  événement renvoie `404`.
- La retenue est atomique pour toutes les lignes. Si une ligne manque de places,
  Event renvoie `409 INSUFFICIENT_CAPACITY` sans modifier le stock ni enregistrer
  de réservation. Une nouvelle retenue pour un événement non réservable renvoie
  `422 EVENT_NOT_BOOKABLE`.
- La libération utilise
  `DELETE /api/v1/internal/events/{id}/capacity/reservations/{bookingId}`
  sans corps de requête. Toute libération réussie ou répétée renvoie
  `204 No Content`. Pour une retenue existante, Event restitue toutes les places
  une seule fois, y compris si l'événement est fermé ou annulé.
- Si l'événement existe et que le `bookingId` est inconnu, Event enregistre
  une compensation persistante à l'état `RELEASED`, sans ligne et sans modifier
  le stock. Le `DELETE` renvoie `204 No Content`. Un événement introuvable
  renvoie `404`.
- La transaction d'Event couvre ses propres données. Après un timeout ou un
  échec côté Booking, Booking peut appeler le `DELETE` pour compenser la retenue.

## Idempotence des réservations

- La clé persistante de déduplication est le `bookingId`, unique pour
  l'ensemble des événements. L'empreinte d'une retenue comprend l'`eventId`
  et l'ensemble des couples `(ticketTierId, quantity)`. L'ordre des lignes
  ne change pas leur signification.
- Le rejeu identique d'une retenue encore active renvoie la réponse initiale
  sans décrémenter à nouveau le stock.
- Un `bookingId` associé à un autre événement, ou des lignes différentes
  lors du rejeu d'une retenue encore active, renvoie
  `409 IDEMPOTENCY_CONFLICT`.
- Une retenue demandée pour le même événement et le même `bookingId` après
  libération ou compensation renvoie `409 RESERVATION_ALREADY_RELEASED`.
  Une nouvelle tentative de réservation doit utiliser un nouveau `bookingId`.
- Event conserve la clé et l'état de libération pour bloquer les retenues
  tardives. Un rejeu du `DELETE` renvoie `204 No Content` sans nouvelle
  restitution.
- La retenue et la libération prennent un verrou pessimiste sur le même
  événement. La modification du stock et l'enregistrement de l'état sont
  effectués dans la même transaction locale.

## Saga d'annulation d'un événement

- La Saga reste désactivée par défaut (`event.cancellation.enabled=false`) jusqu'à validation de l'équipe.
- Quand elle est activée, `PATCH /api/v1/events/{id}/cancel` place l'événement en `CANCELLATION_PENDING` et écrit la demande Kafka dans l'outbox, dans la transaction locale.
- Une retenue déjà active empêche la finalisation; les nouvelles retenues sont refusées pendant l'état pending. Après libération par Booking, un `BookingEventCancellationCompleted` conforme permet à Event de finaliser la Saga de façon idempotente.
- `BookingEventCancellationCompleted` confirme uniquement la fin du traitement Booking. Les remboursements et l'invalidation des billets restent asynchrones.
- Le test Event simule le message Booking conforme et vérifie les topics, les identifiants, l'outbox, le rejet tant qu'une retenue subsiste et la déduplication. Il ne remplace pas la validation collective avec les véritables services Booking, Payment, Ticket et Notification.


## Vérifications de la branche

- `.\mvnw.cmd -B -ntp -pl services/event-service -am verify` vérifie les modules Event et ses dépendances.
- Les tests PostgreSQL/Kafka sont opt-in avec `EVENT_OUTBOX_IT=true`, `EVENT_IT_JDBC`, `EVENT_IT_USER`, `EVENT_IT_PASSWORD` et `EVENT_IT_BROKER`. Ils créent des schémas et topics isolés puis les suppriment.
- La validation locale couvre Event et un message Booking simulé. La validation de bout en bout avec les services réels Booking, Payment, Ticket et Notification demeure collective.

## API publiques via Gateway et échanges internes

- Frontend : Gateway 8080, route centrale `event-service` vers `lb://event-service`,
  `/api/v1/events/**`, `/api/v1/organizer/events/**`,
  `/api/v1/categories/**`, `/api/v1/venues/**`.
  Les routes existantes sont conservées et le filtre ajoute X-Served-By: api-gateway.
- Booking : accès direct via OpenFeign et Eureka à Event Service ; les chemins
  `/api/v1/internal/events/**` ne sont pas routés par cette route publique.
- Swagger conserve 8080 pour les API publiques et 8082 pour le développement et
  les appels internes. Les opérations internes surchargent la liste des serveurs
  pour sélectionner uniquement 8082. Event valide le JWT et les autorisations sur
  les opérations internes; la validation avec les vrais jetons des services reste
  à effectuer collectivement.
- Les routes Event sont implémentées; les contrôles HTTP/contrat locaux et les essais d'intégration PostgreSQL/Kafka sont décrits dans les tests du service.

Configuration Kafka (dépôt `ticketflow-config`) : topics `event.published`,
`event.closed`, `event.updated`, `event.cancellation.requested`,
`booking.event-cancellation.completed` et `event.cancelled`. La clé Kafka est
`aggregateId`; les messages utilisent une enveloppe JSON v1. L'outbox fournit une
livraison au moins une fois : les consommateurs doivent dédupliquer par `eventId`.
Le listener Booking utilise un groupe configurable, 3 retries après le premier
essai (délai par défaut 3000 ms) et le DLT configuré.

## Audit, données publiques et archivage

`EventAudit` (V6, étendu en V10) enregistre acteur, action, ressource, horodatage,
correlationId et valeurs avant/après dans la même transaction métier; un rollback
annule aussi l'audit et aucun JWT n'est stocké. V10 convertit les UUID existants
en texte afin de conserver les traces tout en acceptant aussi les identifiants
numériques de catégories et de lieux. V7 ajoute `organizerDisplayName` et
`attendanceInstructions`; le `sub` sert uniquement au contrôle de propriété. V9
ajoute `archivedAt` sans remplacer le statut métier. V8 persiste la Saga Event.
Les événements CLOSED peuvent être annulés avant le début. Un CANCELLED historique
sans Saga terminée reste non archivable, même s'il possède une trace
`EVENT_CANCELLED`. Toute prise en charge future nécessitera une preuve durable de
Booking liée à `eventId`, confirmant la vérification des réservations et des
tentatives, la libération des retenues et l'absence de compensation restante.
