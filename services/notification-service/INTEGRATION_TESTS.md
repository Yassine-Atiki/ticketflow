

\# Plan de tests d'intégration — Notification Service



\## 1. Objectif



Valider le fonctionnement de Notification Service dans

l'architecture distribuée TicketFlow, notamment la communication

avec Booking, Customer, Event, Kafka, Keycloak et Resend.



\## 2. Prérequis



\- Java 21 et Maven.

\- PostgreSQL.

\- Kafka.

\- Keycloak.

\- Config Server.

\- Eureka.

\- Booking Service.

\- Customer Service.

\- Event Service.

\- Notification Service.

\- Compte Resend de test.



Les tests d'envoi doivent utiliser uniquement des adresses

email contrôlées par l'équipe.



\## 3. Confirmation de réservation



| ID | Scénario | Résultat attendu |

|---|---|---|

| CONF-01 | Réception de BookingConfirmed valide | Demande persistée |

| CONF-02 | Rejeu du même événement Kafka | Aucun doublon |

| CONF-03 | Message Kafka invalide | Rejet sans envoi |

| CONF-04 | Préférence de confirmation activée | Email envoyé |

| CONF-05 | Préférence désactivée | SKIPPED |

| CONF-06 | Client inexistant | SKIPPED |

| CONF-07 | Customer temporairement indisponible | Reprise contrôlée |

| CONF-08 | Trois tentatives échouées | FAILED |

| CONF-09 | Dépassement de la fenêtre sûre de reprise | REVIEW\_REQUIRED |



\## 4. Rappels automatiques



| ID | Scénario | Résultat attendu |

|---|---|---|

| REM-01 | Réservation confirmée plus de 24 h avant l'événement | Rappel programmé |

| REM-02 | Réservation confirmée moins de 24 h avant | Aucun rappel |

| REM-03 | Rejeu de BookingConfirmed | Aucun rappel supplémentaire |

| REM-04 | Redémarrage du service | Planification persistante conservée |

| REM-05 | Réservation annulée avant envoi | SKIPPED |

| REM-06 | Événement annulé | Aucun envoi |

| REM-07 | Événement déjà commencé | Aucun envoi |

| REM-08 | Préférence de rappel désactivée | SKIPPED |

| REM-09 | Date de l'événement modifiée | Aucun envoi à l'ancienne date |

| REM-10 | Replanification après changement de date | Nouvelle échéance correcte |

| REM-11 | Préférence absente de la réponse Customer | Aucun envoi, erreur contrôlée |

| REM-12 | Rappel éligible arrivé à échéance | Email accepté par le fournisseur |



Le statut CLOSED autorise les rappels avant le début de l'événement, sous réserve des conditions d'éligibilité. Cette règle a été validée par l'équipe.



\## 5. Changements et annulations d'événements



| ID | Scénario | Résultat attendu |

|---|---|---|

| CHG-01 | Modification de la date | Notification aux clients concernés |

| CHG-02 | Modification de l'heure | Notification aux clients concernés |

| CHG-03 | Modification du lieu | Notification aux clients concernés |

| CHG-04 | Annulation de l'événement | Notification aux réservations affectées |

| CHG-05 | Rejeu du même changement | Aucun doublon |

| CHG-06 | Préférence de changement désactivée | Aucun envoi |

| CHG-07 | Erreur temporaire du fournisseur | Reprise contrôlée |

| CHG-08 | Compensation des réservations | Aucun destinataire affecté perdu |



Ces scénarios nécessitent la validation des contrats Kafka

et du mécanisme de conservation des destinataires avant compensation.



\## 6. Sécurité OAuth2 M2M



| ID | Scénario | Résultat attendu |

|---|---|---|

| SEC-01 | Jeton M2M autorisé | Accès accepté |

| SEC-02 | Absence de jeton | HTTP 401 |

| SEC-03 | Rôle requis absent | HTTP 403 |

| SEC-04 | Audience JWT incorrecte | Accès refusé |

| SEC-05 | Client M2M non autorisé | Accès refusé |

| SEC-06 | Appel Booking avec le jeton dédié | Accès accepté |

| SEC-07 | Appel Event avec le jeton dédié | Accès accepté |

| SEC-08 | Appel Customer avec le jeton dédié | Accès accepté après intégration |



\## 7. Fiabilité et persistance



