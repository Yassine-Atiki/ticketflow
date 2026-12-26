# Event Service

## Rôle
Gérer les événements : catégories, lieux, dates, tarifs et capacités.
Permettre la création, la modification, la publication, la fermeture et la recherche d'événements.


## Routes utilisables

- Public : `GET /api/v1/events` et `GET /api/v1/events/{id}`. Le catalogue accepte
  `minPrice` et `maxPrice`, appliqués au tarif le moins cher avant pagination.
- Organisateurs et administrateurs : `POST /api/v1/events` et les transitions
  `PATCH /api/v1/events/{id}/publish`, `/close` et `/cancel`. Un brouillon
  doit avoir au moins un tarif pour être publié. Le propriétaire est le `sub` du JWT.
- Configurer `EVENT_JWT_ISSUER_URI` et `EVENT_JWT_AUDIENCE` sur le Config Server.
  Les rôles du realm peuvent être configurés via `EVENT_JWT_ORGANIZER_ROLE`
  et `EVENT_JWT_ADMIN_ROLE`.

## PostgreSQL de test

Config Server fournit `spring.flyway.enabled=true` et `ddl-auto: validate`.
Utiliser une base de test vide dédiée, sur laquelle Flyway crée le schéma au démarrage.
Pour préparer une création de brouillon, exécuter dans cette base de test :

```sql
INSERT INTO category(name) VALUES ('Musique de test') RETURNING id;
INSERT INTO venue(name, address, city, capacity)
VALUES ('Salle de test', 'Avenue de test', 'Casablanca', 100)
RETURNING id;
```

Réutiliser ces deux identifiants dans `categoryId` et `venueId`.

Les routes internes de réservation et de libération de capacité sont implémentées
et documentées dans OpenAPI. Leur accès exige un JWT destiné à Event Service,
dont le client autorisé (claim `azp`) et l'identifiant du compte de service
(`sub`) correspondent à `EVENT_BOOKING_CLIENT_ID` et `EVENT_BOOKING_SUBJECT`.
Ces deux valeurs restent vides tant que la configuration du compte de service
Booking n'est pas confirmée par l'équipe. Les routes internes sont alors refusées.
Les appels Booking passent directement par Event Service, via Eureka.

## Technologies
Java 21, Spring Boot, Spring Data JPA, PostgreSQL 17, Flyway, Kafka,
Eureka Client, Spring Cloud Config, springdoc-openapi (Swagger UI).

## Dépendances avec les autres services
| Service | Interaction |
|---|---|
| Booking Service | Appelle l'Event Service (OpenFeign) pour lire l'événement, le prix et réserver/libérer la capacité |
| Keycloak | Émet les JWT utilisés pour identifier les organisateurs et administrateurs |
| Notification Service | Peut consommer les événements Kafka (annulation, modification) |
| AI Assistant / MCP Tool Server | Consultent les événements via l'API de recherche |

## Configuration et lancement
- Port : 8082
- Base de données : `event_db` (PostgreSQL, 127.0.0.1:5433)
- Configuration : `ticketflow-config/event-service.yml`
- Identifiants DB : `event_user` / `event_dev` (créés par `infra/postgres/init/01-init-databases.sql`)

Prérequis : PostgreSQL, Config Server et Eureka démarrés.

```bash
docker compose -f infra/docker-compose.yml up -d postgres
cd services/event-service
mvn spring-boot:run
```

Swagger UI : http://localhost:8082/swagger-ui.html
