# Event Service : Conception technique

## Architecture interne
Couches : controller → service → repository.
DTO séparés des entités, mappers, gestion globale des exceptions (`@RestControllerAdvice`).

## Modèle de données
| Entité | Champs principaux |
|---|---|
| Event | id, title, description, categoryId, venueId, startDate, endDate, status, imageUrl, createdBy, createdAt, updatedAt |
| Category | id, name (unique), description |
| Venue | id, name, address, city, capacity |
| TicketTier | id, event_id, name, price, currency, totalCapacity, availableCapacity, version |

Relations : Event N—1 Category, Event N—1 Venue, Event 1—N TicketTier.

## Statuts et transitions
- DRAFT → PUBLISHED (publication)
- PUBLISHED → CLOSED (fermeture)
- PUBLISHED → CANCELLED (annulation)
- DRAFT → supprimé (seul cas de suppression)

Toute autre transition est refusée (409).

## Règles métier
- Publication possible seulement si les champs obligatoires sont renseignés et qu'au moins une catégorie de billet existe.
- startDate dans le futur, endDate postérieure à startDate.
- Prix ≥ 0, capacité > 0, availableCapacity jamais négative ni supérieure à totalCapacity.
- Un événement CLOSED ou CANCELLED n'est plus réservable.
- Seuls les événements PUBLISHED apparaissent dans la recherche publique.
- Création/modification réservées aux rôles ORGANIZER et ADMIN ; l'identité vient du JWT.
- Un événement avec des réservations ne peut pas être supprimé, seulement annulé.

## Interactions avec les autres services
**Appelé par OpenFeign (Booking Service)** :
- `GET /api/v1/events/{id}` : détail, statut, prix, disponibilité
- `POST /api/v1/internal/events/{id}/capacity/reservations` : réserve toutes les lignes
- `DELETE /api/v1/internal/events/{id}/capacity/reservations/{bookingId}` : libère toutes les lignes

**Kafka publié** : `EventPublished` et `EventClosed`, via l’outbox transactionnelle.

L’annulation passe l’événement à `CANCELLED` et bloque les nouvelles retenues de places.
Cette opération ne déclenche actuellement aucun traitement des réservations, paiements
ou billets existants. Le contrat `EventCancelled` et les traitements associés restent
à définir avec Meriem et Yahya. `EventUpdated` reste également prévu.
**Kafka consommé** : aucun pour l'instant (à rediscuter selon le choix de gestion de capacité).

## Choix techniques et points à discuter
- Qui décrémente la capacité : proposition = l'Event Service (source de vérité), appelé par le Booking via `reserve`/`release`.
- Concurrence : verrouillage optimiste (`@Version` sur TicketTier) ou requête SQL atomique (`UPDATE ... WHERE available >= :qty`).
- Libération à l'expiration/annulation : appel Feign DELETE proposé par Booking ; pas de double restitution via Kafka.
- Format des événements Kafka (JSON, champs communs, clé de partition).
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

## Protection de l'annulation d'un événement

- Un événement qui possède au moins une réservation non libérée ne peut pas
  être annulé. `PATCH /api/v1/events/{id}/cancel` renvoie alors `409 Conflict`
  et le statut de l'événement reste inchangé.
- La vérification et la transition d'annulation sont effectuées dans la même
  transaction, sous le même verrou pessimiste sur l'événement que la retenue
  et la libération.
- Le traitement distribué des réservations, paiements et billets lors de
  l'annulation fera l'objet d'une évolution avec Booking, Payment et Ticket.


## Vérifications du correctif

- `mvnw.cmd -B -ntp -pl services/event-service -am verify` : BUILD SUCCESS,
  2 tests réussis (contexte H2 et accès HTTP Swagger UI / contrat OpenAPI),
  sans Config Server, PostgreSQL, Eureka ou Kafka externes.
- Contrat YAML chargé et références locales résolues ; `git diff --check` réussi.
- Config Server vérifié sur 18888 avec son backend Git pointant vers le dépôt local
  `ticketflow-config` (label main), sans ajout de secret. L'accès GitHub direct de
  JGit demande toujours une authentification ; le dépôt local sert au lancement local.
- Event démarré sur 18082 : récupération de configuration confirmée dans les logs,
  connexion PostgreSQL 17 / event_db avec ddl-auto=validate. Eureka désactivé pour
  cette vérification ; aucun endpoint métier n'est encore implémenté.