| ID | Scénario | Résultat attendu |

|---|---|---|

| REL-01 | Redélivrance Kafka | Déduplication |

| REL-02 | Redémarrage de Notification | Demandes persistées conservées |

| REL-03 | Indisponibilité temporaire de Booking | Aucun envoi non vérifié |

| REL-04 | Indisponibilité temporaire d'Event | Aucun envoi non vérifié |

| REL-05 | Timeout du fournisseur | Reprise avec la même clé d'idempotence |

| REL-06 | Échec de persistance du message Kafka | Message récupérable après redémarrage |



\## 8. Résultats des tests automatisés



Date : 25 décembre 2026.



| Indicateur | Résultat |

|---|---:|

| Tests recensés | 204 |

| Tests réussis | 194 |

| Échecs | 0 |

| Erreurs | 0 |

| Tests ignorés | 10 |

| Résultat Maven | BUILD SUCCESS |



Les 5 nouveaux tests ignorés correspondent au test live `CustomerRecipientLiveTest`,

désactivé par défaut (nécessite `NOTIFICATION_CUSTOMER_LIVE=true` et les services actifs).



\## 9. État de validation



\- Suite Maven complète : validée.

\- Adaptateur de contexte des rappels : 10 tests réussis.

\- Intégration réelle Booking avec OAuth2 M2M : validée.

\- Adaptateur Event : implémenté et testé.

\- Planification automatique des rappels : implémentée et testée.

\- Intégration Customer complète : validée (commit da80b46, branche feature/customer-notification-recipient).

\- Contrat Kafka EventUpdated : validé. Contrats d'annulation : en attente.

\- Replanification des rappels existants après changement : implémentée et testée.

\- Validation complète de bout en bout : à réaliser.



Les scénarios de ce document décrivent les résultats attendus.

Ils ne constituent pas une preuve de leur exécution réelle.


## 10. Validation du consommateur EventUpdated

Date : 24 décembre 2026.

### 10.1. Fonctionnalités implémentées

- Consommation du topic event.updated.
- Validation du contrat Kafka et de schemaVersion.
- Gestion des versions croissantes des événements.
- Déduplication des messages déjà traités.
- Protection contre les événements obsolètes.
- Replanification des rappels existants non envoyés.
- Création des notifications de changement.
- Vérification du contexte métier avant envoi.
- Configuration de trois nouvelles tentatives avec un délai de trois secondes.
- Publication des messages en échec dans un DLT.
- Persistance transactionnelle des versions et des notifications.

### 10.2. Tests réels Kafka et PostgreSQL

Les tests ont été réalisés sur un topic et un groupe Kafka isolés,
avec les envois d'emails désactivés.

| ID | Scénario | Résultat observé | État |
|---|---|---|---|
| EVT-01 | Démarrage de Notification Service | Health UP | Validé |
| EVT-02 | Connexion du consommateur Kafka | Consommateur actif | Validé |
| EVT-03 | Message JSON incomplet | Message transféré au DLT | Validé |
| EVT-04 | EventUpdated avec échec OAuth2 volontaire | HTTP 401 puis DLT | Validé |
| EVT-05 | Échec du traitement transactionnel | Aucune version persistée | Validé |
| EVT-06 | Rejeu du message en échec | Message récupéré dans le DLT | Validé |
| EVT-07 | Validation des offsets | Offset 3, Lag 0 | Validé |
| EVT-08 | Disponibilité après les erreurs | Health UP | Validé |
| EVT-09 | Gestion SQL des versions | 8 scénarios réussis | Validé |
| EVT-10 | Nombre exact de nouvelles tentatives | Configuré mais non mesuré | À confirmer |
| EVT-11 | Changement réel publié par Event Service | Intégration complète | À réaliser |

### 10.3. Résultats Maven

- Tests recensés : 199.
- Tests réussis : 194.
- Échecs : 0.
- Erreurs : 0.
- Tests ignorés : 5.
- BUILD SUCCESS.

### 10.4. Limites et prochaines validations

Le secret OAuth2 volontairement invalide permet de tester
la gestion des erreurs sans envoyer de notification réelle.

Le transfert dans le DLT et le rollback transactionnel
ont été vérifiés en conditions réelles.

Le nombre exact de nouvelles tentatives reste à mesurer.

