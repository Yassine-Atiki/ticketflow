# DESIGN - Customer Service

## 1. Architecture interne
controllers -> service -> repos -> base de données.
DTO (records) séparés des entités JPA. Erreurs en ProblemDetail (RFC 9457) via `ApiExceptionHandler`.

## 2. Entités et modèle de données
| Table | Colonnes principales |
|---|---|
| `customers` | id, firstName, lastName, email (unique), phone, createdAt |
| `customer_preferences` | id, customer_id (FK vers customers, unique, ON DELETE CASCADE), language, notificationChannel, bookingConfirmationEnabled, remindersEnabled, eventChangesEnabled |
| `customer_identities` | id, subject (claim `sub` Keycloak, unique), customer_id (FK vers customers, unique, ON DELETE CASCADE) |
| `deleted_accounts` | id, marker (`sub` ou empreinte de l'email, unique), emailMarker, deletedAt |
| `closure_requests` | id, customer_id (FK vers customers, unique, ON DELETE CASCADE), requestedAt |

Le lien préférences -> client est une relation JPA `@OneToOne` côté `CustomerPreferences` uniquement : l'entité `Customer` existante n'est pas modifiée. La colonne `customer_id` et le contrat JSON (`customerId`) sont inchangés.

## 3. Règles métier
- Email normalisé (trim, minuscules) et unique : 409 sinon.
- Préférences absentes : valeurs par défaut `fr`, `EMAIL`, confirmation activée, rappels et changements désactivés (non persistées).
- Langue limitée à fr, en, ar. Client inconnu : 404.
- Suppression d'un client : réservée à ADMIN ; ses préférences et son identité Keycloak sont supprimées par cascade. Elle est refusée (409) tant qu'une demande de fermeture est en attente.
- Création concurrente des préférences : verrou pessimiste sur la ligne du client (SELECT ... FOR UPDATE) afin d'éviter les doublons. Vérifié sur PostgreSQL 17.

## 4. Interactions avec les autres services
- Config Server : configuration non secrète (`customer-service.yml`).
- Eureka : enregistrement du service.
- OpenFeign : les échanges avec Booking (vérification du client) et Notification (lecture des préférences) sont prévus, mais ne sont pas encore implémentés.
- Kafka : aucun usage à ce stade.

## 5. Choix techniques
- `application.properties` : nom du service et connexion au Config Server uniquement. H2 et `create-drop` sont réservés aux tests, avec un `application.properties` de test isolé du Config Server.
- PostgreSQL (`customer_db`, `ddl-auto: update`, convention de l'équipe) : fourni par `customer-service.yml` du dépôt `ticketflow-config` (branche `feature/customer-service`), avec JPA, Eureka et Swagger. Identifiants de développement uniquement.
- Tests d'intégration sur H2 (contrainte unique, FK, verrou) ; pas de Testcontainers à ce stade.

## 6. Points à discuter
- Sécurité : l'authentification JWT et les règles d'autorisation CUSTOMER/ADMIN et propriétaire sont implémentées. Le rattachement sub -> client se fait via `PUT /api/customers/me`. Notification utilise l'endpoint interne `notification-recipient`.
- Endpoints internes `/internal/...` non exposés par le Gateway ?
- Éligibilité pour Booking : `GET /api/v1/internal/customers/{sub}/eligibility`, rôle `customer:eligibility:read` et claim `azp` = `booking-service-m2m`. Première version : éligible si le profil existe et n'a pas de demande de fermeture en attente (règle à valider). Le Gateway ne doit pas exposer `/api/v1/internal/**`.
- Migrations versionnées (Flyway) à la place de `ddl-auto: update` ?
- Automatiser les tests sur PostgreSQL (Testcontainers) ; ils sont pour l'instant lancés à la main sur la base `customer_test`.
- Mot de passe PostgreSQL externalisé via la variable d'environnement CUSTOMER_DB_PASSWORD dans la configuration.
- Liaison Telegram (code à usage unique, révocable) : emplacement et sécurité de la confirmation.
- Contrat OpenAPI : `static/openapi.yaml` (Ticket, Payment) ou `docs/openapi.yaml` (AI Assistant) ?

## 7. Sécurité et autorisation des endpoints

### Authentification JWT
- Spring Security OAuth2 Resource Server valide les jetons Keycloak : signature via JWKS, issuer, expiration et audience `customer-service`.
- Les paramètres sont fournis par `CUSTOMER_JWT_ISSUER_URI` et `CUSTOMER_JWT_AUDIENCE`.
- L'API est sans état (stateless) et CSRF est désactivé, car les requêtes utilisent un Bearer token.
- Le convertisseur `KeycloakRealmRolesConverter` transforme les rôles de `realm_access.roles` en autorités Spring Security (`ROLE_ADMIN`, `ROLE_CUSTOMER`).

### Règles d'autorisation

| Endpoint | Autorisation |
|---|---|
| `POST /api/customers` | `ADMIN` uniquement |
| `GET /api/customers` | `ADMIN` uniquement |
| `GET /api/customers/me` | Rôle `CUSTOMER` |
| `PUT /api/customers/me` | Rôle `CUSTOMER` et email vérifié |
| `GET /api/customers/{id}` | Propriétaire ou `ADMIN` |
| `PUT /api/customers/{id}` | Propriétaire ou `ADMIN` |
| `DELETE /api/customers/{id}` | `ADMIN` uniquement |
| `GET /api/customers/{id}/preferences` | Propriétaire uniquement |
| `PUT /api/customers/{id}/preferences` | Propriétaire uniquement |

### Contrôle de propriété
- `CustomerAccess` vérifie le lien entre le claim `sub` du JWT et le client demandé, grâce à la table `customer_identities`.
- Un administrateur peut consulter et modifier les profils, mais ne peut pas consulter ou modifier les préférences d'un autre client.
- Pour les accès soumis au contrôle de propriété, un utilisateur non propriétaire reçoit 403. Le contrôle effectué avant la vérification d'existence évite de révéler les identifiants des clients.
- `PUT /api/customers/me` (rôle `CUSTOMER`, email vérifié) crée ou rattache le profil de façon idempotente ; `GET` lit seulement (404 sinon).
- Premiers appels simultanés : les contraintes uniques rejettent le second, qui est rejoué une fois dans une nouvelle transaction. Vérifié sur PostgreSQL 17.
- Email d'un profil lié : Keycloak est la référence. `PUT /api/customers/{id}` refuse de le changer (409), même pour ADMIN ; `PUT /api/customers/me` exige un email vérifié à chaque appel et synchronise le profil.
- Suppression et rattachement prennent le même verrou `PESSIMISTIC_WRITE` sur la ligne du client ; lecture du `sub`, traces et suppression sont dans la même transaction. Si la suppression passe avant tout rattachement, seule l'empreinte de l'email est tracée.
- Modification et synchronisation de l'email prennent aussi ce verrou et vérifient les règles après l'avoir acquis. Les traces sont vérifiées avant tout rattachement ou création automatique (409), même vers un profil existant.
- Suppression par ADMIN : le `sub` et une empreinte SHA-256 de l'email sont gardés dans `deleted_accounts` pour empêcher la recréation automatique (409). Pas d'expiration automatique ; les traces sont supprimées quand un ADMIN recrée le client. Une politique de conservation et de purge sera définie avant la production.

### Gestion des accès
- 401 : jeton absent, invalide ou expiré.
- 403 : rôle insuffisant ou utilisateur non propriétaire.
- 404 : ressource inexistante lorsque l'accès est autorisé.
- Les erreurs métier et de validation conservent leurs réponses HTTP prévues (400 et 409 notamment).

### Impact sur les autres services
Notification appelle `GET /api/v1/internal/customers/{sub}/notification-recipient` avec un jeton de service (client `notification-service-m2m`, rôle `customer:notification:read`). Chaque chemin interne n'accepte que son client ; les autres chemins internes sont refusés. La réponse contient le canal choisi (`notificationChannel`), que Notification doit respecter. Le Gateway ne doit pas exposer `/api/v1/internal/**`.

### Tests
Les tests automatisés couvrent la conversion des rôles, les accès ADMIN, les contrôles de propriété, les préférences et les opérations CRUD. La dernière exécution de `mvnw verify` a réussi avec 87 tests, sans échec, sur H2 (PostgreSQL 17 : 71 tests).
## Audit des actions administrateur (FR-020)

- Journal `AUDIT` : action, acteur (`sub`), ressource, `correlationId` (en-tête `X-Correlation-Id` s'il est un UUID, sinon un UUID est généré) ; l'horodatage vient du logger.
- Aucune donnée personnelle ni jeton. Seules les opérations réussies d'un ADMIN sont notées.
- Limite : journal applicatif uniquement, sa conservation dépend de la plateforme de logs.

## Pagination

- `page` (défaut 0) et `size` (défaut 20, maximum 100) sur la liste des clients et des demandes de fermeture ; total dans l'en-tête `X-Total-Count`. Une valeur hors bornes est ramenée dans les bornes, sans erreur 400.

## Migrations (Flyway)

- Schéma versionné dans `db/migration` ; une base créée par `ddl-auto` est marquée version 1 par un baseline activé une seule fois, puis V3 la met à niveau.
- `ddl-auto: validate` est défini dans `ticketflow-config` (PR séparée).

## Liaison Telegram (FR-017, partielle)

- Le client obtient un code unique de 10 minutes et peut le révoquer ; seule son empreinte SHA-256 est stockée.
- Reste à définir avec AI Assistant : la validation du code par le bot (usage unique) et le service propriétaire du lien.
