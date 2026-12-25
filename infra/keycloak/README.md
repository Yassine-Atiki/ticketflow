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

Les flux interactifs sont désactivés et fullScopeAllowed
est positionné à false.

Le secret du client est provisionné dans Keycloak et transmis
à Notification Service via NOTIFICATION_M2M_CLIENT_SECRET.
Aucun secret réel ne doit être enregistré dans Git.

L'endpoint interne Event vérifie également le sub du compte
technique Notification. Ce sub dépend de l'environnement
Keycloak et doit être fourni dans la configuration Event.

Les permissions Customer Notification seront ajoutées après
validation du contrat de récupération du destinataire.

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