La validation de bout en bout nécessite le snapshot Event
versionné et la publication réelle de EventUpdated.

La replanification des rappels devenus nouvellement éligibles
après un changement de date reste à vérifier.

La Saga d'annulation et le traitement de EventCancelled
font l'objet d'une intégration distincte.

La fonctionnalité EventUpdated reste désactivée par défaut
dans la configuration centrale avant validation collective.

## 11. Validation de l'intégration Customer Service

Date : 25 décembre 2026.

### 11.1. Contexte

Branche Customer testée : `feature/customer-notification-recipient`, commit `da80b46` (Nour).
Endpoint validé : `GET /api/v1/internal/customers/{sub}/notification-recipient`.

### 11.2. Configuration Keycloak M2M validée

| Paramètre | Valeur vérifiée |
|---|---|
| Client | notification-service-m2m |
| Rôle realm | customer:notification:read |
| Scope OAuth2 | customer-api |
| Audience JWT | customer-service |
| azp dans le token | notification-service-m2m |

Le rôle `customer:notification:read` a été créé et assigné au service account
dans le realm actif. Le scope `customer-api` a été ajouté en scope optionnel
du client `notification-service-m2m`.

### 11.3. Tests HTTP manuels réels

| ID | Scénario | Résultat observé | État |
|---|---|---|---|
| CST-01 | Toutes préférences activées | bookingConf=true, reminders=true, eventChanges=true | Validé |
| CST-02 | Toutes préférences désactivées | bookingConf=false, reminders=false, eventChanges=false | Validé |
| CST-03 | Seul bookingConfirmation activé | bookingConf=true, reminders=false, eventChanges=false | Validé |
| CST-04 | Seul reminders activé | bookingConf=false, reminders=true, eventChanges=false | Validé |
| CST-05 | Seul eventChanges activé | bookingConf=false, reminders=false, eventChanges=true | Validé |
| CST-06 | Sans token | HTTP 401 | Validé |
| CST-07 | Token CUSTOMER (mauvais azp) | HTTP 403 | Validé |
| CST-08 | UUID inexistant | HTTP 404 | Validé |
| CST-09 | UUID invalide (not-a-uuid) | HTTP 400 | Validé |

### 11.4. Test live Feign Notification → Customer (`CustomerRecipientLiveTest`)

5 tests, 0 échec, 0 erreur. Activables avec `NOTIFICATION_CUSTOMER_LIVE=true`.

| Test | Résultat |
|---|---|
| customerClientObtainsTokenAndCallsRecipientEndpoint | PASSED |
| lookupMapsBookingConfirmationPreference | PASSED |
| lookupMapsReminderPreference | PASSED |
| lookupReturnsEmptyForUnknownCustomer | PASSED |
| allPreferencesEnabledOnTestAccount | PASSED |

### 11.5. Suite Maven complète

- Tests recensés : 204.
- Tests réussis : 194.
- Échecs : 0.
- Erreurs : 0.
- Tests ignorés : 10 (5 existants + 5 live Customer).
- BUILD SUCCESS.

### 11.6. Anomalies observées côté infrastructure

Le scope `customer-api` n'était pas dans les scopes optionnels du client
`notification-service-m2m` dans le realm actif. Ajouté manuellement (voir section 11.2).
Le realm JSON de référence (`fix/notification-m2m-realm`, commit `aeedfe9`) est à jour.

Le rôle `customer:notification:read` n'était pas assigné au service account dans le
realm actif. Créé et assigné manuellement. La mise à jour du realm JSON est nécessaire
pour la prochaine installation propre.

### 11.7. Préférences par défaut confirmées

Lorsqu'aucune préférence n'est enregistrée pour un client, le service retourne :
- `bookingConfirmationEnabled: true` (en attente de validation de Yassine).
- `remindersEnabled: false`.
- `eventChangesEnabled: false`.

Ces valeurs correspondent à l'implémentation `PreferencesResponse.defaults()` de Nour.

## 12. Récupération des destinataires d'une annulation collective (Mission 2)

Date : 25 décembre 2026.

### 12.1. Contrat Booking validé

Endpoint : `GET /api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients`

| Paramètre | Valeur |
|---|---|
| Client OAuth2 | notification-service-m2m |
| Audience JWT | booking-service |
| Scope OAuth2 | booking-api |
| Rôle realm | booking:notification:read |
| azp | notification-service-m2m |
| Pagination max | size ≤ 50, page ≥ 0 |

