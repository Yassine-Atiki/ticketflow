# Notification Service

Microservice de notifications TicketFlow développé avec Java 21 et Spring Boot 4.0.8, conformément à FR-014.

Le service assure la gestion persistante des confirmations de réservation, des rappels automatiques et des notifications de changements importants d'événements.

Il utilise Kafka pour la communication événementielle, PostgreSQL pour la persistance, Flyway pour les migrations, OpenFeign pour les communications interservices, Keycloak pour l'authentification OAuth2 M2M et Resend pour l'envoi des emails.

Le document [DESIGN.md](DESIGN.md) présente l'architecture, les règles métier, les mécanismes de fiabilité et les contrats interservices.

## État d'avancement

| Fonctionnalité | État |
|---|---|
| Consommation Kafka de BookingConfirmed | Implémentée et testée |
| Persistance et déduplication des notifications | Validées |
| Gestion des reprises et des erreurs | Validée |
| Adaptateur d'envoi Resend | Acceptation réelle par le fournisseur vérifiée en test isolé |
| Intégration Booking avec OAuth2 M2M | Validée en intégration réelle |
| Intégration Event avec OAuth2 M2M | Validée en environnement isolé |
| Planification automatique des rappels | Implémentée et testée |
| Revalidation des rappels avant envoi | Implémentée et testée unitairement |
| Intégration Customer complète | Validée en intégration réelle |
| Consommateur EventUpdated (replanification des rappels) | Implémenté et testé, désactivé par défaut |
| Récupération des destinataires d'annulation collective | Implémentée et testée |
| Consommateur EventCancelled | Implémenté et testé, désactivé par défaut |
| Neutralisation des rappels à l'annulation | Implémentée et testée |
| Livraison des notifications CANCELLED | Implémentée et testée unitairement |
| Validation de bout en bout | Changements Event validés en environnement isolé ; Saga collective et contrat de fermeture à finaliser |

Les traitements dont les dépendances interservices ne sont pas encore validées restent désactivés par défaut.

## Lancement local

Démarrer Eureka sur le port 8761 et Config Server sur le port 8888. La configuration centrale doit contenir `notification-service.yml`. Depuis IntelliJ, lancer `NotificationServiceApplication` avec le JDK 21. Depuis la racine du dépôt, l'équivalent sous PowerShell est le suivant.

```powershell
.\mvnw.cmd -pl services/notification-service spring-boot:run
```

`CONFIG_SERVER_URL` permet de changer l'adresse de Config Server, qui utilise `http://localhost:8888` par défaut.

