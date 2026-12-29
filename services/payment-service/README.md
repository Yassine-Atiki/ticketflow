# Payment Service — TicketFlow

## 1. Présentation

Payment Service est le microservice responsable de la gestion des paiements dans la plateforme TicketFlow.

Il simule les paiements dans l'environnement de démonstration. Aucun prestataire externe (Stripe ou autre) n'est branché.

Il constitue la source d'autorité pour les tentatives de paiement, leurs statuts et les remboursements associés.

Ce module expose uniquement une API JSON. L'interface utilisateur est fournie par le frontend.

## 2. Responsabilités

- Gérer les tentatives de paiement.
- Associer chaque paiement à une réservation.
- Vérifier les informations de réservation auprès de Booking Service.
- Simuler les paiements réussis, échoués et annulés.
- Gérer les statuts des paiements.
- Gérer les remboursements totaux et partiels.
- Garantir l'idempotence des opérations.
- Publier les événements métier sur Kafka.

**Important :** TicketFlow ne stocke ni ne traite directement les numéros de carte bancaire.

Le Payment Service ne confirme pas directement les réservations et ne génère pas les billets. Booking Service reste responsable de la confirmation des réservations.

## 3. Fonctionnalités

| Fonctionnalité | Description |
|---|---|
| Création | Initialiser une tentative de paiement |
| Simulation | Simuler succès ou échec |
| Consultation | Consulter un paiement |
| Statut | Suivre l'état du paiement |
| Idempotence | Éviter les opérations en double |
| Annulation | Annuler un paiement `PENDING` |
| Remboursement | Gérer les remboursements totaux ou partiels |
| Événements | Publier les résultats sur Kafka |

## 4. Technologies

- Java 21
- Spring Boot 4
- Spring Cloud
- Spring Data JPA
- Spring Security / OAuth2 Resource Server
- Spring Cloud Config
- Netflix Eureka
- Spring Cloud Gateway
- Apache Kafka
- OpenFeign
- Resilience4J
- PostgreSQL 17
- Docker / Docker Compose
- OpenAPI / Swagger UI

## 5. Architecture et dépendances

- API Gateway : point d'entrée des requêtes externes.
- Config Server : configuration centralisée.
- Eureka : découverte des microservices.
- Booking Service : vérification des réservations et récupération du montant et de la devise.
- Kafka : communication événementielle.
- PostgreSQL : stockage des paiements et remboursements.

Le Payment Service conserve la propriété exclusive de ses données.

Aucun accès direct à la base de données des autres microservices n'est autorisé.

Les communications interservices se font via API REST/OpenFeign ou événements Kafka.

## 6. Configuration locale

**Port :** `8086`

**API :** `http://localhost:8086/api/payments`

**Base de données :** H2 en mémoire par défaut (`payment`). PostgreSQL `payment_db` si `PAYMENT_DB_URL` est défini.

**URL PostgreSQL :**

`jdbc:postgresql://localhost:5433/payment_db`

**Nom du service Eureka :**

`payment-service`

**Route Gateway :**

`/api/payments/**`

**Base URL via Gateway :**

`http://localhost:8080`

Les mots de passe et autres secrets doivent être fournis par l'environnement d'exécution et ne doivent pas être publiés dans Git.

## 7. Endpoints

| Méthode | Endpoint | Description |
|---|---|---|
| POST | `/api/payments` | Initier un paiement (`Idempotency-Key`) |
| GET | `/api/payments` | Lister les paiements visibles |
| GET | `/api/payments/booking/{bookingId}` | Paiements d'une réservation |
| GET | `/api/payments/{id}` | Consulter un paiement |
| POST | `/api/payments/{id}/simulate` | Simuler `SUCCEEDED` ou `FAILED` |
| POST | `/api/payments/{id}/cancel` | Annuler un paiement `PENDING` |
| POST | `/api/payments/{id}/refund` | Rembourser (`Idempotency-Key`) |

Le corps JSON de création demande `bookingId`. `provider` est facultatif (`SIMULATED` par défaut). Le montant et la devise viennent de Booking Service. Aucun numéro de carte n'est accepté. `SUCCEEDED` signifie que la simulation a été enregistrée, pas qu'un montant a été encaissé.

Les appels API exigent un JWT avec l'audience `payment-service` et le rôle `CUSTOMER` ou `ADMIN`. Payment lit la réservation via `GET /api/v1/internal/bookings/{id}` avec un jeton client-credentials `payment-service-m2m`.

La spécification JSON est dans `src/main/resources/static/openapi.yaml`.

## 8. Lancement

Depuis la racine du dépôt :

```bash
./mvnw -pl services/payment-service spring-boot:run
```

L'API démarre avec le JDK : H2 est embarquée. Config Server et Eureka sont utilisés s'ils répondent, sans bloquer le démarrage. Booking Service doit répondre pour créer un paiement.

Config Server doit servir `payment-service.yml` avec `server.port: 8086`. Tant que le label `main` publie encore `8082`, démarrer avec `SPRING_CLOUD_CONFIG_LABEL=fix/payment-service-port` (Config Server encode `/` en `(_)`). Event Service conserve le port `8082`.

Docker Compose, depuis la racine :

```bash
docker compose -f infra/docker-compose.yml up --build payment-service
```

Le conteneur écoute sur `payment-service:8086` et publie `127.0.0.1:8086`.

```bash
curl -i -X POST http://localhost:8086/api/payments \
  -H 'Authorization: Bearer <token>' \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-1' \
  -d '{"bookingId":"3fa85f64-5717-4562-b3fc-2c963f66afa6"}'
```

Puis simuler le résultat :

```bash
curl -i -X POST http://localhost:8086/api/payments/<paymentId>/simulate \
  -H 'Authorization: Bearer <token>' \
  -H 'Content-Type: application/json' \
  -d '{"outcome":"SUCCEEDED"}'
```

Pour PostgreSQL, exporter `PAYMENT_DB_URL`, `PAYMENT_DB_USERNAME` et `PAYMENT_DB_PASSWORD` (voir `infra/postgres/init`). Ne pas committer ces valeurs.

## 9. Vérification

### Health check

```http
GET http://localhost:8086/actuator/health
```

### Eureka

`http://localhost:8761`

### API Gateway

`http://localhost:8080`

### Swagger UI

`http://localhost:8086/swagger-ui/index.html`

### Tests

```bash
./mvnw -B -ntp -pl services/payment-service -am verify
```

## 10. État d'avancement

### Déjà réalisé

- API JSON backend : création, lecture, liste, simulation, annulation, remboursement.
- Montant et devise lus depuis Booking Service.
- Idempotence de la création et du remboursement.
- Un seul paiement ouvert ou encaissé par réservation.
- JWT Keycloak, contrôle du propriétaire, erreurs ProblemDetail.
- Outbox Kafka : `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded`.
- Consommation de `PaymentRefundRequested` pour la compensation.
- H2 par défaut, PostgreSQL si l'URL est fournie.
- Tests du service, des endpoints HTTP et de la compensation.

### Hors périmètre actuel

- Interface HTML : le frontend est réalisé séparément.
- Webhooks et adaptateur vers un prestataire réel (Stripe ou autre).

## 11. Évolution future

L'architecture doit permettre de remplacer le paiement simulé par un adaptateur vers un fournisseur externe sans modifier les règles métier centrales.

L'intégration future devra respecter les exigences de sécurité, d'idempotence et de traçabilité des transactions.
