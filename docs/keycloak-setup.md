# TicketFlow — Guide d'installation et d'utilisation de Keycloak

## 1. Introduction

Keycloak est le serveur central d'identité et d'authentification retenu pour le projet TicketFlow.

Il permet de centraliser la gestion des utilisateurs, l'authentification, les rôles métier et la génération des jetons d'accès JWT utilisés pour sécuriser les API.

L'infrastructure est configurée pour permettre à chaque membre de l'équipe de disposer d'une instance locale indépendante, reposant sur une configuration commune versionnée dans le dépôt GitHub.

Ce guide concerne exclusivement l'environnement de développement.

## 2. Technologies utilisées

| Technologie | Version / configuration |
|---|---|
| Keycloak | 26.8.2 |
| PostgreSQL | 17 |
| Docker Compose | V2 |
| Authentification | OpenID Connect |
| Autorisation | OAuth 2.0 |
| Jetons d'accès | JWT |
| Algorithme de signature | RS256 |
| Flux d'authentification | Authorization Code avec PKCE S256 |

## 3. Configuration commune

| Paramètre | Valeur |
|---|---|
| Realm | `ticketflow` |
| URL Keycloak | `http://localhost:8180` |
| Port PostgreSQL local | `5433` |
| Base de données Keycloak | `keycloak_db` dans `.env.example` |
| Issuer JWT | `http://localhost:8180/realms/ticketflow` |
| Durée de validité de l'Access Token | 5 minutes |

### 3.1. Rôles métier

| Rôle | Responsabilité générale |
|---|---|
| `CUSTOMER` | Client de la plateforme |
| `ORGANIZER` | Organisateur d'événements |
| `ADMIN` | Administrateur métier de TicketFlow |

Le rôle métier `ADMIN` du realm `ticketflow` est différent du compte d'administration technique de Keycloak appartenant au realm `master`.

Les permissions précises associées à ces rôles devront être implémentées dans les microservices.

### 3.2. Clients d'authentification

| Client | Utilisation |
|---|---|
| `ticketflow-frontend` | Authentification depuis Angular |
| `ticketflow-postman` | Tests des API avec Postman |

Ces deux clients sont publics et utilisent Authorization Code avec PKCE S256. Aucun Client Secret n'est nécessaire.

### 3.3. Clients microservices et audiences

| Microservice | Audience JWT | Client Scope |
|---|---|---|
| Booking Service | `booking-service` | `booking-api` |
| Customer Service | `customer-service` | `customer-api` |
| Event Service | `event-service` | `event-api` |
| Payment Service | `payment-service` | `payment-api` |
| Ticket Service | `ticket-service` | `ticket-api` |

Les scopes métier sont optionnels sur les clients Angular et Postman.

Lorsqu'un scope métier est demandé, son Audience Mapper ajoute l'audience correspondante dans le jeton d'accès JWT.

Par exemple, demander `booking-api` permet d'obtenir un JWT contenant l'audience `booking-service`.

Une audience ne constitue toutefois pas une permission métier. Chaque API devra également vérifier les rôles et les autorisations nécessaires.

## 4. Prérequis

Avant de commencer, assurez-vous de disposer de :

- Docker Desktop installé et démarré.
- Docker Compose V2.
- Git.
- Postman Desktop pour les tests d'authentification.
- Une copie locale à jour du dépôt TicketFlow contenant l'intégration Keycloak.

Exécutez les commandes PowerShell depuis la racine du projet. Les blocs marqués `sh` s'exécutent dans le conteneur PostgreSQL.

## 5. Configuration des variables d'environnement

Les services indépendants de Keycloak peuvent démarrer avec les commandes Compose existantes, sans fichier `.env`. Par exemple, pour PostgreSQL et Kafka seuls :

```powershell
docker compose -f infra/docker-compose.yml up -d postgres kafka
```

Sur un volume neuf, PostgreSQL crée les six bases métier même si les variables Keycloak manquent. Il ignore alors la création de la base et du rôle Keycloak. Pour ajouter Keycloak à ce volume par la suite, suivez la section 6.2.

Le dépôt fournit un fichier `.env.example` contenant les variables nécessaires au démarrage de Keycloak.