Codes HTTP retournés par Booking :
- 200 : annulation COMPLETED, réponse valide
- 400 : pagination invalide (size > 50 ou page < 0)
- 401 : token absent ou invalide
- 403 : token valide mais droits insuffisants
- 404 : (eventId, cancellationId) inconnus
- 409 : annulation encore PENDING

Structure de réponse : `cancellationId`, `eventId`, `content` (liste de `{bookingId, customerId}`),
`page`, `size`, `totalElements`, `totalPages`.

### 12.2. Composants implémentés côté Notification

| Fichier | Rôle |
|---|---|
| `dto/CancellationRecipientResponse.java` | Entrée individuelle : bookingId + customerId |
| `dto/CancellationRecipientsPageResponse.java` | Réponse paginée avec validation d'enveloppe |
| `client/BookingNotificationClient.java` | Méthode Feign `findCancellationRecipients()` ajoutée |
| `CancellationRecipientLookup.java` | Adaptateur : pagination complète, déduplication, Result scellé |

### 12.3. Comportement de CancellationRecipientLookup

- Parcourt toutes les pages (DEFAULT_PAGE_SIZE = 50) jusqu'à la dernière.
- Accumule les entrées dans une liste immuable ordonnée.
- Maintient un `HashSet<UUID>` de bookingIds vus pour détecter les doublons inter-pages.
- Retourne un `Result` scellé :
  - `Found(List<CancellationRecipientResponse>)` : annulation complète, liste durable.
  - `NotFound()` : HTTP 404 de Booking.
  - `Pending()` : HTTP 409 de Booking (saga encore en cours).
- 400 Booking → `IllegalArgumentException` (erreur de programmation côté Notification).
- 401, 403, 5xx, timeout → `IllegalStateException` sans corps de réponse (retryable borné).

### 12.4. Résultats des tests unitaires

| Classe de test | Tests |
|---|---|
| `CancellationRecipientLookupTest` | 18 tests unitaires, 0 échec |
| `BookingNotificationLookupTest` | tests existants mis à jour pour implémenter `findCancellationRecipients()` |

Scénarios couverts :
- Page unique avec plusieurs entrées
- Liste vide
- Accumulation de deux pages (50 + 3 entrées)
- 50 pages × 50 entrées (2500 entrées, boundary)
- NotFound (404) et Pending (409)
- Null eventId / cancellationId → IllegalArgumentException
- Pagination invalide dans fetchPage (-1, 0, 51)
- 400 Booking → IllegalArgumentException
- 5xx, 401, 403, timeout → IllegalStateException sans corps
- Réponse null
- Enveloppe incomplète (champs manquants)
- Identifiants incohérents (eventId ou cancellationId différents)
- Métadonnées de pagination incohérentes (page echo, totalPages erroné)
- Entrée incomplète (bookingId null, customerId null)
- Doublon dans la même page
- Doublon entre deux pages

### 12.5. Suite Maven complète

- Tests recensés : 222.
- Tests réussis : 212.
- Échecs : 0.
- Erreurs : 0.
- Tests ignorés : 10.
- BUILD SUCCESS.

### 12.6. Tests réels avec Booking Service

Non réalisés à ce stade : la saga d'annulation (retainConfirmedRecipient + passage à COMPLETED)
n'est pas encore déclenchée depuis les données de test disponibles. Les tests unitaires isolent
complètement la dépendance via des stubs sans réseau.

Un test live `CancellationRecipientLiveTest` sera ajouté quand la saga Booking sera opérationnelle
et qu'un (eventId, cancellationId) COMPLETED sera disponible en environnement de test.

## 13. Consommateur Kafka EventCancelled (Mission 3)

Date : 25 décembre 2026.

### 13.1. Hypothèse de contrat documentée

Event Service ne publie pas encore EventCancelled. Le contrat supposé étend
EventLifecycleMessage avec `payload.cancellationId`. Cette hypothèse est documentée
dans DESIGN.md et doit être validée avec Oumaima avant activation.

La propriété `notification.event-cancelled.enabled` reste `false` par défaut.

### 13.2. Composants implémentés

