\# Configuration M2M — Booking Service



\## Objectif



Le client technique `booking-service-m2m` permet à Booking Service

de communiquer avec Event Service via OAuth2 Client Credentials.



\## Nouvelle installation



Le fichier `ticketflow-realm.json` contient la configuration

du client technique et son association avec le scope `event-api`.



Le secret du client doit être récupéré depuis Keycloak et

configuré dans l'environnement local de Booking.



Aucun secret ne doit être enregistré dans Git.



\## Mise à jour d'une instance Keycloak existante



Ne pas supprimer le realm ticketflow, les utilisateurs,

les bases PostgreSQL ou les volumes Docker.



1\. Ouvrir la console d'administration Keycloak.

2\. Sélectionner le realm `ticketflow`.

3\. Aller dans Clients.

4\. Si le client n'existe pas, créer un client OpenID Connect

&#x20;  nommé `booking-service-m2m`.

5\. Configurer :

&#x20;  - Client Authentication : ON

&#x20;  - Service Accounts Roles : ON

&#x20;  - Standard Flow : OFF

&#x20;  - Direct Access Grants : OFF

&#x20;  - Implicit Flow : OFF

&#x20;  - Device Authorization Grant : OFF

&#x20;  - CIBA Grant : OFF

&#x20;  - Full Scope Allowed : OFF

6\. Dans Client Scopes, conserver le scope `basic` comme

&#x20;  scope par défaut et associer le scope existant `event-api`

&#x20;  comme scope optionnel.

7\. Vérifier que le mapper d'audience du scope `event-api`

&#x20;  cible `event-service`.

8\. Si le client existe déjà, conserver son identifiant,

&#x20;  son compte de service et son secret.

9\. Récupérer le Client Secret depuis l'onglet Credentials.



\## Variables d'environnement Booking



\- `BOOKING\_M2M\_CLIENT\_SECRET` : secret du client technique.

\- `BOOKING\_M2M\_TOKEN\_URI` : endpoint de délivrance des jetons.



Endpoint local par défaut :



http://localhost:8180/realms/ticketflow/protocol/openid-connect/token



Booking utilise :

\- Client ID : `booking-service-m2m`

\- Grant type : `client\_credentials`

\- Client authentication method : `client\_secret\_basic`

\- Scope : `event-api`



\## Variables d'environnement Event



\- `EVENT\_BOOKING\_CLIENT\_ID=booking-service-m2m`

\- `EVENT\_BOOKING\_SUBJECT` : claim `sub` du jeton du compte de service.



Le subject doit être récupéré depuis l'instance Keycloak utilisée.

Il ne doit pas être remplacé par un UUID provenant d'une autre instance.



\## Vérification



Obtenir un jeton avec Client Credentials, authentification Basic

et le scope `event-api`.



Vérifier les claims suivants :

\- `iss` : issuer du realm ticketflow utilisé.

\- `azp` : booking-service-m2m.

\- `aud` : contient event-service.

\- `sub` : identifiant du compte de service.



Ne pas publier les secrets ni les jetons dans les logs,

les commits ou les Pull Requests.



\## Intégration future avec Customer Service



Le même client technique pourra être utilisé par Booking

pour vérifier l'éligibilité des clients auprès de Customer Service.



Les scopes, audiences et permissions Customer seront définis

après coordination avec le responsable de Customer Service.

## Intégration Booking → Customer



Le client technique booking-service-m2m est réutilisé pour

la vérification d'éligibilité Customer.



\### Mise à jour d'un realm existant



Sans supprimer le realm ni les données existantes :



1\. Créer le rôle realm customer:eligibility:read.

2\. Attribuer ce rôle au compte de service booking-service-m2m.

3\. Ajouter ce rôle aux scope mappings du client.

4\. Associer customer-api et roles comme scopes optionnels.

5\. Conserver event-api et fullScopeAllowed=false.



\### Scopes OAuth2



\- Event : event-api.

\- Customer : customer-api roles.



Les deux registrations utilisent le même client technique

et le même secret d'environnement, sans partager leur jeton.



Le jeton Customer doit contenir l'audience customer-service

et le rôle customer:eligibility:read.



Le jeton Event conserve l'audience event-service et ne doit

pas contenir le rôle Customer.



Aucun secret ne doit être committé.

## Notification Service M2M

Notification Service utilise le client confidentiel
`notification-service-m2m` avec le flux OAuth2 client_credentials.

### Autorisations

| Service | Scope | Audience JWT | Rôle realm |
|---|---|---|---|
| Booking | booking-api | booking-service | booking:notification:read |
| Event | event-api | event-service | event:notification:read |
| Customer | customer-api | customer-service | customer:notification:read |

Les flux interactifs sont désactivés et fullScopeAllowed
est positionné à false.

Le secret du client est provisionné dans Keycloak et transmis
à Notification Service via NOTIFICATION_M2M_CLIENT_SECRET.
Aucun secret réel ne doit être enregistré dans Git.

L'endpoint interne Event vérifie également le sub du compte
technique Notification. Ce sub dépend de l'environnement
Keycloak et doit être fourni dans la configuration Event.

Les permissions Customer Notification permettent de récupérer le destinataire et ses préférences via un endpoint interne sécurisé.

### Migration des instances Keycloak existantes