Les modifications de configuration relatives à la planification automatique des rappels sont publiées sur la branche `fix/notification-config` du dépôt `ticketflow-config` (PR #14). Leur fusion dans main reste distincte.

Avant le lancement, vérifier que la branche de configuration utilisée est publiée et accessible depuis Config Server. La variable `SPRING_CLOUD_CONFIG_LABEL` permet de sélectionner le label correspondant.

Pour la persistance, configurer `spring.datasource.url`, `spring.datasource.username` et le mot de passe de la base `notification_db` dans l'environnement. Flyway initialise la table des demandes au démarrage.

Le consommateur `booking.confirmed` reste désactivé par défaut. Pour l'activer, définir `notification.booking-listener.enabled=true` et renseigner `spring.kafka.bootstrap-servers`. Il enregistre une demande d'e-mail distincte par événement. Les erreurs sont traitées par une reprise bornée et un transfert vers le DLT, conformément aux scénarios documentés dans [INTEGRATION_TESTS.md](INTEGRATION_TESTS.md).

Le traitement planifié des demandes est désactivé par défaut. `notification.delivery.enabled=true` requiert les adaptateurs `RecipientLookup` et `EmailSender` (ce dernier doit dédupliquer les envois par `eventId`). Le traitement interroge les demandes `PENDING` toutes les 5 secondes par défaut (`notification.delivery.poll-delay-ms`), limite les reprises à trois tentatives au total et attend 30 secondes après un échec. Une demande épuisée passe à `FAILED`. Les adaptateurs simulés sont réservés aux tests ; ne pas activer le traitement avant leur intégration réelle.

L'intégration Customer est pilotée par `notification.customer.enabled` (variable `NOTIFICATION_CUSTOMER_ENABLED`). Elle active le client OpenFeign vers `GET /api/v1/internal/customers/{customerId}/notification-recipient` et l'authentification client credentials `notification-service-m2m` (secret `NOTIFICATION_M2M_CLIENT_SECRET`, token endpoint `NOTIFICATION_M2M_TOKEN_URI`). `notification.delivery.enabled=true` exige simultanément `notification.customer.enabled=true` et un adaptateur d'envoi ; sinon le démarrage échoue au lieu d'ignorer silencieusement des confirmations. Un 404 Customer marque la demande `SKIPPED` sans envoi ; toute autre erreur HTTP ou réponse incomplète (préférence absente, adresse manquante) reste `PENDING` puis `FAILED` après trois tentatives. Les chemins HTTP techniques (actuator, OpenAPI, Swagger UI) restent ouverts ; tout autre chemin HTTP est refusé tant qu'aucune API métier n'est définie.

L'intégration Booking est pilotée par `notification.booking.enabled` (variable `NOTIFICATION_BOOKING_ENABLED`) et l'intégration Event par `notification.event.enabled` (variable `NOTIFICATION_EVENT_ENABLED`), toutes deux désactivées par défaut et indépendantes de l'intégration Customer. L'intégration Event consomme `GET /api/v1/internal/events/{eventId}/notification-snapshot` (statuts `DRAFT`, `PUBLISHED`, `CLOSED`, `CANCELLATION_PENDING`, `CANCELLED`, dates UTC, lieu) avec la registration `notification-event-m2m` (client `notification-service-m2m`, audience JWT `event-service`, rôle realm proposé `event:notification:read`, URL `NOTIFICATION_EVENT_BASE_URL`).

Le scope OAuth2 `event-api` et l'audience JWT `event-service` ont été vérifiés dans un environnement Keycloak local isolé. Le client `notification-service-m2m` dispose du rôle realm `event:notification:read` dans la configuration proposée.

L'intégration de cette configuration dans le realm partagé reste à vérifier avant activation définitive. La livraison des rappels et les notifications de changement restent désactivées tant que leurs dépendances ne sont pas entièrement validées.

L'adaptateur Resend peut être sélectionné explicitement avec `NOTIFICATION_EMAIL_PROVIDER=resend`. Fournir `NOTIFICATION_RESEND_API_KEY` et `NOTIFICATION_EMAIL_FROM` uniquement dans l'environnement d'exécution, jamais dans Git. Sans sélection, aucun adaptateur réel n'est créé. Conserver `NOTIFICATION_DELIVERY_ENABLED=false` jusqu'à validation du contrat Customer et du fournisseur. La date du premier traitement est persistée avant tout envoi. Une demande encore en attente après 23 heures passe à `REVIEW_REQUIRED` sans renvoi automatique, par prudence, vis-à-vis de la fenêtre d'idempotence de 24 heures du fournisseur ; vérifier son résultat auprès du fournisseur avant toute intervention manuelle. Le statut `SENT` représente une acceptation par le fournisseur, pas une confirmation de réception dans la boîte du client.

## Notifications d'annulation collective

L'annulation collective d'un événement suit trois étapes : consommation de l'événement final `EventCancelled`, neutralisation des rappels en attente, puis livraison des emails d'annulation.

### Consommateur EventCancelled

Le consommateur écoute `${notification.kafka.topics.event-cancelled:event.cancelled}` et est activé par `notification.event-cancelled.enabled=true` (variable `NOTIFICATION_EVENT_CANCELLED_ENABLED`). Il reste désactivé par défaut : la publication et le traitement collectifs de ce message, notamment le champ `payload.cancellationId`, doivent être validés avec l'équipe Event.

Le traitement est transactionnel : neutralisation des rappels puis enfilement des notices, avec reprises bornées (trois tentatives espacées de trois secondes) et transfert en DLT (`event.cancelled.DLT`) pour les messages invalides ou épuisés. L'offset Kafka n'est confirmé qu'après persistance réussie ou publication confirmée dans le DLT (`AckMode.RECORD`).

Un statut Booking 409 (saga encore en cours) est réessayé ; un 404 ou une indisponibilité temporaire reste une erreur réessayable sans perte silencieuse de notification.

### Destinataires

Les destinataires proviennent exclusivement de la liste persistante construite par Booking avant compensation (`GET /api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients`), jamais de la liste des réservations actuellement confirmées. Une réservation déjà annulée reste éligible à la notification si elle figure dans cette liste.

### Rappels

À la réception d'une annulation définitive, les rappels en attente (`SCHEDULED`, sans tentative ni livraison démarrée) passent à `SKIPPED`. Les rappels déjà envoyés sont conservés à des fins d'historique, et aucun rappel n'est recréé après annulation. Les statuts `CANCELLATION_PENDING` et `CANCELLED` bloquent par ailleurs tout envoi de rappel lors de la revalidation avant livraison.

### Livraison des emails d'annulation

Les notices de type `CANCELLED` sont traitées par le worker commun des changements (`notification.changes.enabled=true`), qui vérifie avant chaque envoi que le statut Event est `CANCELLED`, récupère l'adresse email et la préférence `eventChangesEnabled` auprès de Customer, et respecte cette préférence : si elle est désactivée, aucun email n'est envoyé.

La clé d'idempotence de l'envoi est stable : elle dérive de `(cancellationId, bookingId)` et est transmise au fournisseur dans la fenêtre d'idempotence de 23 heures. Au-delà, la notice passe à `REVIEW_REQUIRED` pour vérification manuelle.

L'email d'annulation informe le client de l'annulation et rappelle la référence de sa réservation. Il ne mentionne aucun remboursement : les remboursements relèvent de Payment Service, dont le contrat reste à finaliser.

## Docker Desktop

Avec Config Server et Eureka démarrés sur l'hôte, lancer le conteneur depuis la racine. Compose passe par `host.docker.internal` pour joindre les deux services.

```powershell
docker compose -f infra/docker-compose.yml up --build notification-service
```

Pour tester la branche de configuration en Docker, définir la même variable `SPRING_CLOUD_CONFIG_LABEL` dans le terminal qui lance Compose.

## Rappels automatiques

La planification automatique des rappels repose sur les événements Kafka `booking.confirmed`.

### Règles métier

- Un seul rappel par réservation confirmée.
- Planification 24 heures avant le début de l'événement, en UTC.
- Une réservation confirmée moins de 24 heures avant l'événement ne génère pas de rappel supplémentaire.
- Les événements annulés, non publiés ou déjà commencés ne sont pas éligibles.
- Le statut CLOSED autorise les rappels avant le début de l'événement, sous réserve des conditions d'éligibilité.
- Les préférences actuelles du client doivent être vérifiées avant l'envoi.

### Fonctionnement

La demande de planification est persistée afin de permettre sa reprise après un redémarrage.

Le worker de planification récupère les informations nécessaires auprès d'Event Service et enregistre le rappel dans la table `event_reminder`.

Avant la livraison, le service vérifie de nouveau :

- L'existence et le statut de la réservation.
- L'identité du client et de l'événement.
- Le statut et la date actuelle de l'événement.
- Les préférences de rappel du client.
- La présence de l'adresse email du destinataire.

Une modification de la date empêche l'envoi de l'ancien rappel. Le consommateur EventUpdated replanifie les rappels existants non envoyés. La réception des changements publiés par Event Service et les notices finales ont été vérifiées en environnement isolé ; le traitement direct d'EventClosed et la validation complète de la livraison des rappels restent distincts.

### Configuration

| Variable | Valeur par défaut |
|---|---|
| NOTIFICATION_REMINDERS_PLANNING_ENABLED | false |
| NOTIFICATION_REMINDERS_PLANNING_POLL_DELAY_MS | 5000 |
| NOTIFICATION_REMINDERS_ENABLED | false |

La planification et la livraison sont indépendantes.

La livraison reste désactivée tant que l'intégration des préférences Customer et la configuration complète de l'adaptateur de contexte ne sont pas validées.

Les erreurs temporaires sont traitées avec trois tentatives au maximum, espacées de 30 secondes. La fenêtre de reprise sécurisée est limitée à 23 heures.

## Vérification

- Config Server fournit `notification-service.yml` sur `http://localhost:8888/notification-service/default` après intégration dans `main`.
- Santé locale sur `http://localhost:8088/actuator/health`.
- Service `NOTIFICATION-SERVICE` au statut `UP` dans Eureka sur `http://localhost:8761/`.

```powershell
.\mvnw.cmd -B -ntp -pl services/notification-service -am verify
```

Le test HTTP embarque son propre serveur et désactive Config Server et Eureka. Ce socle expose la santé technique. Le service métier sera piloté par Kafka, avec une route Gateway et un contrat OpenAPI uniquement si une API HTTP métier est définie. Les tests couvrent notamment la résolution du destinataire Customer (préférence absente = réponse incomplète, 404 = `SKIPPED`, erreurs temporaires bornées), l'intercepteur OAuth2 machine-to-machine, le chargement de contexte avec l'intégration Customer active, et le refus par défaut des chemins HTTP non prévus.

## Vérification Réelle Resend (optionnelle, isolée)

Un test d'intégration optionnel `ResendEmailSenderLiveTest` permet d'envoyer, via le véritable adaptateur `ResendEmailSender`, un seul email de confirmation fictive à une adresse de test que vous contrôlez. Il n'utilise aucun contexte Spring, aucun message Kafka, aucune donnée de base, ni Booking, Customer, Event ou Keycloak ; il émet exactement un appel avec la clé d'idempotence existante `booking-confirmed/{identifiant unique}` et, en cas de résultat incertain, il échoue sans nouvelle tentative aveugle : vérifiez dans la console Resend si la clé d'idempotence apparaît avant de relancer.

Prérequis : un compte Resend avec une clé d'API valide (`NOTIFICATION_RESEND_API_KEY`), un expéditeur `NOTIFICATION_EMAIL_FROM` autorisé (chez Resend, l'adresse ou le domaine d'expédition doit être vérifié ; sans domaine vérifié, l'adresse de test fournie par Resend ne peut envoyer qu'à l'adresse du propriétaire du compte), et un destinataire `NOTIFICATION_TEST_EMAIL_TO` sous votre contrôle. Ne saisissez jamais ces valeurs dans le dépôt ni dans les logs ; fournissez-les uniquement comme variables d'environnement locales.

