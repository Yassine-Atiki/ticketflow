# customer-service

> Customer profiles: the first business microservice of TicketFlow.

## Concept illustrated
A standalone Spring Boot REST service with its own database. It owns customer
data (name, email, phone). Authentication is delegated to Keycloak; all business endpoints require a valid access token.

## Overview
- **Port:** 8081
- **Database:** PostgreSQL `customer_db` (configuration dans `ticketflow-config`) ; H2 en mémoire uniquement pour les tests
- **Depends on:** Config Server, Discovery Server, PostgreSQL and Keycloak

| Method | Path | Description |
|---|---|---|
| POST | `/api/customers` | Create a customer (ADMIN only, 201 + Location) |
| GET | `/api/customers/me` | Read own profile, 404 if not initialized (CUSTOMER) |
| PUT | `/api/customers/me` | Create or link own profile, idempotent (CUSTOMER, verified email) |
| GET | `/api/customers/{id}` | Get one customer (owner or ADMIN) |
| GET | `/api/customers` | List customers (ADMIN only) |
| PUT | `/api/customers/{id}` | Update a customer (owner or ADMIN) |
| DELETE | `/api/customers/{id}` | Delete a customer (ADMIN only) |

Errors follow RFC 9457 (`ProblemDetail`): 400 validation, 404 not found, 409 duplicate email.

## Package layout
    controllers/   REST endpoints
    service/       business logic
    repos/         Spring Data repositories
    entities/      JPA entities
    dto/           request/response records (the API contract)
    exceptions/    domain exceptions and their HTTP mapping


## Run locally
The service requires a valid Keycloak access token for all business endpoints.
Configure `CUSTOMER_JWT_ISSUER_URI`, `CUSTOMER_JWT_AUDIENCE` and
`CUSTOMER_DB_PASSWORD` before starting the service.

    .\mvnw.cmd -pl services/customer-service spring-boot:run

Swagger UI: http://localhost:8081/swagger-ui/index.html
OpenAPI contract: `src/main/resources/static/openapi.yaml`

## Run with Docker
    docker compose -f infra/docker-compose.yml up --build customer-service

## Run the tests
    .\mvnw.cmd -pl services/customer-service test


## Common pitfalls
- Exposing JPA entities directly in the API couples your contract to your
  database schema: that is why we use `CustomerResponse`.
- `open-in-view` is disabled on purpose to avoid lazy-loading surprises.
- An in-memory database is fine for learning but never shared between
  services: each service owns its data.



## Rôle dans TicketFlow
Gère les comptes clients, les profils et les préférences de notification.
Référence principale des données clients dans TicketFlow. Les intégrations avec les autres services restent à mettre en place.
L'authentification est déléguée à Keycloak : tous les endpoints métier exigent un jeton valide (voir « Sécurité »).

## Fonctionnalités
- CRUD client (`/api/customers`), email unique
- Préférences : langue (fr/en/ar), canal (EMAIL/TELEGRAM) (`/api/customers/{id}/preferences`)
- Prévu : liaison du compte Telegram (FR-017)

## Technologies
Java 21, Spring Boot 4, Spring Data JPA, Spring Cloud Config, Eureka, springdoc-openapi, PostgreSQL 17 (`customer_db`) ou H2.

## Dépendances avec les autres services
| Service | Relation |
|---|---|
| Config Server | fournit la configuration (`customer-service.yml`, dépôt `ticketflow-config`) |
| Discovery Server | enregistrement Eureka |
| Booking Service | Contrat d'intégration à convenir avec Booking (voir la section « Contrat avec Booking ») |
| Notification Service | appelle `GET /api/v1/internal/customers/{sub}/notification-recipient` (client `notification-service-m2m`) |
| AI Assistant | liaison Telegram (prévue) |

