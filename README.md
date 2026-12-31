# TicketFlow

TicketFlow permet de trouver un événement, de réserver des places, de simuler le paiement et de retrouver ses billets dans un navigateur. L’administrateur publie le catalogue. L’organisateur gère uniquement les événements qui lui sont affectés et ceux qu’il crée. Le support peut diagnostiquer une réservation par sa référence, sans accéder au profil du client.

Le projet comprend aussi les notifications Kafka, le chat du catalogue via MCP et la consultation des réservations depuis Telegram après liaison du compte.

## Démarrer la démonstration

Sous Windows, installez **Docker Desktop** avec le moteur Linux et Docker Compose v2, **JDK 21**, **Maven**, **Node.js 20.19 ou 22.12 minimum** et **Brave**. Utilisez Git pour Windows ou OpenSSL si vous activez le webhook HTTPS local. Le premier démarrage télécharge les images et les dépendances.

```powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
docker info --format '{{.OSType}}'
.\scripts\Compose-Demo.ps1
.\scripts\Compose-Demo.ps1 -Action Status
.\scripts\Compose-Demo.ps1 -Action Migrations
$brave = "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe"
if (!(Test-Path $brave)) { $brave = "$env:ProgramFiles\BraveSoftware\Brave-Browser\Application\brave.exe" }
& $brave 'http://localhost:14200'
```

