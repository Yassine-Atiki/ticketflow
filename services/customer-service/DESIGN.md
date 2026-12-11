# DESIGN - Customer Service

## 1. Architecture interne
controllers -> service -> repos -> base de données.
DTO (records) séparés des entités JPA. Erreurs en ProblemDetail (RFC 9457) via `ApiExceptionHandler`.

## 2. Entités et modèle de données
| Table | Colonnes principales |
|---|---|
| `customers` | id, firstName, lastName, email (unique), phone, createdAt |
| `customer_preferences` | id, customer_id (FK vers customers, unique, ON DELETE CASCADE), language, notificationChannel |
| `customer_identities` | id, subject (claim `sub` Keycloak, unique), customer_id (FK vers customers, unique, ON DELETE CASCADE) |

Le lien préférences -> client est une relation JPA `@OneToOne` côté `CustomerPreferences` uniquement : l'entité `Customer` existante n'est pas modifiée. La colonne `customer_id` et le contrat JSON (`customerId`) sont inchangés.

## 3. Règles métier
- Email normalisé (trim, minuscules) et unique : 409 sinon.
- Préférences absentes : valeurs par défaut `fr`, `EMAIL` (non persistées).
- Langue limitée à fr, en, ar. Client inconnu : 404.
- Suppression d'un client : ses préférences sont supprimées par la base (cascade).
- Création concurrente des préférences : verrou pessimiste sur la ligne du client (`SELECT ... FOR UPDATE`), donc une seule ligne et jamais de 500.

## 4. Interactions avec les autres services
- Config Server : configuration non secrète (`customer-service.yml`).
- Eureka : enregistrement du service.
- OpenFeign (entrant, prévu) : Booking vérifie le client, Notification lit les préférences.
- Kafka : aucun usage à ce stade.

## 5. Choix techniques
- `application.properties` : nom du service et connexion au Config Server uniquement. H2 et `create-drop` sont réservés aux tests, avec un `application.properties` de test isolé du Config Server.
- PostgreSQL (`customer_db`, `ddl-auto: update`, convention de l'équipe) : fourni par `customer-service.yml` du dépôt `ticketflow-config` (branche `main`), avec JPA, Eureka et Swagger. Identifiants de développement uniquement.
- Tests d'intégration sur H2 (contrainte unique, FK, verrou) ; pas de Testcontainers à ce stade.

## 6. Points à discuter
- Sécurité (suite) : protéger les autres endpoints (rôles `CUSTOMER`, `ADMIN`), créer le lien `sub` -> client à l'inscription, jeton de service pour Notification (voir §7).
- Endpoints internes `/internal/...` non exposés par le Gateway ?
- Contrat avec Booking : identifiant numérique côté Customer contre UUID prévu côté Booking, et endpoint d'éligibilité à définir.
- Migrations versionnées (Flyway) à la place de `ddl-auto: update` ?
- Tests sur PostgreSQL réel (Testcontainers) pour valider le verrou `FOR UPDATE`.
- Externalisation des mots de passe, même pour le développement.
- Liaison Telegram (code à usage unique, révocable) : emplacement et sécurité de la confirmation.
- Contrat OpenAPI : `static/openapi.yaml` (Ticket, Payment) ou `docs/openapi.yaml` (AI Assistant) ?

## 7. Sécurité des préférences
- Spring Security OAuth2 Resource Server. Issuer et audience viennent de `customer-service.yml` (`${CUSTOMER_JWT_ISSUER_URI}`, `${CUSTOMER_JWT_AUDIENCE}`), sur le modèle de Booking. Signature (JWKS), issuer, expiration et audience `customer-service` sont vérifiés par le framework.
- Seuls `GET` et `PUT /api/customers/{id}/preferences` exigent un jeton (`SecurityConfig`). CSRF désactivé et sessions sans état, car l'API est appelée avec un Bearer token. Les autres endpoints restent ouverts dans cette itération.
- Propriété : `CustomerAccess` vérifie dans `customer_identities` que le `sub` du jeton est lié au client du chemin. Sinon 403 (ProblemDetail).
- Le contrôle de propriété passe avant la vérification d'existence : un id inexistant donne 403 et non 404, pour ne pas révéler quels clients existent. C'est un changement de contrat par rapport à la version précédente.
- Table `customer_identities` plutôt qu'une colonne dans `customers` : l'entité `Customer` reste intacte, et la suppression d'un client supprime son lien (cascade).
- Le lien est créé par SQL pour l'instant. Pas de rattachement automatique par e-mail, car rien ne garantit que l'e-mail Keycloak est vérifié.
- Les rôles (`realm_access.roles`) ne sont pas encore exploités : la propriété suffit pour ces deux endpoints.
- Impact sur Notification : il ne peut plus lire les préférences sans le jeton du client. Options à discuter : jeton de service (client credentials) avec un rôle dédié, ou endpoint interne non exposé par le Gateway.
- Tests : `PreferencesSecurityTest` (6 cas, jetons simulés, l'audience n'y est pas vérifiée) et vérification manuelle avec deux comptes Keycloak (voir README).