| Fichier | Rôle |
|---|---|
| `EventCancelledEvent.java` | DTO Kafka avec validation complète |
| `EventCancelledKafkaConfiguration.java` | Factory Kafka : DLT, 3×3s retry, AckMode.RECORD |
| `EventCancelledListener.java` | Désérialisation + délégation au processor |
| `EventCancelledProcessor.java` | Neutralisation rappels + lookup Booking + enfilement notices |
| `EventReminderRepository.cancelPendingForEvent()` | Nouvelle méthode de neutralisation en masse |
| `V11__add_reminder_cancellation.sql` | Colonne cancelled_at + index (event_id, status) |

### 13.3. Comportement du processor

1. Validation du message (non-retryable → DLT si invalide).
2. `cancelPendingForEvent` avant la récupération des destinataires.
3. `CancellationRecipientLookup.findAll` → Booking 409 retryable, 404 retryable.
4. `enqueueCancellation` pour chaque destinataire (idempotent, PK cancellationId+bookingId).
5. Transaction unique : rollback total si une étape échoue.

### 13.4. Résultats des tests

| Classe | Tests | Résultat |
|---|---:|---|
| `EventCancelledProcessorTest` | 15 | 15/15 OK |
| `EventCancelledListenerTest` | 7 | 7/7 OK |
| `EventCancelledRepositoryTest` | 10 | 10/10 OK |
| **Total nouveaux tests** | **32** | **32/32 OK** |

### 13.5. Suite Maven complète

- Tests recensés : 256 (hors EventCancelledContextTests qui nécessite un broker Kafka).
- Tests réussis : 246.
- Échecs : 0.
- Erreurs : 0.
- Tests ignorés : 10.
- BUILD SUCCESS.

### 13.6. Tests non réalisés à ce stade