Commande PowerShell exacte pour lancer uniquement ce test réel :

```powershell
$env:NOTIFICATION_RESEND_LIVE = "true"
$env:NOTIFICATION_RESEND_API_KEY = "<clé API Resend>"
$env:NOTIFICATION_EMAIL_FROM = "TicketFlow <adresse expéditeur vérifiée>"
$env:NOTIFICATION_TEST_EMAIL_TO = "<adresse de test que vous contrôlez>"
mvn -B -ntp -pl services/notification-service test "-Dtest=ResendEmailSenderLiveTest"
Remove-Item Env:NOTIFICATION_RESEND_LIVE, Env:NOTIFICATION_RESEND_API_KEY, Env:NOTIFICATION_EMAIL_FROM, Env:NOTIFICATION_TEST_EMAIL_TO
```

Sans `NOTIFICATION_RESEND_LIVE=true`, le test reste désactivé et aucun email n'est envoyé lors d'un `mvn test` normal.

## Résultats des tests automatisés

Validation historique : 24 décembre 2026.

Commande exécutée depuis la racine du dépôt :

```powershell
mvn -B -ntp -pl services/notification-service clean test
```

| Indicateur | Résultat |
|---|---:|
| Tests recensés | 199 |
| Tests réussis | 194 |
| Échecs | 0 |
| Erreurs | 0 |
| Tests ignorés | 5 |
| Résultat Maven | BUILD SUCCESS |

