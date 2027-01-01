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
- Exécuter les remboursements de compensation demandés par Booking via Kafka. Le remboursement manuel HTTP est désactivé.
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
| Remboursement | Compensation Kafka (`PaymentRefundRequested`). `POST /api/payments/{id}/refund` répond 403 tant que le remboursement manuel est désactivé |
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

**Base de données :** PostgreSQL `payment_db`. Flyway applique `classpath:db/migration` et Hibernate valide le schéma. Les tests Maven utilisent H2, sauf le test Flyway qui démarre PostgreSQL 17.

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
| POST | `/api/payments/{id}/refund` | Désactivé : répond 403. Les compensations passent par Kafka |

Le corps JSON de création demande `bookingId`. `provider` est facultatif (`SIMULATED` par défaut). Le montant et la devise viennent de Booking Service. Aucun numéro de carte n'est accepté. `SUCCEEDED` signifie que la simulation a été enregistrée, pas qu'un montant a été encaissé.

Les appels API exigent un JWT avec l'audience `payment-service` et le rôle `CUSTOMER` ou `ADMIN`. Un `CUSTOMER` ne voit que ses paiements. Un jeton `ADMIN` peut lister, consulter, simuler et annuler les paiements de tous les clients sur cette API. La création reste liée au sujet du jeton et à la réservation correspondante. Payment lit la réservation via `GET /api/v1/internal/bookings/{id}` avec un jeton client-credentials `payment-service-m2m`. Booking PR `#23` contient ce contrôleur ; tant qu'elle n'est pas fusionnée dans `develop`, l'intégration partagée n'est pas disponible.

La spécification JSON est dans `src/main/resources/static/openapi.yaml`.

## 8. Lancement

Depuis la racine du dépôt :

```bash
./mvnw -pl services/payment-service spring-boot:run
```

Le démarrage exige Config Server, PostgreSQL, Kafka, Keycloak et les variables `PAYMENT_DB_PASSWORD` et `PAYMENT_M2M_CLIENT_SECRET`. Booking Service doit répondre pour créer un paiement. Eureka est utilisé s'il répond.

`application.properties` fournit les valeurs runtime par défaut : port `8086`, Flyway, Kafka, JWT et client M2M. Config Server `main` publie encore `ddl-auto: update`. Lorsque Flyway est actif, Payment force Hibernate `validate` pour que le schéma reste celui des migrations. La PR de config `fix/payment-runtime-config` aligne le fichier distant. Event Service conserve le port `8082`.

Docker Compose, depuis la racine :

```bash
docker compose -f infra/docker-compose.yml up --build payment-service
```

Le conteneur écoute sur `payment-service:8086` et publie `127.0.0.1:8086`. Sous Docker, `PAYMENT_JWT_ISSUER_URI` reste `http://localhost:8180/realms/ticketflow` pour correspondre à l'issuer des jetons locaux. JWKS et l'endpoint de jetons utilisent `host.docker.internal`.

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

- API JSON backend : création, lecture, liste, simulation, annulation. Le remboursement manuel HTTP est désactivé.
- Montant et devise lus depuis Booking Service.
- Idempotence de la création. Les compensations Kafka sont idempotentes.
- Un seul paiement ouvert ou encaissé par réservation.
- JWT Keycloak, contrôle du propriétaire, erreurs ProblemDetail.
- Outbox Kafka : `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded`.
- Consommation de `PaymentRefundRequested` pour la compensation.
- PostgreSQL et Flyway. H2 reste réservé aux tests Maven hors migration.
- Tests du service, des endpoints HTTP, de la compensation, des migrations Flyway et de la publication Kafka.

### Hors périmètre actuel

- Interface HTML : le frontend est réalisé séparément.
- Webhooks et adaptateur vers un prestataire réel (Stripe ou autre).

## 11. Évolution future

L'architecture doit permettre de remplacer le paiement simulé par un adaptateur vers un fournisseur externe sans modifier les règles métier centrales.

L'intégration future devra respecter les exigences de sécurité, d'idempotence et de traçabilité des transactions.

## 12. Contrat Booking requis par Payment

Payment lit une réservation avec :

| Élément | Valeur |
|---|---|
| Méthode | `GET` |
| Endpoint | `/api/v1/internal/bookings/{id}` |
| Paramètre | `id` : UUID de la réservation |
| Authentification | JWT client-credentials du client `payment-service-m2m`, audience `booking-service`, scope `booking-api` |
| Réponse 200 | `id`, `customerId`, `status`, `totalAmount`, `currency`, `expiresAt` |
| 401 | Jeton absent ou invalide |
| 403 | Client, audience ou scope incorrect |
| 404 | Réservation introuvable |

Cet endpoint n'est pas routé par la Gateway. Payment vérifie ensuite que `customerId` correspond au sujet du JWT client, sauf pour un `ADMIN` sur les lectures Payment. La création reste liée au sujet du jeton.

Booking PR `#23` contient maintenant ce contrôleur. Tant que cette PR n'est pas fusionnée dans `develop`, l'intégration partagée n'est pas disponible. La copie Booking de `feature/payment-workflow` n'appartient pas à la branche Payment isolée.

## 13. Contrat Config requis par Payment

Le propriétaire de `ticketflow-config` doit publier sur `main` un `payment-service.yml` avec Flyway, `ddl-auto: validate`, Kafka, JWT et le client `payment-m2m`. Les secrets restent des variables d'environnement. La PR config `#22` porte ce fichier. Cette PR désactive la simulation par défaut (`PAYMENT_SIMULATION_ENABLED:false`) ; la démonstration locale doit alors exporter `PAYMENT_SIMULATION_ENABLED=true`. Payment ne modifie pas ce dépôt.
