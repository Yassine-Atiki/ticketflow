# MCP Tool Server — conception

## Statut

Ce module est l'adaptateur MCP de TicketFlow. Il valide les arguments et le JWT de l'appelant, puis délègue aux API des autres services. Il ne possède pas de données métier et n'applique pas les règles de stock, de prix ou de paiement.

Les outils `search_events` et `get_event_details` sont disponibles (FR-015). Les lectures personnelles Ticket et Customer sont disponibles après validation du JWT. Les lectures Booking `list_my_bookings` et `get_booking_status` restent désactivées tant que les contrôleurs Booking ne sont pas sur `develop`. Les écritures `create_booking`, `cancel_booking`, `initiate_payment` et `update_customer_preferences` restent bloquées tant qu'une confirmation liée à l'utilisateur, à l'action et à ses paramètres n'existe pas (FR-018). Un booléen `userConfirmed` fourni par le client MCP n'est pas accepté. Payment Service n'a pas de contrôleurs sur `develop` : ses outils restent désactivés.

Il n'existe pas de Notification Service. Les outils de notification ont été retirés.

## Frontière

| Élément | Responsabilité de ce service | Limite |
|---|---|---|
| Outils MCP | Schéma, validation, JWT, en-têtes | Pas de décision métier |
| Customer | `GET /api/customers/me`, puis `GET /api/customers/{id}/preferences` | Rôle `CUSTOMER`. L'id vient du profil authentifié, jamais d'un argument LLM. `language` ∈ fr\|en\|ar, `notificationChannel` ∈ EMAIL\|TELEGRAM |
| Booking | `GET /api/v1/me/bookings`, `GET /api/v1/bookings/{id}` | Désactivé tant que les contrôleurs Booking ne sont pas sur `develop`. Création et annulation désactivées. Une ligne a une quantité 1..10, chaque `ticketTierId` n'apparaît qu'une fois, et le total de commande est au plus 10 |
| Ticket | `GET /api/v1/me/tickets`, `GET /api/v1/me/tickets/{ticketId}` | Même règle d'identité. `status` ∈ ISSUED\|CANCELLED\|USED. `controlCode` est rédigé. Port local publié : 8084 |
| Payment | `POST /api/payments`, `GET /api/payments/{id}`, `GET /api/payments/booking/{bookingId}` | Désactivé. Pas de contrôleurs sur `develop`. Rôle `CUSTOMER` et audience `payment-service` exigés. `provider` optionnel : `[A-Za-z0-9_-]{1,40}` |
| Event | `GET /api/v1/events`, `GET /api/v1/events/{id}` | Catalogue public. Le jeton MCP n'est pas transmis. Paramètres `q`, `categoryId`, `city`, `dateFrom`, `dateTo`, `minPrice`, `maxPrice`, `page`, `size`, `sort` |

## Identité

`/mcp` est un resource server OAuth2. Le serveur valide la signature, l'expiration, l'issuer et l'audience `mcp-tool-server`. Les rôles realm sont convertis par `KeycloakRealmRolesConverter`.

Le realm commun contient le client resource server `mcp-tool-server` et le scope optionnel `mcp-api` (audience `mcp-tool-server`), sur le modèle de `event-api` / `customer-api`. L'échange de jetons Keycloak reste désactivé. Les audiences et scopes des autres services ne sont pas modifiés.

1. Les clients appelants (`ticketflow-postman`, futur client AI Assistant) demandent `mcp-api` plus les scopes métier nécessaires.
2. MCP n'accepte que les jetons dont l'audience contient `mcp-tool-server`.
3. MCP ne transmet le jeton à Customer, Ticket, Booking ou Payment que si l'audience contient aussi `customer-service`, `ticket-service`, `booking-service` ou `payment-service`. Sinon l'appel est refusé, sans transmission aveugle.
4. Les lectures Event publiques n'emportent pas le jeton. Les outils Ticket et Payment exigent le rôle `CUSTOMER`.

L'issuer Docker reste `http://localhost:8180/realms/ticketflow`, identique au claim `iss`. Le conteneur récupère les clés via `MCP_JWT_JWK_SET_URI` sur `host.docker.internal`. La validation de l'issuer n'est pas désactivée.

## Activation

| Outil | État |
|---|---|
| `search_events`, `get_event_details` | AVAILABLE |
| `get_my_tickets`, `get_my_ticket` | AVAILABLE |
| `list_my_bookings`, `get_booking_status` | DISABLED, contrôleurs Booking absents de `develop` |
| `get_customer_profile`, `get_customer_preferences` | AVAILABLE |
| `create_booking`, `cancel_booking`, `initiate_payment`, `update_customer_preferences` | DISABLED, y compris si `contract-confirmed` passe à `true` |
| `get_payment_status`, `get_payments_by_booking` | DISABLED |

## Ports locaux

Les fichiers `ticketflow-config` publient Customer 8081, Event 8082, Booking 8083, Ticket 8084, Payment 8082, MCP 8090. Event et Payment se disputent 8082 sur une même machine. MCP ne suppose plus que Event, Payment ou Ticket tournent comme conteneurs Compose : ces URL pointent vers l'hôte, sauf Customer et Booking déjà déclarés dans Compose.

## Hôte MCP

Les hôtes acceptés sont `localhost`, `127.0.0.1` et `mcp-tool-server`. Un autre hôte reçoit HTTP 421.

## Documentation HTTP

Le contrat statique est `src/main/resources/static/openapi.yaml`. Swagger UI le charge. `GET /api/tools` reste le catalogue exécutable. `/mcp` est du JSON-RPC Streamable HTTP, pas une API REST des services métier.

## Configuration

`application.yaml` importe Config Server et échoue si le serveur ou le fichier `mcp-tool-server.yml` est absent (`fail-fast: true`). Le label attendu est `main` sur `Yassine-Atiki/ticketflow-config`. Ce fichier doit fournir l'issuer JWT, l'audience MCP, les audiences aval, `forward-authorization`, les chemins et les drapeaux `contract-confirmed`. Les lectures Event, Ticket et Customer confirmées peuvent être activées. Booking, Payment et `preferencesPut` restent `false` tant que leurs contrôleurs ou la confirmation d'écriture ne sont pas en place.

## Tests

Les tests unitaires et WireMock n'appellent pas les autres services. `LiveEventCatalogIntegrationTest` appelle Event Service réel sur le port 8082 lorsqu'il est UP. Ticket, Customer, Booking et Payment ne sont pas exercés en live dans ce module.