Les tests couvrent notamment :

- La consommation des événements Kafka.
- L'idempotence et la déduplication.
- La persistance des demandes de notification.
- Les mécanismes de reprise.
- Les communications OpenFeign.
- L'authentification OAuth2 M2M.
- La planification automatique des rappels.
- La vérification du contexte avant livraison.
- La gestion des préférences et des erreurs.

Les tests ignorés ne sont pas comptabilisés comme réussis. Les validations réelles de bout en bout restent distinctes de la suite automatisée standard.

### Tests d'intégration réelle optionnels

Les cinq tests ignorés correspondent à des tests nécessitant un environnement externe explicitement activé :

- 4 tests de BookingNotificationLiveTest :
  variable `NOTIFICATION_BOOKING_LIVE`.
- 1 test de ResendEmailSenderLiveTest :
  variable `NOTIFICATION_RESEND_LIVE`.

Les quatre tests réels Booking ont été validés séparément avec Booking Service et Keycloak.

La suite Maven standard ne déclenche aucun envoi réel d'email.
## Validation technique historique du 25 décembre 2026

Date : 25 decembre 2026.

- 289 tests recenses.
- 279 tests reussis.
- 0 echec.
- 0 erreur.
- 10 tests conditionnels ignores.
- BUILD SUCCESS.
- 8 scenarios SQL PostgreSQL sequentiels valides.
- 1 scenario SQL PostgreSQL concurrent valide.