Si vous ne disposez pas déjà d'un fichier `.env`, créez-le avec :

```powershell
if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
}
```

Ouvrez ensuite `.env` et renseignez les variables demandées.

| Variable | Description |
|---|---|
| `KC_DB_NAME` | Nom de la base PostgreSQL de Keycloak |
| `KC_DB_USERNAME` | Utilisateur PostgreSQL de Keycloak |
| `KC_DB_PASSWORD` | Mot de passe PostgreSQL de Keycloak |
| `KC_BOOTSTRAP_ADMIN_USERNAME` | Administrateur initial de Keycloak |
| `KC_BOOTSTRAP_ADMIN_PASSWORD` | Mot de passe de l'administrateur initial |

Pour une nouvelle installation, chaque membre peut définir ses propres mots de passe locaux.

Si une base Keycloak existe déjà, `KC_DB_NAME`, `KC_DB_USERNAME` et `KC_DB_PASSWORD` doivent correspondre à la base et au rôle PostgreSQL existants.

Le fichier `.env` est ignoré par Git et ne doit jamais être publié. Gardez le mot de passe PostgreSQL sur une seule ligne. Dans `.env`, entourez de guillemets simples les valeurs contenant des caractères tels que `$` ou `#`.

Vérifiez la configuration Docker Compose :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml config --quiet
```

Cette commande vérifie la configuration Compose. Au démarrage, Keycloak signale la première variable manquante. Si les variables sont présentes mais que PostgreSQL refuse la connexion, vérifiez les noms et le mot de passe du rôle existant.

## 6. Installation de Keycloak

Le démarrage de Keycloak est optionnel. Ciblez le service `keycloak` comme dans les commandes ci-dessous, ou activez son profil avec `--profile keycloak`.

Deux situations doivent être distinguées.

### 6.1. Cas A — Nouvelle installation de TicketFlow

Cette procédure concerne les membres ne disposant pas encore d'un volume PostgreSQL initialisé pour TicketFlow.

Exécutez :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml up -d postgres keycloak
```

Lors du premier démarrage :

1. PostgreSQL initialise les six bases de données métier.
2. La base Keycloak et son utilisateur PostgreSQL sont créés.
3. Keycloak se connecte à PostgreSQL.
4. Le fichier `infra/keycloak/ticketflow-realm.json` est automatiquement importé.
5. Keycloak génère ses propres clés cryptographiques.
6. Le compte d'administration initial est créé dans le realm `master`.

Aucune création manuelle des clients, rôles, scopes et Audience Mappers n'est nécessaire.

Passez ensuite à la section 7.

### 6.2. Cas B — Installation avec un ancien volume PostgreSQL

Cette procédure concerne les membres utilisant déjà PostgreSQL pour leurs microservices avant l'intégration de Keycloak.

Les scripts d'initialisation PostgreSQL ne sont pas automatiquement réexécutés lorsque le volume contient déjà des données.

Il est donc nécessaire de vérifier la présence de la base et de l'utilisateur PostgreSQL dédiés à Keycloak.

**Ne supprimez pas votre volume PostgreSQL existant.**

#### Étape 1 — Démarrer PostgreSQL

Conservez le même projet Docker Compose et le même volume PostgreSQL que ceux utilisés précédemment.

```powershell
$composeArgs = @('--env-file', '.env', '-f', 'infra/docker-compose.yml')

docker compose @composeArgs up -d --no-deps --wait postgres
```

#### Étape 2 — Vérifier la base et l'utilisateur

```powershell
@'
\getenv kc_db KC_DB_NAME
\getenv kc_role KC_DB_USERNAME
SELECT EXISTS (
    SELECT 1 FROM pg_roles
    WHERE rolname = :'kc_role'
) AS role_present,
EXISTS (
    SELECT 1 FROM pg_database
    WHERE datname = :'kc_db'
) AS base_presente;
'@ | docker compose @composeArgs exec -T postgres psql -X -w -U postgres -d postgres -v ON_ERROR_STOP=1
```

Interprétez le résultat :