## Base de données et configuration
- `application.properties` ne contient que le nom du service et la connexion au Config Server. Le service exige le Config Server au démarrage.
- PostgreSQL : la datasource `customer_db` (utilisateur `customer_user`, `ddl-auto: update`) est dans `customer-service.yml` du dépôt `ticketflow-config` (branche `feature/customer-service`), avec les paramètres JPA, Eureka et Swagger.
- H2 et `ddl-auto=create-drop` sont réservés aux tests (`src/test/resources/application.properties`).
- Intégrité : `customer_preferences.customer_id` est une clé étrangère `ON DELETE CASCADE` vers `customers`.
- Concurrence : `PUT /preferences` verrouille la ligne `customers` (`SELECT ... FOR UPDATE`).
- Identifiants de développement uniquement (script `infra/postgres/init`).

## Lancement
1. `docker compose -f infra/docker-compose.yml up -d postgres`
2. Démarrer `config-server` (8888), puis `discovery-server` (8761)
3. Définir `CUSTOMER_JWT_ISSUER_URI` et `CUSTOMER_JWT_AUDIENCE` (voir « Sécurité »), puis `.\mvnw.cmd -pl services/customer-service spring-boot:run`
4. Swagger UI : http://localhost:8081/swagger-ui/index.html
5. Contrat : `src/main/resources/static/openapi.yaml`

Les tests (`.\mvnw.cmd -pl services/customer-service -am verify`) utilisent H2 et ne nécessitent ni Config Server ni Eureka.

## Contrat avec Booking
`GET /api/v1/internal/customers/{customerId}/eligibility` (`customerId` = `sub` Keycloak) répond `{"customerId": "...", "eligible": true}`, ou 404 si aucun profil n'est lié à ce `sub` (le client doit d'abord appeler `PUT /api/customers/me`). Accès réservé au rôle realm `customer:eligibility:read` avec l'audience `customer-service` et au client `booking-service-m2m` (claim `azp`), sinon 403. Le rôle et le client `booking-service-m2m` sont à valider puis à ajouter au realm commun.

## Contrat avec Notification
`GET /api/v1/internal/customers/{customerId}/notification-recipient` (`customerId` = `sub` Keycloak) répond `{"email", "notificationChannel", "bookingConfirmationEnabled", "remindersEnabled", "eventChangesEnabled"}`, ou 404 si aucun profil n'est lié à ce `sub`. Accès réservé au rôle realm `customer:notification:read`, à l'audience `customer-service` et au client `notification-service-m2m` (claim `azp`). Sans choix du client : confirmation activée, rappels et changements désactivés. `PUT /preferences` accepte ces trois champs ; un champ absent garde la valeur actuelle. Notification doit respecter `notificationChannel` (`EMAIL` ou `TELEGRAM`) et ne pas envoyer d'email à un client qui a choisi `TELEGRAM`.

## Fermeture de compte
Le client (rôle `CUSTOMER`) demande la fermeture avec `PUT /api/customers/me/closure-request`, la consulte avec `GET` et l'annule avec `DELETE`. L'ADMIN liste les demandes avec `GET /api/customers/closure-requests`. Le traitement définitif (`POST /api/customers/closure-requests/{requestId}/process`) est **désactivé** (`409`) tant que les règles de conservation et de traitement des réservations et remboursements ne sont pas validées : la demande est conservée. `DELETE /api/customers/{id}` (suppression administrative) est refusé (`409`) tant qu'une demande de fermeture est en attente. Tant qu'une demande est en attente, l'éligibilité répond `eligible: false`. Rien n'est supprimé automatiquement.

## Sécurité (Keycloak)

Tous les endpoints métier `/api/customers` et `/api/customers/{id}/preferences` exigent un access token Keycloak valide (realm `ticketflow`, audience `customer-service`). Les rôles du realm sont convertis en autorités Spring Security (`ROLE_ADMIN`, `ROLE_CUSTOMER`).

| Endpoint | Autorisation |
|---|---|
| `POST /api/customers` | `ADMIN` uniquement |
| `GET /api/customers` | `ADMIN` uniquement |
| `GET /api/customers/me` | Rôle `CUSTOMER` |
| `PUT /api/customers/me` | Rôle `CUSTOMER` et email vérifié |
| `GET /api/customers/{id}` | Propriétaire du client ou `ADMIN` |
| `PUT /api/customers/{id}` | Propriétaire du client ou `ADMIN` |
| `DELETE /api/customers/{id}` | `ADMIN` uniquement |
| `GET /api/customers/{id}/preferences` | Propriétaire uniquement |
| `PUT /api/customers/{id}/preferences` | Propriétaire uniquement |