- `EventCancelledContextTests` : test de contexte Spring avec broker Kafka réel — exclu de la CI
  car le broker de test écoute sur localhost:29092 (non configuré dans l'environnement actuel).
  À activer quand un broker embarqué sera disponible dans les tests de contexte.
- Test de bout en bout : Event Service n'émet pas encore EventCancelled.
  À réaliser quand Oumaima aura validé et implémenté la publication.
- Test réel Booking : nécessite une saga d'annulation COMPLETED dans l'environnement partagé.

### 13.7. Concurrence avec EventUpdated

Un `EventUpdated` reçu après un `EventCancelled` ne peut pas réactiver les rappels :
`EventUpdatedProcessor` sort silencieusement si le statut du snapshot est `CANCELLED`.
Un rappel en `SKIPPED` n'est jamais ramené en `SCHEDULED` par `reschedulePendingForEvent`.

## 14. Livraison des emails d'annulation collective (Mission 4)

Date : 25 décembre 2026.

### 14.1. Composants modifiés

| Fichier | Modification |
|---|---|
| `EventChangeContextLookup.java` | Ajout du chemin `CANCELLED` dans `resolve()` |
| `EventChangeNoticeRepository.java` | Contenu de l'email mis à jour (objet professionnel, corps structuré) |

### 14.2. Comportement du chemin CANCELLED

| Condition | Résultat |
|---|---|
| Event CANCELLED + eventChangesEnabled=true | SENT |
| Event CANCELLED + eventChangesEnabled=false | SKIPPED |
| Event CANCELLATION_PENDING | SKIPPED (retryable) |
| Event PUBLISHED ou CLOSED | SKIPPED |
| Event introuvable | IllegalStateException (retryable) |
| Booking CANCELLED (attendu) | Pas vérifié — livraison normale |
| Customer 404 | SKIPPED |
| Customer indisponible | IllegalStateException (retryable) |
| Réponse Customer incomplète | IllegalStateException (retryable) |

### 14.3. Résultats des tests

| Classe | Nouveaux tests | Résultat |
|---|---:|---|
| `CancellationNoticeDeliveryTest` | 15 | 15/15 OK |
| `EventChangeContextLookupTest` | 0 (non-régression) | 9/9 OK |
| `EventChangeNoticeRepositoryTest` | 0 (non-régression) | 4/4 OK |

### 14.4. Suite Maven complète

- Tests recensés : 271.
- Tests réussis : 261.
- Échecs : 0.
- Erreurs : 0.
- Tests ignorés : 10.
- BUILD SUCCESS.

### 14.5. Garanties d'idempotence

- Clé d'enfilement : PK `(cancellationId, bookingId)` — un rejeu de EventCancelled ne crée pas de doublon en DB.
- Clé d'envoi email : `UUID.nameUUIDFromBytes("event-change/" + cancellationId + "/" + bookingId)` — stable entre redémarrages.
- Fenêtre sûre : 23 h depuis `first_delivery_started_at` → `REVIEW_REQUIRED` si dépassée.

### 14.6. Garanties de concurrence

- `markStarted` dans une transaction séparée (`REQUIRES_NEW`) avant `lockDue` → le statut `first_delivery_started_at` est visible par tous les workers concurrents.
- `lockDue` utilise `SELECT FOR UPDATE` → un seul worker traite chaque notice à la fois.
- La neutralisation des rappels (`cancelPendingForEvent`) s'exécute dans la transaction de `EventCancelledProcessor`, **avant** l'enfilement des notices → aucun rappel ne peut être envoyé après l'enfilement de la notice d'annulation.

### 14.7. Remboursements

L'email d'annulation n'annonce aucun remboursement. Le contrat Payment
(PaymentRefundRequested) n'est pas encore finalisé par Yahya. Notification Service
n'intègre pas Payment.

### 14.8. Limitations restantes

- Test de bout en bout avec envoi Resend réel : non réalisé (désactivé par défaut).
- Test de bout en bout avec EventCancelled réel : bloqué par l'absence de publication côté Event Service.
- Validation de concurrence réelle entre workers : garantie par SELECT FOR UPDATE, non mesurée.

## 15. Validation des rappels et EventUpdated

Date : 25 decembre 2026.

### Resultats Maven

- Tests recenses : 289.
- Tests reussis : 279.
- Echecs : 0.
- Erreurs : 0.
- Tests ignores : 10.
- BUILD SUCCESS.

### Tests conditionnels ignores

- BookingNotificationLiveTest : 4.
- CustomerRecipientLiveTest : 5.
- ResendEmailSenderLiveTest : 1.

### Validation PostgreSQL

Huit scenarios SQL sequentiels ont ete executes avec succes :

- Premiere version acceptee.
- Version superieure acceptee.
- Version identique rejetee.
- Version inferieure rejetee.
- Version maximale preservee.
- Rollback transactionnel.
- Rejeu apres rollback.
- Independance des evenements.

Un scenario concurrent supplementaire a ete execute sur PostgreSQL :

- Transaction 1 : version 7.
- Transaction 2 : version 9.
- Attente observee : environ 20 secondes.
- Version finale : 9.
- Identifiant du dernier message : correct.

Ces tests valident la logique SQL reproduite dans PostgreSQL.
Ils ne constituent pas une execution du repository Java
via JDBC sur PostgreSQL.

### Limites

La validation complete de la Saga EventCancelled reste dependante
de la publication Event Service et de la disponibilite des
destinataires persistants Booking.

Les rappels dont le traitement a commence sont proteges contre
une replanification risquant un double envoi.

Les tests reels de livraison Resend restent a finaliser.

## 16. Validation reelle des consommateurs Kafka

Date : 25 decembre 2026.

### Environnement

- Kafka 3.9.0.
- PostgreSQL 17.
- Trois consommateurs actifs simultanement.
- Topics, groupes et base PostgreSQL de test isoles.
- Livraison email desactivee.

### Resultats

- Demarrage simultane des trois consommateurs : valide.
- Health Check : UP.
- Validation des cles Kafka EventUpdated et EventCancelled : validee.
- Cle incorrecte : une seule tentative.
- Erreur temporaire : quatre tentatives par consommateur.
- Trois nouvelles tentatives espacees d'environ trois secondes.
- EventUpdated : 9,21 secondes entre premiere et derniere tentative.
- EventCancelled : 9,18 secondes entre premiere et derniere tentative.
- Publication dans les DLT et absence de retard consommateur : validees.
- Absence de persistance des notifications et versions en echec : validee.

### Tests automatises

- Tests recenses : 295.
- Tests reussis : 285.
- Tests ignores : 10.
- Echecs : 0.
- Erreurs : 0.
- BUILD SUCCESS.

### Limites

Les erreurs OAuth2 ont ete provoquees volontairement pour valider
les mecanismes de reprise et de transfert vers les DLT.

La publication metier reelle EventCancelled et le traitement
complet de la Saga restent a valider avec Event et Booking.

L'indisponibilite du broker pendant la publication dans le DLT
n'a pas ete testee dans ce scenario.

## 17. Real Kafka and Resend delivery integration test

Date: 2026-12-25

### Test environment

- Dedicated PostgreSQL test database.
- Dedicated Kafka topic and consumer group.
- Isolated Notification Service instance on port 18089.
- Real Customer Service on port 8082.
- Real Keycloak OAuth2 client credentials authentication.
- Real Resend email provider.
- Synthetic BookingConfirmed event.
- Reminder planning and event change notifications disabled.

### Results

| Scenario | Result |
|---|---|
| Customer recipient lookup | PASS |
| Customer email validation | PASS |
| Booking confirmation preference | PASS |
| Kafka message consumption | PASS |
| Notification persistence | PASS |
| Resend delivery acceptance | PASS |
| Notification status SENT | PASS |
| Duplicate event replay | PASS |
| Single notification request | PASS |
| Single delivery attempt | PASS |
| Kafka consumer lag equal to zero | PASS |

### Idempotency verification

The same BookingConfirmed event was published twice.

Final database state:
- Notification requests: 1
- Status: SENT
- Delivery attempt count: 1

Final Kafka state:
- Current offset: 2
- Log end offset: 2
- Lag: 0

### Limitations

- BookingConfirmed was generated manually, not by Booking Service.
- Actual inbox reception requires manual confirmation.
- Redirected application log files were unavailable.
- Database and Kafka state were used to verify processing.

## BookingConfirmed — Kafka retry, DLT et rejeu

Test automatisé : `BookingConfirmedKafkaTest`.

Infrastructure :
- Broker Kafka embarqué et topics isolés.
- Base H2 en mode PostgreSQL avec les migrations nécessaires.
- Listener et repository réels, avec simulation des erreurs techniques.
- Aucun envoi externe d'email.

Scénarios validés :
- JSON invalide transmis au DLT.
- Clé Kafka incorrecte transmise au DLT.
- Erreur temporaire : deuxième tentative réussie.
- Erreur persistante : trois tentatives, puis publication DLT.
- Rejeu d'une confirmation : une seule demande persistée.
- Le consommateur poursuit le traitement après les erreurs.

Les paramètres de test sont un délai de 100 ms et deux reprises.
Les valeurs par défaut du service sont 3000 ms et trois reprises.

Validation globale après correction :
- 307 tests recensés.
- 297 tests réussis.
- 10 tests ignorés.
- Aucun échec ni erreur.
- BUILD SUCCESS.

## Validation du versionnement du planning

Le contrat Event utilise deux versions distinctes :

- eventVersion : version métier générale.
- scheduleVersion : version du planning.

Les tests couvrent les scénarios suivants :

- Modification suivie d'une fermeture.
- Changement de dates suivi d'un changement de lieu.
- Réception désordonnée des messages.
- Rejeu d'un message déjà traité.
- Conservation des dates et du lieu dans le planning communiqué.
- Déduplication par événement, réservation et version du planning.
- Progression monotone du curseur.
- Rollback atomique du curseur et des notices.

EventSchedulePostgreSQLTest utilise une instance PostgreSQL 17
isolée avec Testcontainers et les migrations Flyway V1 à V12.

Les scénarios combinent le processor et les repositories réels,
avec simulation des réponses HTTP des services distants.

Résultat de la suite complète :

| Indicateur | Résultat |
|---|---:|
| Tests recensés | 331 |
| Tests réussis | 321 |
| Échecs | 0 |
| Erreurs | 0 |
| Tests ignorés | 10 |

La validation de bout en bout avec Event et Booking reste prévue
lors de l'intégration collective.

## 18. Bilan des validations isolées des 27–29 décembre 2026

Les chiffres antérieurs sont conservés comme historique. La suite standard du 29 décembre a recensé 331 tests (321 réussis, 10 ignorés, 0 échec, 0 erreur) sur `ed3cab8`. Les validations suivantes ont été menées séparément, avec des bases, topics et groupes de test dédiés.

| Scénario | Preuve / résultat | Limite |
|---|---|---|
| Notification → Booking | 4 tests live HTTP/M2M réussis | La pagination distribuée aux seuils exacts 50/100/150 reste à valider |
| Notification → Customer | 5 tests live réussis ; BUILD SUCCESS | Les tests live sont distincts des tests standard |
| Notification → Event | Snapshot 200 avec JWT M2M, audience Event et rôle de service vérifiés | L'état du realm partagé reste à confirmer après intégration |
| Replanification EventUpdated synthétique | Versions croissantes, rejeu sans doublon, offset Kafka 4/4 et LAG 0 | Les messages ont été injectés dans les bases isolées |
| Dates puis fermeture (API Event) | Statut CLOSED, versions eventVersion/scheduleVersion 3/1, 2 notices UPDATED finales | EventClosed n'est pas directement consommé par Notification |
| Dates puis lieu (API Event) | Statut PUBLISHED, versions 3/2, 2 notices UPDATED finales | Aucun envoi réel pour ces quatre notices |
| Sécurité de livraison | 4 notices PENDING, attempt_count=0, aucun début de livraison observé | Ne prouve pas à elle seule la désactivation effective de tout worker |
| Resend (preuve du 25 décembre) | Voir section 17 : SENT et une tentative après rejeu | Confirmation synthétique, pas de paiement ni de chaîne collective |

La validation Event a constaté un écart initial de formatage de date dans le runner, corrigé par une lecture SQL qui confirme les dates persistées. Les six événements d'outbox Event ont été retrouvés dans les topics isolés. La fermeture est distincte de l'annulation ; aucun changement de contrat n'a été effectué. L'activation collective reste soumise à la disponibilité de Payment et à l'accord de l'équipe.

Les tests live, les envois réels et la Saga ne doivent pas être activés automatiquement par les suites Maven standard.

## Verification finale du cahier des charges - 31 decembre 2026

- Circuit breaker Feign implemente avec Resilience4j.
- Protection independante par destination HTTP.
- Erreurs metier 404 et 409 preservees.
- Aucun retry automatique supplementaire.
- Cinq tests de resilience reussis.
- Suite Notification : 336 tests, 326 reussis,
  10 ignores, aucun echec ni erreur.
- Rappels, preferences, replanification et deduplication
  couverts par les tests automatises.
- Livraison reelle d'un rappel dans la chaine complete
  et Saga collective encore a valider.

## Validation de resilience HTTP - 31 decembre 2026

- Client OpenFeign gere par Spring.
- Serveur HTTP local reel sur port dynamique.
- Dix appels HTTP 503 recus.
- Onzieme appel bloque sans atteindre le serveur.
- Reprise des appels HTTP 200 apres le delai d'ouverture.
- Test FeignCircuitBreakerLiveHttpTest : BUILD SUCCESS.
- Aucun echec, aucune erreur.
- Aucun impact sur PostgreSQL, Kafka ou les services actifs.

Ce test valide la resilience HTTP isolee.
La validation dans les services metier deployes reste distincte.

## Validation reelle du rappel - 31 decembre 2026

- EventReminderLiveTest : BUILD SUCCESS.
- Planification et persistance dans une base H2 isolee.
- Veritable EventReminderWorker et adaptateur Resend.
- Statut final : SENT.
- Nombre d'appels au fournisseur : 1.
- Deuxieme execution sans nouvel envoi.
- Aucun doublon, aucun echec, aucune erreur.
- Activation explicite par NOTIFICATION_REMINDER_LIVE=true.
- Reponses Booking, Event et Customer simulees.
- Aucun impact sur les donnees partagees.
- Reception effective dans Gmail confirmee le 31 decembre 2026.

## Validation circuit breaker et reprises EventUpdated - 1 janvier 2027

- Correction demandee lors de la revue des PR #36 et #25.
- Circuit breaker Notification : duree d'ouverture de 10 a 5 secondes.
- Valeur par defaut Java et configuration centrale alignees.
- Trois reprises Kafka espacees de 3000 ms conservees.
- Test EventUpdatedCircuitBreakerKafkaTest : BUILD SUCCESS.
- Kafka embarque, Feign reel, serveur HTTP Event simule et JDBC H2.
- Deux tentatives bloquees avant le retablissement.
- Reprise Kafka reussie.
- Rappel replanifie avec le nouveau startDate.
- Une seule notification de changement enregistree.
- Rejeu sans doublon.
- Aucun message en DLT.
- Suite Notification : 339 tests, 328 reussis, 11 ignores.
- Aucun echec ni erreur.
