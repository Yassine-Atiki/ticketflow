# mcp-tool-server

MCP tool server for TicketFlow. It publishes the platform's microservice capabilities as [Model Context Protocol](https://modelcontextprotocol.io) tools so the AI Assistant can discover and call them.

The server is an integration layer. Booking rules, inventory, payment capture and notification delivery stay in their own services. This process validates tool arguments, validates the caller JWT, and forwards the call over HTTP.

## Stack

| Piece | Choice |
|---|---|
| Java | 21 |
| Spring Boot | 4.0.8 (parent POM) |
| MCP SDK | `io.modelcontextprotocol.sdk:mcp` 2.1.0 |
| Transport | Streamable HTTP on `POST/GET/DELETE /mcp` |
| Security | Spring Security OAuth2 Resource Server, Keycloak JWT |
| HTTP client | Spring `RestClient` over the JDK `HttpClient` |
| Port | 8090 |

The official SDK's Spring WebMVC transport now lives in Spring AI. This module uses the SDK's Jakarta Servlet Streamable HTTP transport and registers it beside Spring MVC, which keeps the tool server on the SDK and avoids pulling the AI Assistant stack into this process.

## Layout

```
com.ticketflow.mcptoolserver
  config/       MCP transport, servlet registration, SecurityConfig, configuration properties
  tools/        Tool schemas, argument checks, MCP result mapping
  services/     Per-service integration methods used by the tools
  clients/      One HTTP client per microservice, plus the shared caller
  security/     Validated caller identity extracted from the MCP request
  exceptions/   Error codes returned to the assistant
```

Adding a tool means a new `@Bean` of type `McpTool`, a method on the matching integration service, and an operation entry under `ticketflow.services`. Removing a tool is the reverse. Tools are registered from the Spring context, so there is no separate tool list to keep in sync.

## Run

From the repository root, with JDK 21. Config Server must already be running on port 8888 and serving `mcp-tool-server.yml` from `Yassine-Atiki/ticketflow-config`, label `main`. The import is mandatory: without that file the process does not start. IntelliJ uses `http://localhost:8888`. Keycloak must be reachable at the issuer configured for this service. No other application settings live in this module.

```bash
./mvnw -pl services/mcp-tool-server spring-boot:run
```

Health: `GET http://localhost:8090/actuator/health`

Swagger UI: `http://localhost:8090/swagger-ui.html`

OpenAPI document: `http://localhost:8090/v3/api-docs`

MCP endpoint: `http://localhost:8090/mcp` (Bearer JWT required)

Swagger documents the HTTP surface of this process. `GET /api/tools` lists the registered MCP tools and their input schemas. Tool calls still go through Streamable HTTP at `/mcp`.

The AI Assistant, or MCP Inspector, connects with Streamable HTTP. There is no stdio mode.

```bash
npx @modelcontextprotocol/inspector
```

In the inspector, set the transport to Streamable HTTP and the URL to `http://localhost:8090/mcp`, and send `Authorization: Bearer <token>`. If the inspector is opened from a browser origin other than `http://localhost` or `http://127.0.0.1`, add that origin to `ticketflow.mcp.allowed-origins`. Requests whose `Host` header is outside `ticketflow.mcp.allowed-hosts` are rejected with HTTP 421. That check is the SDK's DNS-rebinding protection.

Docker, from the repository root. Compose sets `CONFIG_SERVER_URL` to `http://host.docker.internal:8888` so the container reaches Config Server on the host. Start Config Server before the container.

```bash
docker compose -f infra/docker-compose.yml up --build mcp-tool-server
```

Tests, including WireMock scenarios that do not need the other services:

```bash
./mvnw -B -ntp -pl services/mcp-tool-server -am verify
```

Live Keycloak checks in `LivePlatformIntegrationTest` run only when `MCP_LIVE_CUSTOMER_TOKEN` is set. Optional tokens: `MCP_LIVE_TECHNICAL_TOKEN`, `MCP_LIVE_OTHER_CUSTOMER_TOKEN`. Do not commit those values.

