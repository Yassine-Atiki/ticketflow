# Conception de Notification Service

FR-014 prévoit les confirmations, rappels et changements importants via les canaux configurés, en respectant les préférences et désabonnements. Customer Service possède les coordonnées et préférences. Notification Service possède les futures demandes de notification, leur canal, les tentatives et le résultat.

## Intégration Customer (contrat convenu, côté Notification)

- Endpoint appelé : `GET /api/v1/internal/customers/{customerId}/notification-recipient`, où `customerId` est le sujet Keycloak (claim `sub`) du client.
- Authentification machine-to-machine : client OAuth2 `notification-service-m2m` (registration locale `notification-m2m`, scopes `customer-api` et `roles`), rôle realm attendu côté Customer : `customer:notification:read`. Le secret vient uniquement de `NOTIFICATION_M2M_CLIENT_SECRET` dans l'environnement.
- Réponse attendue : `{"email": "...", "bookingConfirmationEnabled": true}`. Les deux champs sont obligatoires : une préférence absente ou nulle est une réponse incomplète, réessayée selon la politique de livraison, jamais interprétée comme un accord d'envoi.
- Sémantique des échecs : un 404 signifie un destinataire définitivement inconnu et fait passer la demande à `SKIPPED` sans envoi ; toute autre erreur HTTP, temporarité ou réponse incomplète laisse la demande `PENDING`, avec au maximum trois tentatives puis `FAILED`, et `REVIEW_REQUIRED` après la fenêtre sûre de reprise de 23 heures. Aucun corps de réponse Customer ou jeton n'est repris dans les messages d'erreur.
- Bascules : `notification.customer.enabled` active l'intégration Feign/OAuth2 ; `notification.delivery.enabled` exige à la fois l'intégration Customer et un `EmailSender`, sinon le démarrage échoue explicitement plutôt que d'ignorer silencieusement des confirmations. `notification.email.provider=resend` sélectionne l'adaptateur Resend (`NOTIFICATION_RESEND_API_KEY`, `NOTIFICATION_EMAIL_FROM` en environnement uniquement).
- Sécurité HTTP locale : les chemins techniques (actuator, OpenAPI, Swagger UI) restent ouverts ; tout autre chemin HTTP est refusé tant qu'aucune API métier autorisée n'est définie. Le consommateur Kafka reste désactivé par défaut (`notification.booking-listener.enabled`).

## Intégration Booking (contrats validés)

- `GET /api/v1/internal/bookings/{bookingId}/notification-snapshot` et
  `GET /api/v1/internal/events/{eventId}/bookings?status=CONFIRMED&page=0&size=50` sont consommés
  par le client `notificationBookingClient` avec la registration `notification-booking-m2m`
  (client `notification-service-m2m`, audience `booking-api`, rôle realm
  `booking:notification:read`).
- L'écriture paginée reste une lecture à un instant donné : ce n'est pas un instantané durable
  des réservations affectées. La rétention durable avant compensation d'une annulation doit
  être coordonnée entre équipes, et chaque réservation est revalidée avant tout envoi.
- La page retournée doit échoer la requête (`page`, `size`), rester cohérente avec
  `totalElements`/`totalPages`, autoriser une page finale partielle et refuser une page hors
  limites ; un doublon de `bookingId` au sein d'une même page est une réponse invalide.
- Seul le statut `CONFIRMED` est accepté sur la consultation paginée ; toute erreur HTTP,
  timeout, réponse incomplète ou incohérente reste réessayable bornée sans jamais supposer
  l'absence de réservations ni une confirmation.
- Un test réel Resend optionnel et isolé (`ResendEmailSenderLiveTest`) est documenté dans le
  README : désactivé par défaut, il n'envoie qu'un email fictif unique à une adresse de test
  contrôlée, avec clé d'idempotence existante et sans nouvelle tentative aveugle.

## Intégration Event (contrat validé)

- `GET /api/v1/internal/events/{eventId}/notification-snapshot` est consommé par le client
  `notificationEventClient` avec la registration `notification-event-m2m` (client
  `notification-service-m2m`, secret environnement). La réponse est validée champ par champ :
  `eventId` doit échoer la requête, le statut doit être l'un des quatre statuts validés
  (`DRAFT`, `PUBLISHED`, `CLOSED`, `CANCELLED`), les dates ISO 8601 UTC doivent être
  cohérentes (`endDate` après `startDate`) et le lieu doit être complet. Un 404 contractuel
  donne `Optional.empty` ; toute autre erreur HTTP, timeout ou réponse invalide reste
  réessayable bornée sans jamais supposer l'événement absent.
- Sécurité : audience JWT validée par le contrat `event-service` et rôle realm proposé
  `event:notification:read`. Le scope OAuth2 `event-api` demande la validation de Yassine :
  il ne faut pas confondre le scope OAuth2 (accordé au token par le client scope Keycloak)
  avec l'audience JWT exigée par le resource server Event. Point restant à aligner avec
  Oumaima/Yassine : le client scope realm actuel expose une audience `event-api`, alors que le
  contrat validé cite l'audience `event-service` ; l'un des deux côtés (mapper d'audience côté
  realm ou audience acceptée par Event) doit être ajusté avant activation.
- Aucune décision de rappel n'est prise ici : les statuts autorisant les rappels et les
  changements restent à valider avec Oumaima ; les deux traitements demeurent désactivés.

## Flux cible

1. Consommer un événement dont le producteur et le schéma versionné sont confirmés, avec un identifiant d'événement stable.
2. Résoudre le destinataire et ses préférences via un contrat Customer Service. En cas d'échec de résolution, différer l'envoi selon une politique bornée.
3. Persister une demande dédupliquée avant d'acquitter l'événement Kafka. Lors d'une redélivrance, retrouver la demande existante.
4. Traiter la demande avec un adaptateur de canal. Consigner le résultat, borner les reprises et prévoir un traitement des messages invalides ou épuisés. Définir avec le fournisseur la stratégie d'idempotence pour les cas où une réponse d'envoi est perdue.

## Contrats à valider

- Rappels : accès autorisé à la réservation et à la date/statut de l'événement, préférence de rappel et délai retenu. La création automatique des rappels n'est pas raccordée.
- Changements importants : le planificateur interne compare deux versions du même événement (annulation, date, lieu). Il faut un événement métier versionné ou un autre mécanisme autorisé fournissant ces versions et les réservations affectées. Pour une annulation, les destinataires doivent être déterminés à partir des réservations concernées avant les éventuelles compensations ; ne pas supposer qu'une réservation reste confirmée après annulation. Le contrat des préférences de changements importants doit être validé.
- La file locale `event_change_notice` déduplique par identifiant stable du changement et réservation. Le traitement planifié (désactivé par défaut, `notification.changes.enabled=true` pour l'activer après intégration) exige une résolution autorisée du destinataire, de sa préférence actuelle et de l'applicabilité du changement. Trois tentatives au maximum et délai de 30 secondes ; après la fenêtre sûre de reprise de 23 heures, vérification manuelle. Aucun topic de changement n'est supposé sans contrat producteur.
- Événement de confirmation initial, producteur, topic, version et identifiant permettant de retrouver le destinataire. Le cahier des charges cite notamment `BookingConfirmed`, `TicketIssued` et `NotificationRequested` à titre indicatif.
- API Customer Service pour les préférences et les désabonnements.
- Canaux retenus et moyen de vérifier les envois en développement sans contacter de vrais destinataires.

Le broker partagé est disponible sur `localhost:9092` depuis l'hôte et `kafka:29092` depuis Docker. Le raccordement du consommateur et les migrations métier dépendent de la validation des contrats ci-dessus.