Le fichier ticketflow-realm.json sert de référence pour les nouvelles
installations. Un realm ticketflow déjà présent n'est pas automatiquement
mis à jour par l'import au démarrage.

La procédure suivante permet une migration non destructive.

Ne pas supprimer le realm, les utilisateurs, les clients existants,
ni les volumes PostgreSQL. Effectuer une sauvegarde avant toute modification.

#### 1. Créer ou mettre à jour le client technique

Dans la console d'administration Keycloak, sélectionner le realm ticketflow.

Dans Clients, rechercher notification-service-m2m.
Créer le client uniquement s'il n'existe pas.

Configurer les paramètres suivants :

| Paramètre | Valeur |
|---|---|
| Client ID | notification-service-m2m |
| Client type | OpenID Connect |
| Enabled | ON |
| Client authentication | ON |
| Service accounts roles | ON |
| Standard flow | OFF |
| Direct access grants | OFF |
| Full Scope Allowed | OFF |

Ne pas activer les flux interactifs pour ce client technique.

#### 2. Configurer les client scopes

Dans Client scopes, vérifier l'existence des scopes suivants
et leurs mappers d'audience :

| Client scope | Audience JWT |
|---|---|
| booking-api | booking-service |
| event-api | event-service |
| customer-api | customer-service |

Si un scope manque, le créer conformément au realm JSON versionné.
S'il existe, vérifier son mapper sans modifier les autres clients
qui l'utilisent.

Dans Clients > notification-service-m2m > Client scopes :

- Conserver basic comme scope par défaut.
- Associer booking-api comme scope optionnel.
- Associer event-api comme scope optionnel.
- Associer customer-api comme scope optionnel.
- Associer roles comme scope optionnel.

#### 3. Créer les rôles techniques

Dans Realm roles, créer uniquement les rôles manquants :

- booking:notification:read
- event:notification:read
- customer:notification:read

Ces rôles ne sont pas des rôles administrateurs.

#### 4. Attribuer les rôles au compte de service

Dans Clients > notification-service-m2m > Service accounts roles,
attribuer les trois rôles realm précédents au compte :

service-account-notification-service-m2m

Ne pas attribuer de rôle administrateur à ce compte.

#### 5. Configurer les role scope mappings

Dans Clients > notification-service-m2m > Client scopes,
ouvrir le scope dédié du client.

Dans l'onglet Scope, conserver Full Scope Allowed à OFF
et ajouter les trois rôles techniques précédents aux mappings.

Les rôles attribués au compte de service et les rôles autorisés
par les scope mappings doivent être cohérents.

Le client scope roles doit permettre leur présence dans
realm_access.roles du jeton.

#### 6. Récupérer le secret du client

Dans Clients > notification-service-m2m > Credentials,
récupérer le secret propre à l'instance Keycloak.

Ne pas régénérer un secret existant sans coordination avec
les services qui l'utilisent.

Fournir ce secret à Notification Service au moyen de la variable
d'environnement NOTIFICATION_M2M_CLIENT_SECRET.

Ne jamais enregistrer le secret dans Git, le README,
la configuration versionnée ou les journaux.

#### 7. Récupérer le subject du compte de service

Obtenir un access token avec le flux client_credentials
du client notification-service-m2m.

Pour Event Service, demander les scopes event-api et roles.

Décoder localement le payload JWT du jeton obtenu et relever
la claim sub. Ne pas envoyer le jeton vers un site externe.

Le sub est propre au compte de service de l'instance Keycloak.
Il ne doit pas être remplacé par le client ID.

Configurer Event Service avec les propriétés :

- event.security.notification-client-id : notification-service-m2m
- event.security.notification-subject : valeur locale du sub

Le subject doit être fourni via une variable d'environnement,
avec un nom convenu dans ticketflow-config.

#### 8. Vérifier les jetons M2M

Demander séparément trois jetons client_credentials :

| Service cible | Scopes demandés | Audience attendue |
|---|---|---|
| Booking | booking-api roles | booking-service |
| Event | event-api roles | event-service |
| Customer | customer-api roles | customer-service |

Vérifier pour chaque jeton :

- L'issuer correspondant au realm ticketflow.
- La date d'expiration.
- La claim azp correspondant au client notification-service-m2m.
- L'audience attendue.
- La présence du rôle technique nécessaire dans realm_access.roles.
- La cohérence du sub pour un même compte de service.

Les services cibles doivent continuer à vérifier la signature,
l'issuer, l'audience et leurs autorisations propres.

Effectuer ensuite les appels aux endpoints internes protégés.

Un jeton ne portant pas les autorisations exigées doit être refusé.

Aucune suppression ou réinitialisation des données existantes
n'est nécessaire pour cette migration.

Documentation officielle :

- https://www.keycloak.org/server/importExport
- https://www.keycloak.org/docs/latest/server_admin/

### Validation

Les appels réels Notification vers Booking et Event ont été
validés avec Keycloak et PostgreSQL locaux.

La configuration versionnée du realm a été importée
avec succès dans une instance Keycloak isolée.

Les jetons client_credentials obtenus pour les scopes
booking-api et event-api contiennent les audiences et
les rôles attendus.

L'URL frontend du realm a été adaptée uniquement dans
l'instance temporaire, sans modification du realm versionné.