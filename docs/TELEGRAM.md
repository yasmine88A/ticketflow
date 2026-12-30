# Assistant personnel Telegram · FR-016 à FR-019

La page **Mes réservations → Lier Telegram** ouvre `/mes-reservations/telegram`. Une session Keycloak avec le rôle `CUSTOMER` émet un code à usage unique valable dix minutes. Un nouveau code invalide le précédent. La révocation retire la liaison et le code en attente. L’Assistant conserve uniquement le sujet TicketFlow, l’identifiant de la conversation, l’empreinte du code et les identifiants des mises à jour récentes. Il ne conserve pas le texte des commandes.

## Recette locale dans Brave

Depuis la racine du dépôt, démarrer [la pile de démonstration](DEMONSTRATION.md) avec `-TelegramDemo`. Dans Brave, une fois connecté comme Alice, créer une réservation et générer son code depuis **Mes réservations → Lier Telegram**. Utiliser un identifiant de conversation synthétique propre à cette recette. Le script invite à saisir le code afin de le garder hors de l’historique des commandes PowerShell.

```powershell
.\scripts\Invoke-TelegramDemo.ps1 -ChatId 11001
# Saisir la commande /start affichée dans Brave.
.\scripts\Invoke-TelegramDemo.ps1 -ChatId 11001 -Text '/reservations'
.\scripts\Invoke-TelegramDemo.ps1 -ChatId 11001 -Text '/reservation 123'
```

Remplacer `123` par la référence d’Alice. Dans Brave, cliquez sur **Vérifier la liaison**. Connecter Bob dans une autre fenêtre privée, générer son propre code, puis répéter les commandes avec `-ChatId 11002`. La même référence doit donner « Réservation introuvable dans votre compte ». Révoquer les liaisons depuis Brave et refaire `/reservations`, qui doit demander de lier un compte. Avec un dossier personnalisé, ajouter `-DataDirectory '.local-data/fr015-filters-lab'` aux appels du script.

`/evenements` ou `/evenements Atelier` utilise les outils MCP publics. `/reservations` et `/reservation NUMERO` passent par une API privée en lecture seule, authentifiée entre Assistant et Booking. Booking refait la vérification sur le propriétaire et renvoie uniquement la référence, le titre, la quantité et le statut. Une phrase demandant d’annuler ou de payer renvoie l’aide. Les commandes personnelles ne sont jamais envoyées à un modèle de langage.

## Configuration réelle à qualifier

- Déployer l’accès Gateway à `POST /webhooks/telegram` en HTTPS et limiter les méthodes et la taille au point d’entrée. Activer `TICKETFLOW_TELEGRAM_ENABLED=true` avec `TICKETFLOW_TELEGRAM_DEMO=false`. Le lanceur `-TelegramDemo` force le mode local.
- Fournir `TICKETFLOW_TELEGRAMBOOKING_TOKEN` à Assistant et Booking et `TICKETFLOW_TELEGRAMWEBHOOK_TOKEN` à Assistant via des secrets d’exécution. Cela doit être une valeur propre au webhook et conforme au format Telegram. `TICKETFLOW_TELEGRAM_BOOKING_URL` pointe vers Booking sur le réseau privé.
- Avec le jeton du bot dans un gestionnaire de secrets, configurer `setWebhook` avec l’URL HTTPS et le même `secret_token` et les seuls updates `message`. Le secret est comparé avant lecture du corps, limité à 16 Kio. Seuls les messages de conversation privée récents sont traités, à raison de 15 mises à jour par minute par conversation. Le stockage déduplique les identifiants pendant 24 heures. Les mises à jour datant de plus de dix minutes sont écartées. [Référence Telegram setWebhook](https://core.telegram.org/bots/api#setwebhook)
- La réponse au webhook peut demander directement `sendMessage`. Cette méthode ne fournit pas un accusé de livraison à TicketFlow. Le client peut répéter une commande de lecture avec une nouvelle mise à jour si la réponse n’arrive pas. La livraison de bout en bout, le HTTPS et l’activation côté Telegram restent à tester avec un vrai bot. [Réponses aux webhooks Telegram](https://core.telegram.org/bots/api#making-requests-when-getting-updates)
