# Notification Service

Socle Java 21 / Spring Boot du service de notifications TicketFlow. Le document [DESIGN.md](DESIGN.md) décrit le flux métier prévu par FR-014 et les contrats à valider.

## Lancement local

Démarrer Eureka sur le port 8761 et Config Server sur le port 8888. La configuration centrale doit contenir `notification-service.yml`. Depuis IntelliJ, lancer `NotificationServiceApplication` avec le JDK 21. Depuis la racine du dépôt, l'équivalent sous PowerShell est le suivant.

```powershell
.\mvnw.cmd -pl services/notification-service spring-boot:run
```

`CONFIG_SERVER_URL` permet de changer l'adresse de Config Server. L'import est obligatoire et utilise `http://localhost:8888` par défaut. Avant intégration de la configuration dans `main` de `ticketflow-config`, définir `SPRING_CLOUD_CONFIG_LABEL=feature(_)notification-service` dans l'environnement du service pour charger la branche de configuration. Vérifier au préalable que Config Server peut lire ce label.

Pour la persistance, configurer `spring.datasource.url`, `spring.datasource.username` et le mot de passe de la base `notification_db` dans l'environnement. Flyway initialise la table des demandes au démarrage.

Le consommateur `booking.confirmed` reste désactivé par défaut. Pour l'activer, définir `notification.booking-listener.enabled=true` et renseigner `spring.kafka.bootstrap-servers`. Il enregistre une demande d'e-mail distincte par événement. En cas d'échec de persistance, le consommateur s'arrête afin que le message puisse être repris au redémarrage.

Le traitement planifié des demandes est désactivé par défaut. `notification.delivery.enabled=true` requiert les adaptateurs `RecipientLookup` et `EmailSender` (ce dernier doit dédupliquer les envois par `eventId`). Le traitement interroge les demandes `PENDING` toutes les 5 secondes par défaut (`notification.delivery.poll-delay-ms`), limite les reprises à trois tentatives au total et attend 30 secondes après un échec. Une demande épuisée passe à `FAILED`. Les adaptateurs simulés sont réservés aux tests ; ne pas activer le traitement avant leur intégration réelle.

L'intégration Customer est pilotée par `notification.customer.enabled` (variable `NOTIFICATION_CUSTOMER_ENABLED`). Elle active le client OpenFeign vers `GET /api/v1/internal/customers/{customerId}/notification-recipient` et l'authentification client credentials `notification-service-m2m` (secret `NOTIFICATION_M2M_CLIENT_SECRET`, token endpoint `NOTIFICATION_M2M_TOKEN_URI`). `notification.delivery.enabled=true` exige simultanément `notification.customer.enabled=true` et un adaptateur d'envoi ; sinon le démarrage échoue au lieu d'ignorer silencieusement des confirmations. Un 404 Customer marque la demande `SKIPPED` sans envoi ; toute autre erreur HTTP ou réponse incomplète (préférence absente, adresse manquante) reste `PENDING` puis `FAILED` après trois tentatives. Les chemins HTTP techniques (actuator, OpenAPI, Swagger UI) restent ouverts ; tout autre chemin HTTP est refusé tant qu'aucune API métier n'est définie.

L'intégration Booking est pilotée par `notification.booking.enabled` (variable `NOTIFICATION_BOOKING_ENABLED`) et l'intégration Event par `notification.event.enabled` (variable `NOTIFICATION_EVENT_ENABLED`), toutes deux désactivées par défaut et indépendantes de l'intégration Customer. L'intégration Event consomme `GET /api/v1/internal/events/{eventId}/notification-snapshot` (statuts `DRAFT`, `PUBLISHED`, `CLOSED`, `CANCELLED`, dates UTC, lieu) avec la registration `notification-event-m2m` (client `notification-service-m2m`, audience JWT `event-service`, rôle realm proposé `event:notification:read`, URL `NOTIFICATION_EVENT_BASE_URL`). Un 404 contractuel signifie événement inconnu ; toute autre erreur HTTP, timeout ou réponse incomplète reste réessayable sans supposer l'événement absent. Le scope OAuth2 `event-api` reste à valider avec Yassine et ne doit pas être confondu avec l'audience JWT ; les rappels et notifications de changement demeurent désactivés en attendant la validation métier des statuts avec Oumaima.

