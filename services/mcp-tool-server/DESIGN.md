# MCP Tool Server — conception

## Statut

Ce module est l'adaptateur MCP de TicketFlow. Il valide les arguments et le JWT de l'appelant, puis délègue aux API des autres services. Il ne possède pas de données métier et n'applique pas les règles de stock, de prix ou de paiement.

Les outils `search_events` et `get_event_details` sont disponibles. Les lectures personnelles Ticket et Customer sont disponibles après validation du JWT. Les lectures Booking `list_my_bookings` et `get_booking_status` restent désactivées tant que les contrôleurs Booking ne sont pas sur `develop`. L'implémentation Booking observée sur la PR #23 et le conteneur local 8083 expose `GET /api/v1/me/bookings` et `GET /api/v1/bookings/{id}`, avec le propriétaire déduit du `sub` UUID du jeton et le rôle `CUSTOMER`. Les écritures `create_booking`, `cancel_booking`, `initiate_payment` et `update_customer_preferences` restent bloquées tant qu'une confirmation liée à l'utilisateur, à l'action et à ses paramètres n'existe pas. Un booléen `userConfirmed` fourni par le client MCP n'est pas accepté. Payment Service n'a pas de contrôleurs sur `develop` : ses outils restent désactivés. L'implémentation Payment observée sur `feature/payment-service` et le port hôte 8086 expose `GET /api/payments/{id}` et `GET /api/payments/booking/{bookingId}`.

MCP ne publie pas d'outils de notification.

## Frontière

| Élément | Responsabilité de ce service | Limite |
|---|---|---|
| Outils MCP | Schéma, validation, JWT, en-têtes | Pas de décision métier |
| Customer | `GET /api/customers/me`, puis `GET /api/customers/{id}/preferences` | Rôle `CUSTOMER`. L'id vient du profil authentifié, jamais d'un argument LLM. `language` ∈ fr\|en\|ar, `notificationChannel` ∈ EMAIL\|TELEGRAM |
| Booking | `GET /api/v1/me/bookings`, `GET /api/v1/bookings/{id}` | Désactivé tant que les contrôleurs Booking ne sont pas sur `develop`. Le contrat observé filtre par le `sub` UUID, exige `CUSTOMER` et l'audience `booking-service`. Paramètres `status`, `page`, `size` (size 1..50). Création et annulation désactivées |
| Ticket | `GET /api/v1/me/tickets`, `GET /api/v1/me/tickets/{ticketId}` | Même règle d'identité. `status` ∈ ISSUED\|CANCELLED\|USED. `controlCode` est rédigé. Port local publié : 8084 |
| Payment | `POST /api/payments`, `GET /api/payments/{id}`, `GET /api/payments/booking/{bookingId}` | Désactivé. Pas de contrôleurs sur `develop`. Lectures personnelles : rôle `CUSTOMER` obligatoire, audiences `payment-service` et `booking-service`, propriétaire toujours contrôlé via `GET /api/v1/bookings/{id}`. Un jeton `ADMIN` seul est refusé. Un jeton `CUSTOMER`+`ADMIN` ne contourne pas le contrôle de propriétaire. Les capacités administratives de Payment Service restent inchangées. `GET /api/payments/booking/{bookingId}` renvoie un tableau |
| Event | `GET /api/v1/events`, `GET /api/v1/events/{id}` | Catalogue public. Le jeton MCP n'est pas transmis |

## Identité

`/mcp` est un resource server OAuth2. Le serveur valide la signature, l'expiration, l'issuer et l'audience `mcp-tool-server`. Les rôles realm sont convertis par `KeycloakRealmRolesConverter`.

Le realm commun contient le client resource server `mcp-tool-server` et le scope optionnel `mcp-api` (audience `mcp-tool-server`). L'échange de jetons Keycloak reste désactivé.

1. Les clients appelants (`ticketflow-postman`, futur client AI Assistant) demandent `mcp-api` plus les scopes métier nécessaires.
2. MCP n'accepte que les jetons dont l'audience contient `mcp-tool-server`. Un jeton sans cette audience, un jeton invalide ou une requête sans jeton reçoit HTTP 401.
3. MCP ne transmet le jeton à Customer, Ticket, Booking ou Payment que si l'audience contient aussi le service cible.
4. Les lectures Event publiques n'emportent pas le jeton. Une identité technique avec l'audience `mcp-tool-server` et sans rôle `CUSTOMER` peut appeler `search_events` et `get_event_details`. Les outils Customer, Ticket, Booking et Payment personnels exigent `CUSTOMER`. Les lectures Payment vérifient toujours que la réservation appartient au `sub` du jeton, y compris si le jeton porte aussi `ADMIN`. Un jeton `ADMIN` seul est refusé. L'identité technique est refusée avant tout appel aval. Le catalogue `/api/tools` liste encore les outils privés : l'autorisation est appliquée à l'appel, pas seulement à l'affichage.