| `role_present` | `base_presente` | Action |
|---|---|---|
| `f` | `f` | Exécuter le script d'initialisation Keycloak |
| `t` | `t` | Vérifier les identifiants, la connexion et le propriétaire de la base |
| `t` | `f` | Contacter le responsable de l'infrastructure |
| `f` | `t` | Contacter le responsable de l'infrastructure |

Les deux derniers cas nécessitent une intervention spécifique et ne doivent pas être corrigés par une suppression de données.

#### Étape 3 — Initialiser la base Keycloak si nécessaire

Uniquement si la base et le rôle sont tous les deux absents :

```powershell
docker compose @composeArgs exec -T --user postgres postgres sh /docker-entrypoint-initdb.d/02-init-keycloak.sh
```

Le script utilise les variables d'environnement configurées précédemment. Conservez `-T` pour l'exécution non interactive. PostgreSQL reçoit un vérificateur de mot de passe calculé côté client.

#### Étape 4 — Vérifier la connexion PostgreSQL

Ouvrez un shell dans le conteneur PostgreSQL :

```powershell
docker compose @composeArgs exec postgres sh
```

Exécutez ensuite, depuis ce shell :

```sh
PGPASSWORD="$KC_DB_PASSWORD" psql \
  -h 127.0.0.1 \
  -p 5432 \
  -U "$KC_DB_USERNAME" \
  -d "$KC_DB_NAME" \
  -w \
  -c "SELECT current_user, current_database(), pg_get_userbyid(datdba) AS database_owner FROM pg_database WHERE datname = current_database();"
```

Le port `5432` est celui de PostgreSQL dans le conteneur. Vérifiez que `database_owner` correspond à `KC_DB_USERNAME`.

Quittez le shell avec :

```sh
exit
```

Si la connexion échoue, ne modifiez pas les mots de passe ou privilèges existants sans identifier la cause.

#### Étape 5 — Démarrer Keycloak

```powershell
docker compose @composeArgs up -d keycloak
```

Cette procédure permet d'ajouter Keycloak tout en préservant les bases de données métier existantes.

## 7. Vérification du démarrage

Vérifiez l'état des conteneurs :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml ps --all postgres keycloak
```

PostgreSQL et Keycloak doivent être opérationnels.

En cas de problème, consultez les journaux de Keycloak :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml logs --tail=100 keycloak
```

### Endpoints disponibles

| Endpoint | URL |
|---|---|
| Console d'administration | `http://localhost:8180/admin/` |
| OpenID Connect Discovery | `http://localhost:8180/realms/ticketflow/.well-known/openid-configuration` |
| JWKS | `http://localhost:8180/realms/ticketflow/protocol/openid-connect/certs` |

L'endpoint JWKS fournit les clés publiques nécessaires à la vérification cryptographique des JWT.

Les endpoints de découverte et JWKS doivent retourner des documents JSON.

## 8. Accès à la console d'administration

Ouvrez :

`http://localhost:8180/admin/`

Lors d'une nouvelle installation, connectez-vous avec les identifiants d'administration initiale configurés dans votre fichier `.env`.

Si Keycloak était déjà initialisé, utilisez votre compte d'administration existant. Modifier les variables de bootstrap ne réinitialise pas les comptes déjà créés.

Sélectionnez ensuite le realm `ticketflow`.

La configuration commune contient :

- 13 clients, incluant les clients natifs Keycloak.
- 21 Client Scopes.
- 3 rôles métier.
- 43 Protocol Mappers, dont 5 Audience Mappers.

Ces éléments sont automatiquement importés sur une instance neuve.

## 9. Création des utilisateurs de test

Les utilisateurs ne sont volontairement pas inclus dans le fichier d'export du realm.

Chaque membre doit créer ses propres comptes de test locaux.

Comptes recommandés :

| Username | Rôle à attribuer |
|---|---|
| `customer_test` | `CUSTOMER` |
| `organizer_test` | `ORGANIZER` |
| `admin_test` | `ADMIN` |

Pour créer un utilisateur :