## Configuration

`src/main/resources/application.yaml` only names the service and points at Config Server. The import is fail-fast: if Config Server is down, or `mcp-tool-server.yml` is missing, the process does not start. Port, Eureka, Swagger, JWT issuer, MCP audience, downstream audiences, authorization forwarding, service addresses and tool settings are in `mcp-tool-server.yml` on the `main` label of [ticketflow-config](https://github.com/Yassine-Atiki/ticketflow-config). Tests do not call Config Server: they start from `src/test/resources/application-test.yaml`.

Service URLs and endpoint paths come from that remote file. Empty URLs are allowed: a tool whose service has no URL returns `SERVICE_NOT_CONFIGURED` and does not open a connection.

| Variable | Purpose | Default |
|---|---|---|
| `SERVER_PORT` | HTTP port | `8090` |
| `MCP_JWT_ISSUER_URI` | Keycloak issuer. Must match the token `iss` claim | `http://localhost:8180/realms/ticketflow` |
| `MCP_JWT_JWK_SET_URI` | JWKS URL used to fetch signing keys. Docker sets this to the host gateway so the container can reach Keycloak while still validating the localhost issuer | empty: discover keys from the issuer |
| `MCP_JWT_AUDIENCE` | Audience accepted by MCP | `mcp-tool-server` |
| `EVENT_SERVICE_URL` | Event Service base URL | `http://localhost:8082` |
| `TICKET_SERVICE_URL` | Ticket Service base URL | `http://localhost:8084` |
| `BOOKING_SERVICE_URL` | Booking Service base URL | `http://localhost:8083` |
| `PAYMENT_SERVICE_URL` | Payment Service base URL | `http://localhost:8086` |
| `CUSTOMER_SERVICE_URL` | Customer Service base URL | `http://localhost:8081` |

Local ports published by `ticketflow-config`: Customer 8081, Event 8082, Booking 8083, Ticket 8084, MCP 8090. Event keeps 8082. Payment Service still declares application port 8082 in `payment-service.yml` and `application.properties`, which collides with Event on the host. The running Payment container currently maps host `127.0.0.1:8086` to container 8082. MCP therefore defaults `PAYMENT_SERVICE_URL` to `http://localhost:8086` for IntelliJ and host processes, and Docker Compose defaults the same variable to `http://host.docker.internal:8086`. Override `PAYMENT_SERVICE_URL` when Payment listens elsewhere. The proposed distinct Payment application port is 8086 for both IntelliJ (`server.port=8086`) and Docker (`payment-service:8086`, published `8086:8086`). That change belongs to the Payment Service owner and is not applied here. Ticket no longer shares 8083 with Booking. Setting the Payment URL does not enable payment tools.

Timeouts, HTTP methods, paths, query names, body field names and the idempotency header are in `mcp-tool-server.yml` under `ticketflow.services.<service>`. Each operation has `contract-confirmed`. While that flag is `false`, the tool is still discoverable, and invoking it returns `CONTRACT_NOT_CONFIRMED` without an HTTP call. Write operations stay blocked even if that flag is set to `true`.

| Setting | Meaning |
|---|---|
| `ticketflow.services.<service>.connect-timeout` | TCP connect timeout. Default `2s`. |
| `ticketflow.services.<service>.response-timeout` | Time to wait for the response. Default `5s`. |
| `ticketflow.services.<service>.audience` | Audience that must be present before the caller token is forwarded. |
| `ticketflow.services.<service>.forward-authorization` | Forward the validated token. Event catalog calls leave this `false`. |
| `ticketflow.security.audience` | Audience required on tokens accepted by `/mcp`. |
| `ticketflow.mcp.allowed-hosts` | Accepted `Host` headers. `localhost:*` matches any port. |
| `ticketflow.mcp.allowed-origins` | Accepted browser `Origin` headers. Absent `Origin` is allowed. |

## Security

`/mcp` requires a Keycloak JWT. This server validates signature, expiry, issuer and audience `mcp-tool-server`. Realm roles are mapped by `KeycloakRealmRolesConverter`. Health, Swagger and `GET /api/tools` stay open.

The shared realm now contains resource-server client `mcp-tool-server` and optional scope `mcp-api`, following `event-api` / `customer-api`. Token exchange stays disabled.

1. Postman and the future AI Assistant client request `mcp-api` plus the business scopes they need.
2. MCP accepts only tokens whose audience contains `mcp-tool-server`.
3. MCP forwards the token to Customer, Ticket, Booking or Payment only when the audience also contains that service. Otherwise the call is refused.
4. Public Event catalog reads do not carry the token.
5. Ticket, Booking, Customer and personal Payment tools require realm role `CUSTOMER`. An ADMIN-only token is refused. A token that contains both `CUSTOMER` and `ADMIN` is treated as a customer token: ownership is still enforced and the extra ADMIN role does not bypass it. Payment reads also require audiences `payment-service` and `booking-service`. MCP confirms booking ownership with `GET /api/v1/bookings/{id}` because Payment Service skips owner checks for ADMIN and `PaymentResponse` has no `customerId`. Payment Service administrative APIs are unchanged. Booking reads require audience `booking-service`.
6. A technical identity that holds audience `mcp-tool-server` and does not hold realm role `CUSTOMER` can call `search_events` and `get_event_details`. The same identity is refused on private tools, including Payment tools, before any downstream call. `GET /api/tools` still lists those private tools: authorization is enforced at invocation.
7. The local realm does not yet contain an AI Assistant technical client. The Assistant team must create an identity with audience `mcp-tool-server` and without `CUSTOMER`/`ADMIN`.
8. Telegram users must present a Keycloak user JWT to `/mcp`. MCP does not accept a Telegram id or bot secret as authorization. Token exchange stays disabled until the teams choose a delegated mechanism.

A Keycloak instance that imported the realm before this change must add the same client and scope, or be recreated from `infra/keycloak/ticketflow-realm.json`. Existing service audiences and optional scopes are unchanged.

Personal tools take the owner from the validated token. They do not accept a caller-supplied `customerId`. Customer tools require realm role `CUSTOMER`.

## Registered tools

Tool descriptions start with `AVAILABLE.` or `DISABLED.` so the catalog distinguishes the two groups.

`create_booking`, `cancel_booking`, `initiate_payment` and `update_customer_preferences` stay disabled until a confirmation is bound to the authenticated user, the exact action and its parameters, with replay protection. A client-supplied `userConfirmed` flag is not accepted.

`initiate_payment` would accept a booking id. It rejects card numbers, CVV, PAN and an amount. Payment Service decides the amount from the booking. An optional `provider` must match `[A-Za-z0-9_-]{1,40}`. Payment tools stay disabled because Payment Service on `develop` has no controllers. The Payment implementation observed on `feature/payment-service` and port 8086 already exposes the read paths used by MCP.

Write tools stay blocked even if `contract-confirmed` is set to `true`. Future activation needs a confirmation bound to the authenticated user, the exact action and its parameters, plus delegated user authorization for Assistant or Telegram channels.

Booking `eventId`, `ticketTierId` and `bookingId`, payment `bookingId` and `paymentId`, and `get_event_details` `eventId` must be UUIDs. `search_events` `categoryId` is a positive 64-bit integer. A booking line quantity is 1..10. Each ticket tier may appear only once, and the order total is at most 10. `search_events` rejects `minPrice` greater than `maxPrice`.

| Tool | State | Required arguments | Optional arguments | Downstream |
|---|---|---|---|---|
| `search_events` | AVAILABLE | | `q`, `categoryId`, `city`, `dateFrom`, `dateTo`, `minPrice`, `maxPrice`, `page`, `size`, `sort` | `GET /api/v1/events` |
| `get_event_details` | AVAILABLE | `eventId` | | `GET /api/v1/events/{id}` |
| `get_my_tickets` | AVAILABLE | bearer token | `page`, `size`, `status` | `GET /api/v1/me/tickets`. `status` is `ISSUED`, `CANCELLED` or `USED` |
| `get_my_ticket` | AVAILABLE | `ticketId`, bearer token | | `GET /api/v1/me/tickets/{ticketId}` (`controlCode` redacted) |
| `list_my_bookings` | DISABLED | bearer token | `status`, `page`, `size` | `GET /api/v1/me/bookings`. Paths match the Booking implementation, including owner-only listing. Controllers are not on `develop` yet |
| `get_booking_status` | DISABLED | `bookingId`, bearer token | | `GET /api/v1/bookings/{id}`. Owner-only lookup. Controllers are not on `develop` yet |
| `get_customer_profile` | AVAILABLE | bearer token | | `GET /api/customers/me` |
| `get_customer_preferences` | AVAILABLE | bearer token | | `GET /api/customers/me` then `GET /api/customers/{id}/preferences` |
| `create_booking` | DISABLED | `eventId`, `lines`, `idempotencyKey`, bearer token | | `POST /api/v1/bookings` |
| `cancel_booking` | DISABLED | `bookingId`, bearer token | `reason`, `idempotencyKey` | `POST /api/v1/bookings/{id}/cancel` |
| `initiate_payment` | DISABLED | `bookingId`, `idempotencyKey`, bearer token | `provider` | `POST /api/payments` |
| `get_payment_status` | DISABLED | `paymentId`, bearer token | | `GET /api/payments/{id}`. Payment controllers are not on `develop` |
| `get_payments_by_booking` | DISABLED | `bookingId`, bearer token | | `GET /api/payments/booking/{bookingId}`. Payment controllers are not on `develop` |
| `update_customer_preferences` | DISABLED | `language`, `notificationChannel`, bearer token | | `PUT /api/customers/{id}/preferences` |

Every input schema sets `additionalProperties` to `false`.

### Customer profile

`get_customer_profile` calls:

```http
GET /api/customers/me
```

The JSON body uses `id`, `firstName`, `lastName`, `email`, `phone` and `createdAt`. Preferences are loaded from the id returned by that profile.

### Example: catalog search

```json
{ "q": "jazz" }
```

`search_events` calls `GET /api/v1/events?q=jazz`. Event Service returns published events only. The MCP token is not forwarded.

### Example: disabled booking write

```json
{
  "eventId": "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8",
  "lines": [{ "ticketTierId": "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity": 2 }],
  "idempotencyKey": "idem-1"
}
```

Result (`isError` true). Booking Service is not called:

```json
{
  "status": "ERROR",
  "code": "CONFIRMATION_UNAVAILABLE",
  "operation": "create_booking",
  "message": "The operation was not executed. create_booking stays disabled until a confirmation is bound to the authenticated user, the exact action and its parameters, with replay protection. A client-supplied userConfirmed flag is not accepted."
}
```

## Error codes

| Code | When |
|---|---|
| `INVALID_ARGUMENTS` | A value fails a local check such as date, id shape or quantity. |
| `CONFIRMATION_UNAVAILABLE` | A write tool was called. No reliable confirmation mechanism exists yet. |
| `CONTRACT_NOT_CONFIRMED` | The operation is still disabled. No HTTP call. |
| `SERVICE_NOT_CONFIGURED` | The contract flag is true and the base URL is missing. |
| `AUTHENTICATION_FAILED` | Missing JWT, missing role, audience mismatch, or downstream HTTP 401/403. |
| `DOWNSTREAM_TIMEOUT` | The response timeout elapsed. |
| `DOWNSTREAM_UNAVAILABLE` | The connection failed. |
| `DOWNSTREAM_HTTP_ERROR` | Any other HTTP 4xx or 5xx. A problem-detail `detail` or `title`, or a JSON `code` and `message`, is included when present. |
| `UNEXPECTED_RESPONSE` | The body was not a JSON object or array, or it was larger than 256 KiB. |
| `MISCONFIGURED` | The operation path or method in configuration cannot be used. |
| `UNEXPECTED_ERROR` | An unexpected failure. The message has no stack trace. |

Failed calls set MCP `isError` to true. They are not rewritten as `status: OK`.

Response objects are scanned for payment-credential field names (`cardNumber`, `cvv`, `cvc`, `pan`, tokens, passwords, secrets) and ticket presentation secrets (`controlCode`). Matching values are replaced with `[redacted]` before they reach the assistant. Profile fields returned by Customer Service, including email and phone, are left intact because that is the published profile contract.

## Connecting the AI Assistant

Point the AI Assistant MCP client at:

```text
http://mcp-tool-server:8090/mcp
```

Use Streamable HTTP. The server name is `ticketflow-mcp`. Send a Keycloak access token whose audience includes `mcp-tool-server`.

The assistant should:

1. Call `tools/list` and treat descriptions starting with `AVAILABLE.` or `DISABLED.` as the source of which calls can run.
2. Treat `create_booking`, `cancel_booking`, `initiate_payment` and `update_customer_preferences` as unavailable until a bound confirmation exists.
3. Show `CONFIRMATION_UNAVAILABLE`, `CONTRACT_NOT_CONFIRMED` and downstream errors to the user instead of assuming the action happened.
4. Send the caller's `Authorization` header on every MCP request.

## Coming next

| When | MCP action |
|---|---|
| Booking controllers land on `develop` after PR #23 | Recheck live `GET /api/v1/me/bookings` and `GET /api/v1/bookings/{id}`, then enable `list_my_bookings` and `get_booking_status` with `contract-confirmed: true` |
| Bound confirmation and delegated authorization | Re-enable the four write tools |
| Payment controllers land on `develop` | Recheck live payment reads, audience `payment-service`, realm role `CUSTOMER`, and booking ownership, then enable `get_payment_status` and `get_payments_by_booking`. Booking status must also be confirmed, because personal Payment reads use it to enforce ownership |
| AI Assistant technical identity | Create a Keycloak identity with audience `mcp-tool-server` and without `CUSTOMER`/`ADMIN` |
| Telegram users | Present a Keycloak user JWT to `/mcp`. Do not invent a weaker authorization path |

Still out of scope unless product asks: notification tools, payment simulate/webhooks, ticket verify, event admin CRUD.

## Tests

`DownstreamHttpTest` uses WireMock for a successful customer `/me` read, audience checks, HTTP 401, HTTP 409, payment timeout, credential redaction, and the write gate.

`ConsequentialOperationTest` checks that booking, payment and preference writes do not call their client.

`McpServerStartupTest` starts the server, rejects `/mcp` without a valid token, lists the fourteen tools, and checks AVAILABLE/DISABLED descriptions.

`PublishedContractAlignmentTest` checks the configured paths against the implemented team contracts.

`McpDownstreamIntegrationTest` drives Streamable HTTP against WireMock. It covers event search and details, price filters, customer `/me`, audience refusal, ticket `USED` and redaction, payment audience checks, writes that stay blocked even when `contract-confirmed` is true, and a technical identity that can call the public Event tools without reaching personal tools.

`McpPreparedReadsIntegrationTest` enables Booking and Payment reads only inside that test context. It checks token forwarding, owner arguments, CUSTOMER and CUSTOMER+ADMIN payment reads, ADMIN-only refusal, technical-identity refusal, missing audiences, missing or invalid authentication, and downstream 403/404 ownership handling.

`LiveEventCatalogIntegrationTest` drives Streamable HTTP against a live Event Service on `http://127.0.0.1:8082` when that process is healthy. MCP authentication in that test still uses the test JWT decoder.

`LivePlatformIntegrationTest` uses the real Keycloak decoder when `MCP_LIVE_CUSTOMER_TOKEN` is present. It can call live Event, Customer and Ticket tools, asserts that Booking and Payment reads stay disabled, and checks Booking owner isolation when a second customer token is provided.