La progression monotone des versions, le rollback et le rejeu
ont ete verifies.

La validation distribuee complete reste a finaliser avant
l'activation des fonctionnalites desactivees par defaut.

## Respect du canal de notification

Notification Service recupere le champ obligatoire `notificationChannel`
depuis Customer Service, conformement au contrat commun.

Les valeurs reconnues sont `EMAIL` et `TELEGRAM`.

L'envoi d'un email est autorise uniquement lorsque le canal selectionne
est `EMAIL` et que la preference correspondante est activee.

Cette verification concerne :

- Les confirmations de reservation.
- Les rappels d'evenements.
- Les notifications de modification.
- Les notifications d'annulation.

Lorsque le canal est `TELEGRAM`, aucun email de substitution n'est envoye.
L'envoi effectif via Telegram reste une fonctionnalite distincte.

Un canal absent ou non reconnu declenche une erreur explicite.

Sept tests de non-regression couvrent la validation du canal,
sa transmission et le blocage des emails pour Telegram.

## Dernière validation — 29 décembre 2026

Suite standard sur le commit `ed3cab8` : **331 tests recensés, 321 réussis, 10 ignorés, 0 échec, 0 erreur (BUILD SUCCESS)**. Le commit suivant `5f993da` ne corrige que des espaces de fin de ligne. Les migrations Flyway vont jusqu'à V12. Les tests live sont désactivés par défaut.

- Booking–Notification : quatre tests live HTTP/M2M réussis séparément.
- Notification–Customer : cinq tests live HTTP/M2M réussis, mapping du destinataire et des préférences vérifié.
- Resend : acceptation réelle par le fournisseur, statut `SENT`, une seule tentative et absence de doublon après rejeu d'une confirmation Kafka synthétique (preuve du 25 décembre, section 17 d'INTEGRATION_TESTS.md). La réception dans la boîte reste une vérification distincte.
- Event–Notification : appels réels Event via OAuth2, deux parcours HTTP de planning Event (dates puis fermeture ; dates puis lieu), quatre notices UPDATED finales en base, sans tentative de livraison. Les versions finales Event/planning observées sont 3/1 et 3/2.
- La fermeture `CLOSED` est distincte de l'annulation `CANCELLED`. Event publie `EventClosed`, mais Notification n'a pas de listener direct de fermeture dans le périmètre testé. Le contrat doit être confirmé avec Event.
- Le canal TELEGRAM empêche l'email de substitution ; cela ne garantit pas une livraison Telegram.

Voir [INTEGRATION_TESTS.md](INTEGRATION_TESTS.md) pour les validations détaillées. La Saga collective, la livraison complète des rappels et les notifications d'annulation en environnement collectif restent à valider avant activation des traitements concernés.