### Identité technique AI Assistant

Le realm local actuel n'a pas encore de client ni d'utilisateur technique AI Assistant. Côté MCP, le contrat attendu est :

- audience `mcp-tool-server` ;
- aucun rôle `CUSTOMER` ni `ADMIN` ;
- pas d'audiences Customer, Ticket, Booking ou Payment, sauf si l'équipe Assistant en a besoin pour un autre usage hors outils privés.

L'équipe AI Assistant doit créer cette identité dans Keycloak. MCP n'invente pas d'échange de jetons.

### Utilisateurs Telegram

Un utilisateur Telegram authentifié doit présenter à `/mcp` un JWT Keycloak de l'utilisateur, avec l'audience `mcp-tool-server` et les audiences métier. MCP n'accepte pas un identifiant Telegram, un secret de bot ou un jeton technique à la place de ce JWT. Tant que l'échange de jetons ou un autre mécanisme délégué n'est pas décidé par l'équipe, MCP conserve le modèle actuel.

## Activation

| Outil | État |
|---|---|
| `search_events`, `get_event_details` | AVAILABLE |
| `get_my_tickets`, `get_my_ticket` | AVAILABLE |
| `list_my_bookings`, `get_booking_status` | DISABLED. Contrôleurs absents de `develop`. Activation après fusion de la PR #23, vérification live, puis `contract-confirmed: true` |
| `get_customer_profile`, `get_customer_preferences` | AVAILABLE |
| `create_booking`, `cancel_booking`, `initiate_payment`, `update_customer_preferences` | DISABLED, y compris si `contract-confirmed` passe à `true` |
| `get_payment_status`, `get_payments_by_booking` | DISABLED. Contrôleurs absents de `develop`. Activation après fusion Payment, vérification live, puis `contract-confirmed: true` |

### Activation future des écritures

`create_booking`, `cancel_booking`, `initiate_payment` et `update_customer_preferences` exigent :

1. un contrat aval présent sur `develop` et vérifié ;
2. une confirmation liée à l'utilisateur authentifié, à l'action exacte et à ses paramètres, avec protection contre le rejeu ;
3. pour un canal Telegram ou Assistant, une autorisation déléguée de l'utilisateur, sans affaiblir le JWT Keycloak ;
4. le maintien du blocage `SensitiveOperations`, indépendant de `contract-confirmed`.

## Ports locaux

Les ports locaux sont Customer 8081, Event 8082, Booking 8083, Ticket 8084, Payment 8086 et MCP 8090. Event conserve 8082. Payment Service écoute sur le port applicatif 8086, en IntelliJ (`localhost:8086`) et en Docker (`payment-service:8086`, publié `8086:8086`). MCP lit `PAYMENT_SERVICE_URL` : défaut hôte `http://localhost:8086`. Ce fichier Compose ne déclare pas `payment-service`, donc le défaut Compose est `http://host.docker.internal:8086`. Lorsque MCP et Payment partagent le même réseau Docker, définir `PAYMENT_SERVICE_URL=http://payment-service:8086`. La variable reste configurable. Les lectures Payment restent désactivées tant que le contrat n'est pas sur `develop`. Le label Config Server `main` publie encore `payment-service.yml` sur 8082 tant que la branche de configuration Payment n'est pas fusionnée.

## Hôte MCP

Les hôtes acceptés sont `localhost`, `127.0.0.1` et `mcp-tool-server`. Un autre hôte reçoit HTTP 421.

## Documentation HTTP

Le contrat statique est `src/main/resources/static/openapi.yaml`. Swagger UI le charge. `GET /api/tools` reste le catalogue exécutable. `/mcp` est du JSON-RPC Streamable HTTP.

## Configuration

`application.yaml` importe Config Server et échoue si `mcp-tool-server.yml` est absent. Les 14 outils sont déclarés dans le code. La disponibilité dépend de `contract-confirmed` et du blocage des écritures. `contract-confirmed` n'est vrai que pour les contrats Event, Ticket et Customer déjà vérifiés sur `develop`.

## Tests

Les tests unitaires et WireMock n'appellent pas les autres services. `McpPreparedReadsIntegrationTest` active seulement les lectures Booking et Payment dans le contexte de test pour vérifier le transfert du jeton, le rôle `CUSTOMER`, le refus d'un jeton `ADMIN` seul, le maintien du contrôle de propriétaire pour `CUSTOMER`+`ADMIN`, les audiences et les erreurs de propriétaire. `LiveEventCatalogIntegrationTest` appelle Event Service sur 8082. `LivePlatformIntegrationTest` s'exécute seulement si `MCP_LIVE_CUSTOMER_TOKEN` est fourni et utilise le décodeur Keycloak réel.
