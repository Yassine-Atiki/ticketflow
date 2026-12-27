# Ticket Service

## Présentation

Le Ticket Service est le service propriétaire du domaine de billetterie de TicketFlow. Sa cible est d’émettre les billets après confirmation d’une réservation, de permettre au client authentifié de retrouver ses billets et de fournir une vérification de leur code et de leur statut. Il ne traite pas les paiements et ne réserve pas de capacité.

> **État du dépôt :** le service consomme `BookingConfirmed`, expose les billets du client et permet à un administrateur de vérifier un code. Le relais `TicketIssued` a été testé sur un topic local et le contrat partagé reste à confirmer.

## Responsabilités et frontières

- Posséder les données et règles de cycle de vie des billets.
- Émettre un billet ou plusieurs billets uniques à partir d’une réservation confirmée.
- Permettre au client de consulter ses billets; proposer aux appelants autorisés une vérification en lecture seule du code et du statut.
- Enregistrer le check-in par `POST /api/v1/tickets/check-in` pour passer de `ISSUED` à `USED`; `verify` ne modifie jamais le billet.
- Publier `TicketIssued` après émission, selon le contrat d’événement à convenir.
- Ne pas accéder aux bases de Customer, Booking, Payment ou Event. Les identifiants et informations utiles sont reçus par événements ou contrats API.
- Ne stocker aucune donnée bancaire. Le client propriétaire est déterminé par le contexte JWT validé et/ou par la donnée de réservation fiable; il n’est pas choisi par un paramètre fourni par le client.

## Technologies

Le POM du module déclare Java 21, Spring Boot hérité du parent (4.0.8 dans le POM racine examiné), Spring Cloud 2025.1.2, Spring MVC, validation, Spring Data JPA, Kafka, OpenFeign, Eureka, Config Client, PostgreSQL au runtime et les starters de test Spring Boot. La présence d’une dépendance ne signifie pas que la fonctionnalité correspondante est configurée ou utilisée. Les versions restent pilotées par les POM du projet.

## Architecture et dépendances

Flux cible principal :

1. Booking Service confirme une réservation après validation du paiement.
2. Il publie `BookingConfirmed` sur Kafka.
3. Ticket Service consomme l’événement de manière idempotente et crée les billets concernés dans sa propre base.
4. Ticket Service publie `TicketIssued` et le client retrouve les billets via l’API.

