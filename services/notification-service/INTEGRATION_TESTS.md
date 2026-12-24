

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



Le comportement du statut CLOSED reste soumis à la validation

de l'équipe Event.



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



Date : 24 décembre 2026.



| Indicateur | Résultat |

|---|---:|

| Tests recensés | 167 |

| Tests réussis | 162 |

| Échecs | 0 |

| Erreurs | 0 |

| Tests ignorés | 5 |

| Résultat Maven | BUILD SUCCESS |



\## 9. État de validation



\- Suite Maven complète : validée.

\- Adaptateur de contexte des rappels : 10 tests réussis.

\- Intégration réelle Booking avec OAuth2 M2M : validée.

\- Adaptateur Event : implémenté et testé.

\- Planification automatique des rappels : implémentée et testée.

\- Intégration complète Customer : en attente.

\- Contrats Kafka de changement et d'annulation : en attente.

\- Replanification automatique après changement : à finaliser.

\- Validation complète de bout en bout : à réaliser.



Les scénarios de ce document décrivent les résultats attendus.

Ils ne constituent pas une preuve de leur exécution réelle.