L’application répond sur [localhost:14200](http://localhost:14200) et le Keycloak de recette sur [localhost:18180](http://localhost:18180). Ce projet Compose dispose de ses propres volumes PostgreSQL et Kafka. Les fichiers H2 et le Keycloak du lanceur historique sont indépendants. Le script génère les identifiants dans `.local-run/compose-rendu/runtime.env`, hors Git. Conservez ce fichier avec le volume PostgreSQL.

À partir de JAR et d’un build Angular à jour, ajoutez `-SkipBuild`. Pour tester la livraison d’e-mails, la vérification Keycloak à l’inscription et le webhook HTTPS local, lancez `.\scripts\Compose-Demo.ps1 -MailTest -VerifyEmail -TelegramTls`. La vérification d’adresse est facultative dans le démarrage de démonstration.

```powershell
.\scripts\Compose-Demo.ps1 -Action Backup
.\scripts\Compose-Demo.ps1 -Action Stop -MailTest -TelegramTls
```

Le backup produit un fichier PostgreSQL par base dans le dossier local de recette. L’arrêt conserve les volumes. [Lanceur Windows historique et dépannage](docs/DEMONSTRATION.md)

## Scénario dans Brave

1. Se connecter comme `catalogue-admin`. Dans **Administration**, créer un atelier futur à Casablanca avec deux places Standard à 60 MAD, puis le publier.
2. Dans une autre session Brave, se connecter comme `alice`, réserver une place et choisir **Paiement · Simulation → Simuler une réussite**. Ouvrir **Mes billets** et relever son statut actif.
3. Dans **Mes réservations**, annuler et vérifier le remboursement simulé. Le même billet porte alors le statut invalidé. Dans **Voir la synthèse**, l’administrateur retrouve deux places disponibles, 60 MAD bruts, 60 MAD remboursés et un net de 0 MAD.
4. Se connecter comme `organisateur-demo` pour créer un brouillon qui lui appartient, ou comme `support-demo` pour consulter le statut d’une réservation par sa référence. La synthèse d’un autre organisateur et les actions d’administration sont contrôlées côté serveur.
5. Tester **Mon profil** ou le bouton robot du catalogue. Le chatbot accepte un suivi de recherche et permet d’effacer le contexte. Pour Telegram, **Mes réservations → Lier Telegram** initie la liaison à usage unique.
6. Avec Mailpit et la vérification activés, ouvrir **Connexion → Créer un compte** avec une adresse `@example.test`. Dans Mailpit, suivre le lien reçu puis ouvrir **Mon profil** pour retrouver « Adresse vérifiée ».

Les comptes et mots de passe synthétiques de la démonstration figurent dans [le realm de recette](infra/keycloak/ticketflow-realm.json). Ils sont exclusivement destinés aux instances locales. Pour la console du Keycloak isolé, le compte de bootstrap est `admin-demo` et son mot de passe généré est conservé dans le fichier local sous `TF_KC_ADMIN`.

### Synthèse après un remboursement simulé

![Capture Brave de la synthèse PostgreSQL avec deux places disponibles, 60 MAD bruts, 60 MAD remboursés et 0 MAD net](docs/images/rendu-synthese.png)

### Diagnostic avec le compte support

![Capture Brave du diagnostic d’une réservation synthétique sans coordonnées du client](docs/images/rendu-support.png)

## Architecture

```mermaid
flowchart LR
  Brave --> Web["Angular / Nginx"]
  Brave --> Keycloak
  Web --> Gateway
  Telegram --> Gateway
  Gateway --> Event["Catalogue et inventaire"]
  Gateway --> Customer["Profil"]
  Gateway --> Booking["Réservation"]
  Gateway --> Payment["Paiement simulé"]
  Gateway --> Ticket["Billetterie"]
  Gateway --> Notification["Notifications"]
  Gateway --> Assistant
  Booking --> Event
  Booking --> Ticket
  Booking --> Payment
  Booking --> Kafka
  Kafka --> Notification
  Notification --> Booking
  Notification --> Event
  Notification --> Mailpit["Boîte SMTP de recette"]
  Assistant --> MCP["MCP public et personnel"]
  MCP --> Event
  MCP --> Booking
```

Chaque domaine possède une base PostgreSQL et un compte distincts. Flyway applique les migrations versionnées. Config Server distribue les paramètres et Eureka recense les services. Angular et le webhook passent par la Gateway. Kafka transporte la confirmation issue de l’outbox Booking. Les ports des services métier, de PostgreSQL et du broker restent internes à Compose.

## Fournisseurs externes

| Intégration | Recette locale | Configuration réelle |
|---|---|---|
| Assistant | Règles locales. Pour Ollama dans Docker Desktop, utiliser `http://host.docker.internal:11434/v1/chat/completions`, le modèle choisi et `TICKETFLOW_LLM_ALLOW_DOCKER_OLLAMA=true`. | Définir `TICKETFLOW_LLM_URL` en HTTPS, `TICKETFLOW_LLM_MODEL` et, selon le fournisseur, `TICKETFLOW_LLM_API_KEY`. |
| Telegram | `-TelegramTls` ouvre le webhook de test sur `https://localhost:14443/webhooks/telegram`. Le certificat local se trouve dans `.local-run/compose-rendu/tls/certificate.pem`. | Fournir un bot, un nom de domaine et un certificat HTTPS de confiance. Sur la machine de déploiement, le proxy HTTPS public relaie le seul chemin `POST /webhooks/telegram` vers `http://127.0.0.1:14200/webhooks/telegram`. Définir `TICKETFLOW_TELEGRAM_BOT_TOKEN`, `TICKETFLOW_TELEGRAM_PUBLIC_URL` et le même secret `TF_TELEGRAMWEBHOOK` pour le script et la pile. Démarrer avec `TICKETFLOW_TELEGRAM_DEMO=false` et lancer `scripts/Register-TelegramWebhook.ps1`. |
| E-mail | `-MailTest` active la livraison SMTP vers [Mailpit](http://localhost:18025). `-VerifyEmail` configure aussi Keycloak dans le realm isolé. | Définir `TICKETFLOW_NOTIFICATION_PROFILE=notifications-live` et `TICKETFLOW_SMTP_HOST`, `TICKETFLOW_SMTP_PORT`, `TICKETFLOW_SMTP_USER`, `TICKETFLOW_SMTP_PASSWORD`, `TICKETFLOW_SMTP_FROM`. Le SMTP réel exige STARTTLS et un destinataire vérifié. Pour envoyer les vérifications d’adresse en exploitation, configurer également **Realm settings → Email** dans Keycloak. [Guide Keycloak](https://www.keycloak.org/docs/26.4.7/server_admin/) |

Les secrets réels sont injectés à l’exécution. Une adresse publique HTTPS est requise pour que Telegram atteigne l’installation. [Référence du webhook Telegram](https://core.telegram.org/bots/api#setwebhook)

## Vérifications

Les 67 tests Maven, le build Angular et les dix scénarios Brave ont été validés. La recette couvre la réservation jusqu’au remboursement, la reprise après arrêt de Ticket et de Notification, le profil, les droits et l’audit, Mailpit et le webhook Telegram HTTPS local. Les lectures personnelles passent par un point d’entrée MCP distinct des outils publics. Les 26 migrations PostgreSQL s’appliquent et les huit sauvegardes se restaurent dans un conteneur isolé. Le fournisseur cloud, le bot Telegram public et le relais SMTP réel restent à vérifier après configuration.

```powershell
mvn.cmd -B -ntp verify
$env:TICKETFLOW_COMPOSE_WEB = 'http://localhost:14200'
$env:TICKETFLOW_E2E_BROWSER_PATH = $brave
# Avec la boîte et le webhook TLS de recette démarrés
$env:TICKETFLOW_TEST_MAILBOX = 'http://localhost:18025'
$env:TICKETFLOW_TEST_TELEGRAM = 'https://localhost:14443/webhooks/telegram'
$env:TICKETFLOW_TEST_VERIFY_EMAIL = 'true' # si -VerifyEmail est actif
$env:TICKETFLOW_TEST_TICKET_CRASH = 'true' # arrêt volontaire dans le projet Compose de recette
Push-Location frontend
npm.cmd run build
node.exe node_modules/@playwright/test/cli.js test compose.spec.ts --workers=1
Pop-Location
```

La recette d’accessibilité vérifie la navigation au clavier, le lien d’accès direct au contenu, le repère de page active, la langue du document et le catalogue à 390 px sans défilement horizontal. Le chatbot et les dialogues d’action proposent une fermeture au clavier. Pour extraire les libellés localisables d’Angular, lancez `npx ng extract-i18n --format=xlf2` depuis `frontend`. [Préparation Angular à la traduction](https://angular.dev/guide/i18n/prepare)

[Conformité au cahier des charges](docs/CONFORMITE.md) · [Résultats de recette](docs/VALIDATION.md) · [Contrat OpenAPI](docs/openapi.json)
