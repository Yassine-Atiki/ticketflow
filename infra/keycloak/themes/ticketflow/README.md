# Thème TicketFlow pour Keycloak 26.8.2

Le thème de connexion hérite de `keycloak.v2`. Il habille les formulaires, messages et actions requises natifs avec Coral & Royal Blue, les polices Inter et Playfair Display et les ressources du frontend. Les licences des polices accompagnent celles-ci. La boutique TicketFlow est en français. Le bundle de repli en français couvre les libellés principaux d'un realm dont les locales ne sont pas configurées.

Le Compose monte le thème en lecture seule. L'import initial sélectionne `ticketflow` pour la connexion dans un nouveau realm. Un démarrage avec import conserve les realms existants.

## Activation sur un realm déjà importé

1. Sur un environnement autorisé, prévoir une interruption de la connexion et recréer uniquement le service Keycloak avec la configuration Compose du dépôt. Conserver les volumes et la base.
2. Dans la console du realm `ticketflow`, ouvrir **Realm settings → Themes**, choisir `ticketflow` dans **Login theme** et enregistrer.
3. Vérifier le login dans une session privée. Pour revenir au thème précédent, le sélectionner de nouveau dans la même liste.

Les règles d'inscription et de récupération du mot de passe dépendent du realm. Pour ouvrir l'inscription, valider l'attribution du rôle initial et le rattachement sécurisé au profil Customer. Pour la récupération et les confirmations par e-mail, configurer un SMTP de recette et valider les politiques de vérification et d'expiration. Les écrans restent hérités des flows natifs de Keycloak.

[Guide des thèmes Keycloak](https://www.keycloak.org/ui-customization/themes)