Le consommateur lit `booking.confirmed` et exige un `bookingLineId` stable pour chaque ligne, en plus de `ticketTierId` et `quantity`. Le format de cet événement est documenté dans [`Booking DESIGN.md`](../booking-service/DESIGN.md#54-format-commun-des-événements-proposition). L’émission ne dépend pas d’un accès direct à la base d'un autre service. Chaque nouveau billet enregistre un `TicketIssued` dans l'outbox. Le relais est désactivé par défaut et son topic se configure au démarrage.

## Configuration et ports

La configuration locale importe Config Server (`http://localhost:8888`, label `main`). Le dépôt séparé [`ticketflow-config`](https://github.com/Yassine-Atiki/ticketflow-config) contient `ticket-service.yml` : port `8084`, datasource `jdbc:postgresql://localhost:5433/ticket_db`, broker `spring.kafka.bootstrap-servers` (variable `KAFKA_BOOTSTRAP_SERVERS`, défaut `localhost:9092`), topic `ticket.kafka.booking-confirmed-topic=booking.confirmed` et groupe `spring.kafka.consumer.group-id=ticket-service`. Dans Compose, utiliser `KAFKA_BOOTSTRAP_SERVERS=kafka:29092`. Vérifier que la mise à jour du dépôt de configuration est disponible sur `main` avant de lancer Ticket.

Fournissez `TICKET_DB_PASSWORD` dans l'environnement de Ticket Service. La valeur vient du gestionnaire de secrets ou de votre configuration de lancement locale.

## Installation et lancement

Depuis la racine, avec un JDK 21 :

```powershell
.\mvnw.cmd -B -ntp -pl services/ticket-service -am verify
```

Avant le premier lancement ou une mise à niveau, suivez la [procédure PostgreSQL](db/manual/README.md#prepare-postgresql-before-starting-ticket-service). Flyway applique les migrations avant le démarrage des consommateurs Kafka et des API. Fournissez `TICKET_DB_PASSWORD` et `TICKET_CONTROL_CODE_KEY` dans l'environnement, puis démarrez le service :

```powershell
.\mvnw.cmd -pl services/ticket-service spring-boot:run
```

Le démarrage importe Config Server et nécessite PostgreSQL et Kafka selon la configuration chargée. Le test `contextLoads` utilise le profil `test`, sans Config Server, Eureka ni base de données.

## Consommation et messages rejetés

`BookingConfirmedConsumer` lit le JSON de `booking.confirmed`, le convertit en `BookingConfirmedEvent`, puis valide l'enveloppe et les lignes. Une ligne doit avoir `bookingLineId`, `ticketTierId` et `quantity > 0`. Le service insère un billet par unité, avec un `unit_index` de 1 à `quantity`. La clé unique `(booking_id, booking_line_id, unit_index)` et `ON CONFLICT DO NOTHING` empêchent les doublons lors d'une redélivrance.

Après deux nouvelles tentatives espacées d'une seconde en cas d'échec, `KafkaErrorConfiguration` publie le message rejeté sur le topic d'échec **`booking.confirmed-dlt`**, dans la **même partition** que le message initial (comportement du recoverer par défaut). L'erreur est aussi visible dans les logs du service. Le topic DLT doit exister avec suffisamment de partitions et le service doit pouvoir y publier; surveiller ce topic avant de réinjecter un message corrigé. Un message invalide ne produit pas de billet.

Sur une base existante, vérifiez les données historiques avant la première migration Flyway comme indiqué dans [le guide PostgreSQL](db/manual/README.md#existing-tickets).

## Communication avec les autres services

Ticket consomme `BookingCancelled` v1 sur `booking.cancelled` (propriété
`ticket.kafka.booking-cancelled-topic`). Flyway applique la migration 009 au
démarrage. L'annulation est enregistrée par `bookingId` avec l'identifiant
du message et sa date. Ticket bloque toute confirmation tardive et passe les
billets `ISSUED` à `CANCELLED`. Les billets `USED` et leur audit sont conservés.
Les deux traitements verrouillent la même ligne PostgreSQL et supportent le rejeu.
Le topic d'échec `booking.cancelled-dlt` suit la même règle de partitionnement
que celui des confirmations.

| Service | Interaction cible | Frontière |
|---|---|---|
| Booking Service | `BookingConfirmed` et `BookingCancelled` vers Ticket Service | Événements Kafka versionnés, traitements idempotents par réservation |
| Client / Gateway | Consultation des propres billets via REST | JWT OIDC validé côté API; propriétaire tiré du sujet/claims convenus |
| Contrôle d’accès | Vérification en lecture seule et check-in | Rôle `ADMIN` dans la première version locale |
| Notification Service | `TicketIssued` peut alimenter une notification | Kafka; échec de notification sans annuler le billet |

## Documentation API

Le contrat OpenAPI 3.1 se trouve dans [`src/main/resources/static/openapi.yaml`](src/main/resources/static/openapi.yaml). `GET /api/v1/me/tickets` propose la pagination et un filtre de statut. Les deux routes de consultation filtrent par le `sub` du JWT et exigent l'audience `ticket-service` et le rôle de realm `CUSTOMER`. L'issuer local par défaut est `http://localhost:8180/realms/ticketflow`. Les paramètres `spring.security.oauth2.resourceserver.jwt.issuer-uri` et `ticket.security.audience` peuvent être fournis par Config Server.

`GET /api/v1/me/tickets/{ticketId}` renvoie le code de contrôle au propriétaire. Voir les [migrations et la configuration de la clé](db/manual/README.md#ticket-control-codes). `POST /api/v1/tickets/verify` exige le rôle de realm `ADMIN` et renvoie `ISSUED`, `CANCELLED`, `USED` ou `UNKNOWN` sans modifier le billet. L'émission des billets est déclenchée par Kafka.

Le check-in exige aussi `ADMIN` et reçoit `{"controlCode": "..."}` sur `POST /api/v1/tickets/check-in`. Il retourne 200 avec `ticketId`, `status` et `usedAt` au premier passage, 404 si le code est inconnu et 409 si le billet est déjà utilisé ou annulé. Les deux opérations partagent la limite de tentatives par administrateur. La trace de chaque check-in réussi contient le sujet JWT administrateur, le billet, l'action `CHECK_IN` et son horodatage. Elle est écrite dans la même transaction. Le service renvoie la corrélation générée dans `X-Correlation-Id`.

Le check-in répond 503 par défaut. N'activez `TICKET_CHECK_IN_ENABLED=true` qu'après le déploiement du producteur Booking et du consommateur Ticket de `BookingCancelled`, et le traitement des annulations en attente. Le service retourne 503 si le consommateur des annulations est absent ou arrêté, même avec l'option activée.

La vérification applique une limite configurable de 60 demandes valides par minute
et par sujet ADMIN (`ticket.verification.max-attempts-per-minute`, variable
`TICKET_VERIFICATION_MAX_ATTEMPTS_PER_MINUTE`). Le compteur
PostgreSQL est partagé entre les instances du service. Une fois la limite atteinte,
l'API répond 429 avec `Retry-After` jusqu'à la prochaine minute.

Swagger UI est fourni par `springdoc-openapi-starter-webmvc-ui` en version `3.0.3`, compatible avec la ligne Spring Boot 4.0.x. La configuration dans `application.properties` lui fait charger le contrat statique `/openapi.yaml` et désactive l’URL de démonstration par défaut. L’interface est servie sur `/swagger-ui/index.html`; sa disponibilité dépend du démarrage du service et du port configuré.

## Tests

Le dépôt contient un test de démarrage et un test du JSON contractuel proposé. Les vérifications métier et d'intégration à ajouter devraient couvrir au minimum :

- l’idempotence de `BookingConfirmed` et l’absence de billets en double après redélivrance;
- la création attendue de billets et la publication fiable de `TicketIssued` (outbox ou garantie équivalente);
- l’accès d’un client à ses seuls billets, ainsi que les refus sans jeton, avec jeton invalide et pour un autre propriétaire;
- code invalide, billet déjà utilisé et consommation concurrente du check-in;
- compatibilité du schéma d’événement et comportement sur message invalide/épuisé.

Pour tester les deux ordres de concurrence entre annulation et check-in avec
PostgreSQL 17 dans Docker, lancez depuis la racine :

```powershell
$env:TICKET_POSTGRES_IT = "true"
.\mvnw.cmd -B -ntp -pl services/ticket-service -am "-Dtest=TicketCancellationPostgresTests" test
```

Ces cas ne sont pas tous couverts par le code présent. La commande Maven ci-dessus valide le réacteur jusqu’au module; elle ne remplace pas un test d'intégration Kafka/PostgreSQL avec un vrai producteur Booking.