1. Sélectionnez le realm `ticketflow`.
2. Accédez à **Users**.
3. Cliquez sur **Add user**.
4. Renseignez les informations nécessaires, puis enregistrez.
5. Accédez à **Credentials**.
6. Cliquez sur **Set password**.
7. Définissez un mot de passe local.
8. Désactivez l'option **Temporary** pour les comptes de test.
9. Accédez à **Role mapping**.
10. Cliquez sur **Assign role** et sélectionnez le rôle métier correspondant.

Les utilisateurs et leurs mots de passe restent propres à chaque instance locale.

## 10. Authentification et génération d'un JWT avec Postman

### 10.1. Configuration OAuth 2.0

Dans Postman Desktop, ouvrez une requête ou une collection et accédez à l'onglet **Authorization**.

Sélectionnez **OAuth 2.0** et configurez un nouveau token.

| Paramètre | Valeur |
|---|---|
| Grant Type | Authorization Code (With PKCE) |
| Callback URL | `https://oauth.pstmn.io/v1/browser-callback` |
| Authorize using browser | Activé |
| Auth URL | `http://localhost:8180/realms/ticketflow/protocol/openid-connect/auth` |
| Access Token URL | `http://localhost:8180/realms/ticketflow/protocol/openid-connect/token` |
| Client ID | `ticketflow-postman` |
| Client Secret | Vide |
| Code Challenge Method | SHA-256 |
| Client Authentication | Send client credentials in body |

### 10.2. Choisir le scope métier

Selon le microservice ciblé :

| Microservice | Scope Postman |
|---|---|
| Booking | `openid booking-api` |
| Customer | `openid customer-api` |
| Event | `openid event-api` |
| Payment | `openid payment-api` |
| Ticket | `openid ticket-api` |

Il est également possible de demander plusieurs scopes dans une même authentification.

### 10.3. Obtenir le token

1. Cliquez sur **Get New Access Token**.
2. Connectez-vous avec votre utilisateur de test.
3. Cliquez sur **Use Token**.
4. Postman pourra transmettre l'Access Token dans l'en-tête HTTP :

```http
Authorization: Bearer <access_token>
```

Le token possède une durée de validité de cinq minutes.

Si Keycloak réutilise une session SSO existante, déconnectez-vous de celle-ci avant de tester un autre utilisateur.

### 10.4. Vérifier le contenu du JWT

Exemple simplifié des claims décodés du jeton d'accès pour Booking Service :

```json
{
  "iss": "http://localhost:8180/realms/ticketflow",
  "aud": ["booking-service", "account"],
  "azp": "ticketflow-postman",
  "preferred_username": "customer_test",
  "realm_access": {
    "roles": ["CUSTOMER"]
  }
}
```

D'autres rôles et claims natifs de Keycloak peuvent également être présents. Le claim `aud` peut être une chaîne ou un tableau selon le nombre d'audiences.

Les principaux claims à contrôler sont :

| Claim | Signification |
|---|---|
| `iss` | Émetteur du jeton |
| `sub` | Identifiant unique de l'utilisateur |
| `aud` | Destinataires du jeton |
| `azp` | Client ayant demandé le jeton |
| `exp` | Date d'expiration |
| `realm_access.roles` | Rôles de l'utilisateur |

Le décodage du JWT seul ne permet pas de vérifier son authenticité. Sa signature doit être vérifiée à partir des clés publiques JWKS.

Ne partagez jamais vos JWT bruts sur GitHub ou dans les conversations de groupe.

## 11. Gestion des instances locales

Chaque membre possède sa propre instance Keycloak, sa propre base de données, ses propres utilisateurs et ses propres clés cryptographiques.

Le fichier `ticketflow-realm.json` permet de partager uniquement la configuration commune.

Un JWT généré par l'instance d'un membre n'est pas destiné à être validé par l'instance locale d'un autre membre, car leurs clés cryptographiques sont différentes.

Pour les tests distribués entre plusieurs ordinateurs, une instance Keycloak commune accessible par les différents participants devra être définie séparément.

## 12. Redémarrage et persistance