- Pour reproduire depuis la racine, dans deux terminaux PowerShell :

  ```powershell
  .\mvnw.cmd -pl services/config-server spring-boot:run '-Dspring-boot.run.arguments=--server.port=18888 --spring.cloud.config.server.git.uri=file:///C:/Users/PC/OneDrive/Bureau/ProjetSpringTicketFlow/ticketflow-config'
  .\mvnw.cmd -pl services/event-service spring-boot:run '-Dspring-boot.run.arguments=--CONFIG_SERVER_URL=http://localhost:18888 --server.port=18082 --eureka.client.enabled=false'
  ```

  Adapter le chemin du dépôt Git local au poste. `CONFIG_SERVER_URL` conserve par
  défaut `http://localhost:8888` ; l'import Config Server reste obligatoire.
- Les tests valident le squelette et la disponibilité de Swagger ; ils ne prouvent
  pas les garanties métier documentées, dont l'implémentation est prévue ultérieurement.

### Résultat de la vérification de lancement local

- Config Server Git local sur 18888 : source `event-service.yml`, label `main`,
  chargée par Event (log `Located environment`). PostgreSQL 17 connecté sur event_db.
- Event sur 18082 : `/actuator/health` HTTP 200 / UP ; `/swagger-ui.html`,
  `/openapi.yml` et `/v3/api-docs/swagger-config` HTTP 200. Swagger configure bien
  `url: /openapi.yml`. Aucun endpoint métier n'a été développé pour ce correctif.
- Maven verify relancé après le bootstrap paramétrable : BUILD SUCCESS, 2 tests,
  aucun échec ni test ignoré.
- Compose validé ; Kafka 3.9.0 et PostgreSQL démarrés. Les deux listeners sont
  configurés sur le même broker ; aucune nouvelle instance Kafka n'est ajoutée.

- Kafka vérifié après correction du listener contrôleur : AdminClient
  `kafka-topics.sh --bootstrap-server kafka:29092 --list` réussi dans le conteneur ;
  requête de métadonnées depuis l'hôte sur 127.0.0.1:9092 réussie, annonce localhost.

## API publiques via Gateway et échanges internes

- Frontend : Gateway 8080, route centrale `event-service` vers `lb://event-service`,
  uniquement `/api/v1/events/**`, `/api/v1/categories/**`, `/api/v1/venues/**`.
  Les routes existantes sont conservées et le filtre ajoute X-Served-By: api-gateway.
- Booking : accès direct via OpenFeign et Eureka à Event Service ; les chemins
  `/api/v1/internal/events/**` ne sont pas routés par cette route publique.
- Swagger conserve 8080 pour les API publiques et 8082 pour le développement et
  les appels internes. Les opérations internes surchargent la liste des serveurs
  pour sélectionner uniquement 8082. Leur protection côté Event reste à implémenter.
- Les appels métier via 8080 seront validés lorsque les contrôleurs existeront ;
  leur absence ne permet pas encore de démontrer une réservation via la Gateway.

Vérification locale de cette correction : Event enregistré UP dans Eureka sur
8082 ; Gateway redémarrée sur 8080, `/actuator/gateway/routes` confirme la route
`event-service`, `lb://event-service`, ses trois prédicats publics et le filtre
X-Served-By. Les routes customer, payment et ticket sont conservées. Le Swagger
YAML a été chargé et ses références locales résolues ; `/openapi.yml` répond 200.
Cette vérification utilise Config Server sur 18888 en profil native avec le dépôt
local ticketflow-config et un bootstrap Gateway temporaire hors dépôt. Aucun code
Gateway/Eureka n'est modifié. Le déploiement Git distant de la configuration reste
nécessaire pour reproduire le chargement hors de ce poste.


## Kafka lifecycle : choix provisoires a confirmer

- Topics configurables : event.kafka.topics.published (defaut event.published) et event.kafka.topics.closed (defaut event.closed). Leurs noms, la separation en deux topics et la cle aggregateId restent a valider avec l equipe.
 - Enveloppe EventLifecycleMessage des exemples : eventId UUID, eventType, schemaVersion 1, occurredAt, aggregateId, correlationId, payload.status. Les champs et la version restent a confirmer.
 - X-Correlation-Id est propage dans correlationId ; un UUID est genere si le header est absent ou vide. Confirmer le header et ce fallback.
 - Le polling est active par defaut (event.outbox.publisher.enabled), delai event.outbox.publisher.delay=PT5S ; attente broker 5 secondes. Configurer le producteur avec des acknowledgements (acks=all, jamais 0).
 - Livraison au moins une fois : un timeout ou un crash apres confirmation peut produire un doublon. Les consommateurs doivent dedupliquer par eventId. Les envois en attente pour un aggregate sont envoyes dans l ordre, mais aucun ordre de consommation entre topics distincts n est garanti.
 - Le test EventOutboxIntegrationTest est opt-in (EVENT_OUTBOX_IT=true, EVENT_IT_JDBC sans parametres, EVENT_IT_USER, EVENT_IT_PASSWORD et EVENT_IT_BROKER). Il cree puis supprime un schema PostgreSQL et deux topics uniques de test.