Les préférences restent réservées au propriétaire, même si le jeton possède le rôle `ADMIN`.

| Situation | Code HTTP |
|---|---|
| Jeton absent, invalide ou expiré | 401 |
| Rôle insuffisant ou utilisateur non propriétaire | 403 |
| Ressource accessible mais inexistante | 404 |
| Données invalides | 400 |
| Email déjà utilisé | 409 |

### Variables d'environnement

Définir ces variables dans le terminal qui lance le service :

    $env:CUSTOMER_DB_PASSWORD = '<mot-de-passe-local>'
    $env:CUSTOMER_JWT_ISSUER_URI = 'http://localhost:8180/realms/ticketflow'
    $env:CUSTOMER_JWT_AUDIENCE = 'customer-service'

Ne jamais committer les valeurs réelles des secrets.

### Lier un compte Keycloak à un client

`PUT /api/customers/me` crée le profil à partir du jeton, ou rattache le client de même email s'il n'est pas déjà lié. L'email doit être vérifié à chaque appel (sinon 403) et celui du profil lié suit Keycloak : il ne se modifie pas par `PUT /api/customers/{id}` (409). `GET /api/customers/me` lit seulement. Un client supprimé par un administrateur n'est ni recréé ni rattaché à un autre profil (409) ; si un administrateur le recrée, le rattachement redevient possible. En local, `email_verified` se coche dans la console Keycloak. Le lien SQL manuel reste possible.

Le lien est stocké dans `customer_identities` (`subject` = claim `sub`, unique ; `customer_id` unique, `ON DELETE CASCADE`). Hibernate crée la table (`ddl-auto: update`). Les `sub` sont propres à chaque instance Keycloak : chaque membre crée ses comptes (`docs/keycloak-setup.md`, section 9), puis les lie par SQL avec l'ID affiché dans la console d'administration :

    docker exec ticketflow-postgres psql -U postgres -d customer_db -c "insert into customer_identities (subject, customer_id) select '<ID_KEYCLOAK>', id from customers where email = '<email>';"

### Tests automatisés

La suite de tests couvre la conversion des rôles Keycloak, les accès ADMIN, les contrôles de propriété, les accès aux préférences et les opérations CRUD. Exécution :

    .\mvnw.cmd -pl services/customer-service -am verify

## Migrer une base PostgreSQL existante

Une base créée avant Flyway doit être marquée **une seule fois**, après sauvegarde, sans supprimer le volume Docker :

1. Sauvegarde : `docker exec ticketflow-postgres pg_dump -U postgres -f /tmp/customer_db.sql customer_db`.
2. Premier démarrage avec le baseline : `CUSTOMER_FLYWAY_BASELINE=true` (Docker Compose) ou `SPRING_FLYWAY_BASELINEONMIGRATE=true` (IntelliJ).
3. Flyway applique V2 et V3 ; les données sont conservées.
4. Retirer la variable pour les démarrages suivants.

Une base vide ne demande aucune variable.

## Prérequis Docker Compose

- `CUSTOMER_DB_PASSWORD` doit être défini dans le fichier `.env` à la racine (non commité), lu avec `docker compose --env-file .env -f infra/docker-compose.yml ...` : aucun mot de passe par défaut.
- Config Server (8888), Eureka (8761) et Keycloak (8180) doivent être démarrés.
- Customer s'enregistre dans Eureka avec `localhost`, joignable par la Gateway ou Booking lancés sur la machine (IntelliJ).
- Si tous les appelants sont dans Docker : `CUSTOMER_EUREKA_PREFER_IP=true` et `CUSTOMER_EUREKA_HOSTNAME=customer-service`.

## Liaison Telegram (partielle)

Un client peut générer et révoquer un code de liaison. La consommation du code (expiration, usage unique, lien enregistré, révocation du lien) et le contrat avec AI Assistant ne sont pas livrés : la fonctionnalité n'est pas opérationnelle.