Pour arrêter uniquement Keycloak :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml stop keycloak
```

Pour le redémarrer :

```powershell
docker compose --env-file .env -f infra/docker-compose.yml up -d keycloak
```

Si le realm `ticketflow` existe déjà, Keycloak ignore automatiquement son import au démarrage.

Les utilisateurs, les clés cryptographiques et les configurations persistées sont conservés.

**Important :** une modification du fichier `ticketflow-realm.json` ne met pas automatiquement à jour un realm déjà existant. Les futures évolutions devront être appliquées selon une procédure de migration commune.

## 13. Règles de sécurité et de collaboration

- Ne jamais versionner le fichier `.env`.
- Conserver les sauvegardes PostgreSQL et les exports Keycloak bruts hors du dépôt, ou dans les dossiers locaux ignorés `backups/` et `keycloak-export/`.
- Ne jamais supprimer le volume PostgreSQL `postgres_data` pour résoudre un problème Keycloak.
- Ne jamais utiliser `docker compose down -v` sur une infrastructure contenant des données à conserver.
- Ne jamais écraser un realm existant sans validation préalable.
- Ne pas modifier indépendamment la configuration commune des rôles, clients et scopes sans coordination avec l'équipe.
- Respecter la centralisation des configurations applicatives via Spring Cloud Config et le dépôt `ticketflow-config`.
- Conserver Keycloak en mode développement et accessible localement tant qu'une infrastructure partagée ou de production n'a pas été définie.

## 14. Intégration future avec les microservices

La mise en place de Keycloak constitue la première étape de la sécurisation de TicketFlow.

Chaque microservice devra ensuite intégrer Spring Security OAuth2 Resource Server et appliquer les contrôles suivants :

- Validation de la signature cryptographique du JWT.
- Validation de l'issuer.
- Validation de l'expiration.
- Validation de l'audience propre au microservice.
- Extraction des rôles métier.
- Contrôle des permissions des endpoints.
- Contrôle de l'identité et de la propriété des ressources lorsque nécessaire.

Les paramètres applicatifs correspondants devront être centralisés dans `ticketflow-config`.

La présence d'une audience ou d'un rôle dans le JWT ne suffit pas, à elle seule, à autoriser toutes les opérations sur une API.

La sécurisation des microservices, de l'API Gateway, des communications inter-microservices et l'intégration Angular seront traitées séparément.

## 15. Dépannage

| Problème | Solution recommandée |
|---|---|
| Keycloak ne démarre pas | Consulter les journaux Docker |
| Connexion PostgreSQL refusée | Vérifier la base, le rôle et les identifiants du `.env` |
| Realm `ticketflow` absent | Vérifier le montage du JSON et l'option `--import-realm` |
| JWT expiré | Générer un nouveau token |
| Audience absente | Vérifier le scope demandé dans Postman |
| Rôle métier absent | Vérifier le Role Mapping de l'utilisateur |
| Mauvais utilisateur connecté | Déconnecter la session SSO précédente |
| Port 8180 occupé | Libérer le port ou adapter ensemble le port publié, le `frontendUrl` du realm et les URL de connexion, dont celles de Postman |
| Modification du JSON non appliquée | Le realm existe déjà ; une migration est nécessaire |

## 16. État de validation

L'infrastructure a été testée sur des environnements Docker isolés.

| Scénario | Résultat |
|---|---|
| Installation neuve | Validé |
| Import automatique du realm | Validé |
| Génération de clés indépendantes | Validé |
| Authentification Authorization Code avec PKCE | Validé |
| Signature JWT RS256 | Validé |
| Validation et rejet des audiences dans le validateur JWT de test | Validé |
| Redémarrage avec persistance des données | Validé |
| Intégration sur un ancien volume PostgreSQL sans base ni rôle Keycloak | Validé |
| Intégration Spring Security dans les microservices | À réaliser |

Le cas d'un ancien volume PostgreSQL contenant uniquement la base ou uniquement le rôle Keycloak nécessite encore une procédure spécifique.

Les tests de reproductibilité n'ont entraîné aucune modification de l'infrastructure principale ni des bases de données métier existantes.

## 17. Documentation officielle

- [Documentation Keycloak](https://www.keycloak.org/documentation)
- [Import et export des realms](https://www.keycloak.org/server/importExport)
- [Documentation Docker Compose](https://docs.docker.com/compose/)
- [Image Docker officielle de PostgreSQL](https://hub.docker.com/_/postgres)