L'adaptateur Resend peut être sélectionné explicitement avec `NOTIFICATION_EMAIL_PROVIDER=resend`. Fournir `NOTIFICATION_RESEND_API_KEY` et `NOTIFICATION_EMAIL_FROM` uniquement dans l'environnement d'exécution, jamais dans Git. Sans sélection, aucun adaptateur réel n'est créé. Conserver `NOTIFICATION_DELIVERY_ENABLED=false` jusqu'à validation du contrat Customer et du fournisseur. La date du premier traitement est persistée avant tout envoi. Une demande encore en attente après 23 heures passe à `REVIEW_REQUIRED` sans renvoi automatique, par prudence, vis-à-vis de la fenêtre d'idempotence de 24 heures du fournisseur ; vérifier son résultat auprès du fournisseur avant toute intervention manuelle. Le statut `SENT` représente une acceptation par le fournisseur, pas une confirmation de réception dans la boîte du client.

## Docker Desktop

Le traitement des rappels (`notification.reminders.enabled=true`) nécessite un adaptateur `ContextLookup` autorisé qui relit la réservation, l'événement et les préférences actuelles, ainsi qu'un `EmailSender`. Il reste désactivé par défaut. Les rappels sont stockés dans `event_reminder`, revalidés avant envoi et limités à trois tentatives avec un délai de 30 secondes. Une modification de date invalide le rappel ancien lors de la revalidation. La création des rappels depuis les événements métier reste à raccorder après validation des contrats interservices ; les tests emploient des données simulées.

Avec Config Server et Eureka démarrés sur l'hôte, lancer le conteneur depuis la racine. Compose passe par `host.docker.internal` pour joindre les deux services.

```powershell
docker compose -f infra/docker-compose.yml up --build notification-service
```

Pour tester la branche de configuration en Docker, définir la même variable `SPRING_CLOUD_CONFIG_LABEL` dans le terminal qui lance Compose.

## Vérification

- Config Server fournit `notification-service.yml` sur `http://localhost:8888/notification-service/default` après intégration dans `main`.
- Santé locale sur `http://localhost:8088/actuator/health`.
- Service `NOTIFICATION-SERVICE` au statut `UP` dans Eureka sur `http://localhost:8761/`.

```powershell
.\mvnw.cmd -B -ntp -pl services/notification-service -am verify
```

Le test HTTP embarque son propre serveur et désactive Config Server et Eureka. Ce socle expose la santé technique. Le service métier sera piloté par Kafka, avec une route Gateway et un contrat OpenAPI uniquement si une API HTTP métier est définie. Les tests couvrent notamment la résolution du destinataire Customer (préférence absente = réponse incomplète, 404 = `SKIPPED`, erreurs temporaires bornées), l'intercepteur OAuth2 machine-to-machine, le chargement de contexte avec l'intégration Customer active, et le refus par défaut des chemins HTTP non prévus.

## Vérification Réelle Resend (optionnelle, isolée)

Un test d'intégration optionnel `ResendEmailSenderLiveTest` permet d'envoyer, via le véritable
adaptateur `ResendEmailSender`, un seul email de confirmation fictive à une adresse de test
que vous contrôlez. Il n'utilise aucun contexte Spring, aucun message Kafka, aucune donnée de
base, ni Booking, Customer, Event ou Keycloak ; il émet exactement un appel avec la clé
d'idempotence existante `booking-confirmed/{identifiant unique}` et, en cas de résultat
incertain, il échoue sans nouvelle tentative aveugle : vérifiez dans la console Resend si la
clé d'idempotence apparaît avant de relancer.

Prérequis : un compte Resend avec une clé d'API valide (`NOTIFICATION_RESEND_API_KEY`), un
expéditeur `NOTIFICATION_EMAIL_FROM` autorisé (chez Resend, l'adresse ou le domaine
d'expédition doit être vérifié ; sans domaine vérifié, l'adresse de test fournie par Resend
ne peut envoyer qu'à l'adresse du propriétaire du compte), et un destinataire
`NOTIFICATION_TEST_EMAIL_TO` sous votre contrôle. Ne saisissez jamais ces valeurs dans le
dépôt ni dans les logs ; fournissez-les uniquement comme variables d'environnement locales.

Commande PowerShell exacte pour lancer uniquement ce test réel :

```powershell
$env:NOTIFICATION_RESEND_LIVE = "true"
$env:NOTIFICATION_RESEND_API_KEY = "<clé API Resend>"
$env:NOTIFICATION_EMAIL_FROM = "TicketFlow <adresse expéditeur vérifiée>"
$env:NOTIFICATION_TEST_EMAIL_TO = "<adresse de test que vous contrôlez>"
mvn -B -ntp -pl services/notification-service test "-Dtest=ResendEmailSenderLiveTest"
Remove-Item Env:NOTIFICATION_RESEND_LIVE, Env:NOTIFICATION_RESEND_API_KEY, Env:NOTIFICATION_EMAIL_FROM, Env:NOTIFICATION_TEST_EMAIL_TO
```

Sans `NOTIFICATION_RESEND_LIVE=true`, le test reste désactivé et aucun email n'est envoyé lors
d'un `mvn test` normal.
