# TicketFlow

## Description de la plateforme

TicketFlow est une billetterie événementielle. Le **visiteur** explore le catalogue public, filtre les résultats par ville, catégorie, période ou prix et consulte la fiche d’un événement. Le **client** réserve des places, suit leur délai de maintien, simule un paiement, consulte ses billets et peut demander l’annulation de sa réservation.

L’**administrateur** gère le catalogue et les affectations. Le **gestionnaire** gère les événements qu’il crée ou qui lui sont affectés et consulte leurs synthèses de ventes, de réservations et de capacité. Le **support** peut vérifier l’état d’une réservation à partir de sa référence. Une fois connecté, le client peut aussi interroger le catalogue depuis le chat flottant.

## Aperçu visuel

Captures prises dans Brave avec des événements et des comptes de démonstration.

| Catalogue public | Réservation temporaire |
| --- | --- |
| [![Trois événements de démonstration dans le catalogue public](docs/images/readme-catalogue.png)](docs/images/readme-catalogue.png) | [![Une place Standard bloquée à 60 MAD avec l’échéance de la réservation](docs/images/readme-reservation.png)](docs/images/readme-reservation.png) |

| Chat flottant | Synthèse des ventes |
| --- | --- |
| [![Le chat affiche un atelier à Casablanca avec le filtre de prix appliqué](docs/images/readme-assistant.png)](docs/images/readme-assistant.png) | [![Synthèse après annulation avec deux places disponibles, 60 MAD bruts, 60 MAD remboursés et 0 MAD net](docs/images/rendu-synthese.png)](docs/images/rendu-synthese.png) |

## Architecture des services

```mermaid
---
config:
  flowchart:
    rankSpacing: 16
    nodeSpacing: 28
---
flowchart TB
    accTitle: Architecture de TicketFlow
    accDescr: Angular appelle la Gateway via Nginx et utilise Keycloak pour la connexion. Kafka transmet les confirmations à Notification. L’assistant utilise le serveur MCP privé pour ses lectures.
    Web["Angular · Nginx"] -->|"REST"| Gateway["API Gateway"]
    Web -->|"OIDC / PKCE"| Identity["Keycloak"]
    Gateway -.->|"Clés publiques"| Identity
    Telegram["Telegram"] -->|"HTTPS"| Gateway
    Gateway --> Domains["Event · Booking · Customer<br/>Payment · Ticket"]
    Gateway --> Notification["Notification"]
    Gateway --> Assistant["Assistant"]
    Domains -->|"BookingConfirmed"| Kafka["Kafka"]
    Kafka --> Notification
    Assistant -->|"Streamable HTTP"| MCP["Serveur MCP privé"]
    MCP -->|"Lit Event et Booking"| Domains
```

| Service | Rôle |
| --- | --- |
| Angular et Nginx | Affichent le catalogue, les espaces client et gestionnaire, ainsi que le chat flottant. Nginx transmet les requêtes applicatives à la Gateway. |
| API Gateway | Route les API publiques et privées, valide les jetons, limite le débit et journalise les opérations privilégiées. |
| Keycloak | Gère l’inscription, la connexion, les rôles et les sessions. |
| Config Server | Distribue les paramètres communs des services. |
| Eureka | Tient le registre des services joignables. |
| Customer | Gère le profil du client et enregistre les demandes de fermeture de compte. |
| Event | Gère la publication, les tarifs, l’inventaire et le périmètre des synthèses. |
| Booking | Retient les places, gère l’expiration et coordonne confirmation et annulation. |
| Payment | Simule les paiements et les remboursements. |
| Ticket | Émet un billet par place confirmée et invalide les billets annulés. |
| Notification | Applique les préférences et déduplique les confirmations, rappels et alertes de changement. |
| Assistant | Interprète les demandes et conserve le contexte temporaire du chat. |
| Serveur MCP | Exécute les lectures autorisées du catalogue ou des réservations. Les outils publics et personnels utilisent des accès distincts. |
| Kafka | Transporte les confirmations enregistrées dans la file d’envoi persistante de Booking. |
| PostgreSQL | Stocke les données par domaine, avec des bases et des comptes distincts. |

Les services métier, PostgreSQL, Kafka et MCP restent sur le réseau interne de Compose. Angular accède aux fonctionnalités via la Gateway et à la connexion via Keycloak. [Contrat OpenAPI](docs/openapi.json)

## Technologies

| Technologies | Utilisation dans TicketFlow |
| --- | --- |
| Java 21, Spring Boot 4 et Spring Cloud | Microservices, Gateway, configuration centralisée, découverte et appels REST avec OpenFeign et Resilience4j. |
| Angular 21, TypeScript et RxJS | Interface web réactive. Angular Localize permet d’extraire les libellés traduisibles. |
| Keycloak, OpenID Connect et JWT | Connexion avec PKCE, identité et autorisations côté serveur. |
| PostgreSQL 16 et Flyway | Données persistantes et migrations de chaque service. Le lanceur Windows historique utilise H2. |
| Apache Kafka 4 | Publication asynchrone et reprise des confirmations de réservation. |
| MCP Streamable HTTP, adaptateur Chat Completions et Ollama | Outils en lecture seule et interprétation des demandes. L’assistant dispose aussi de règles locales. |
| Docker Compose, Nginx et Mailpit | Démarrage local, service des fichiers web et boîte SMTP de test. |
| Maven, JUnit et Playwright | Tests serveur, build et recette dans Brave. |

## Fonctionnalités

| Statut | Fonctionnalité | Résultat |
| --- | --- | --- |
| **Validé localement** | Catalogue, inventaire, réservations et billets | Filtres, disponibilité, blocage temporaire, expiration, confirmation et restitution après annulation. La reprise après arrêt de Ticket a conservé le même billet lors de son invalidation. |
| **Validé localement** | Profil, rôles, administration, synthèses et support | Droits vérifiés côté API, gestionnaire limité à son périmètre, profil isolé entre clients et journal d’audit des actions privilégiées. |
| **Validé localement** | Chat du catalogue | Recherche et questions de suivi sur les événements publiés, accès aux fiches et effacement du contexte. Ollama a été testé localement. |
| **Simulé et validé** | Paiement et remboursement | Les scénarios de réussite, d’échec et d’annulation utilisent le simulateur. Aucun débit ni remboursement bancaire. |
| **Simulé et validé** | Notifications de démonstration | Confirmation, rappel et alerte selon les préférences. Une reprise après arrêt de Notification a rejoué deux changements sans doublon. |
| **Validé vers une boîte de test** | E-mail SMTP et vérification d’adresse Keycloak | Mailpit a capturé une confirmation unique malgré le rejeu du paiement. L’inscription avec vérification d’adresse a aussi été testée via Mailpit. |
| **Partiel** | Telegram | Liaison, webhook HTTPS local, déduplication et contrôle du propriétaire testés avec des mises à jour synthétiques. La recette avec un bot public reste à faire. |
| **Partiel** | Fournisseurs externes | Le connecteur IA cloud a été testé avec un serveur simulé. L’appel chez un fournisseur cloud et le relais SMTP réel restent à qualifier. |

La recette totalise **67 tests Maven réussis**, **10 scénarios Brave validés** et un build Angular réussi. Les **26 migrations Flyway** et la restauration de **huit sauvegardes PostgreSQL**, Keycloak compris, ont été vérifiées. [Détail des tests](docs/VALIDATION.md) · [Scénarios Playwright](frontend/e2e/compose.spec.ts)

## Prérequis et démarrage

- **Git pour Windows**, **JDK 21**, **Maven**, **Node.js 22 à partir de 22.12** (ou **Node.js 20 à partir de 20.19**) et **npm**.
- **Docker Desktop** avec moteur Linux et **Docker Compose v2**. Ouvrez Docker Desktop avant le lancement.
- **PowerShell** et **Brave**. Le certificat TLS de recette est généré avec OpenSSL, disponible avec Git pour Windows.

### Premier lancement sous Windows

Dans PowerShell, adaptez le chemin à votre copie du dépôt. La commande complète construit les services et Angular, récupère les dépendances et initialise les volumes de démonstration. Elle active Mailpit, la vérification d’adresse Keycloak et le webhook HTTPS local. Le premier lancement peut prendre plusieurs minutes.

```powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
docker info --format '{{.OSType}}'
docker compose version
.\scripts\Compose-Demo.ps1 -MailTest -VerifyEmail -TelegramTls
.\scripts\Compose-Demo.ps1 -Action Status -MailTest -TelegramTls
.\scripts\Compose-Demo.ps1 -Action Migrations
```

Ouvrez **[http://localhost:14200](http://localhost:14200)** dans Brave. Keycloak répond sur [http://localhost:18180](http://localhost:18180). Les identifiants générés par le script se trouvent dans `.local-run/compose-rendu/runtime.env`, un fichier ignoré par Git. Conservez-le avec le volume PostgreSQL.

- Avec des JAR et un build Angular à jour, ajoutez `-SkipBuild` à votre commande de démarrage.
- Mailpit répond sur [http://localhost:18025](http://localhost:18025). Pour le parcours web de base, `.\scripts\Compose-Demo.ps1` suffit.
- Arrêtez la recette complète avec `.\scripts\Compose-Demo.ps1 -Action Stop -MailTest -TelegramTls`. Les volumes sont conservés. [Guide Windows et dépannage](docs/DEMONSTRATION.md)

### Démo dans Brave

Les comptes `catalogue-admin`, `alice`, `bob`, `organisateur-demo` et `support-demo` utilisent les mots de passe synthétiques du [realm de démonstration](infra/keycloak/ticketflow-realm.json).

1. Avec **catalogue-admin**, ouvrez **Administration**. Créez puis publiez un atelier à Casablanca qui commence dans le futur. Prévoyez deux places Standard à **60 MAD**, avec une limite de deux places par commande.
2. Dans une fenêtre privée Brave, connectez-vous avec **Alice**. Ouvrez l’atelier, réservez une place, puis choisissez **Paiement · Simulation → Simuler une réussite**. Dans **Mes billets**, vérifiez que le billet est actif.
3. Dans **Mes réservations**, annulez la réservation. Le billet devient invalide et le remboursement simulé s’affiche. Côté administrateur, ouvrez **Administration → Voir la synthèse**. Elle affiche **2 places disponibles**, **60 MAD bruts**, **60 MAD remboursés** et **0 MAD net**.
4. Avec Alice, cliquez sur le bouton robot rouge. Demandez « Je cherche un atelier à Casablanca à moins de 100 DH » et ouvrez une fiche proposée.

### Fournisseurs externes

| Intégration | Configuration à fournir pour la recette réelle |
| --- | --- |
| IA cloud | Renseigner `TICKETFLOW_LLM_URL` en HTTPS, `TICKETFLOW_LLM_MODEL` et, si le fournisseur l’exige, `TICKETFLOW_LLM_API_KEY`. |
| Telegram | Fournir un bot et une URL HTTPS publique contrôlée. Relayer `POST /webhooks/telegram` vers la Gateway de la pile. Définir `TICKETFLOW_TELEGRAM_BOT_TOKEN`, `TICKETFLOW_TELEGRAM_PUBLIC_URL` et le même secret `TF_TELEGRAMWEBHOOK` pour le script et la pile. Démarrer avec `TICKETFLOW_TELEGRAM_DEMO=false` puis lancer `scripts/Register-TelegramWebhook.ps1`. |
| SMTP | Définir `TICKETFLOW_NOTIFICATION_PROFILE=notifications-live` et renseigner `TICKETFLOW_SMTP_HOST`, `TICKETFLOW_SMTP_PORT`, `TICKETFLOW_SMTP_USER`, `TICKETFLOW_SMTP_PASSWORD` et `TICKETFLOW_SMTP_FROM`. Configurer aussi le SMTP de Keycloak pour la vérification d’adresse en exploitation. |

## Roadmap

1. Qualifier le fournisseur IA cloud, le bot Telegram public et le relais SMTP réel, y compris leurs scénarios de panne.
2. Définir le traitement administratif des demandes de fermeture et la politique de conservation. Centraliser les journaux et les alertes.
3. Vérifier le déploiement cible, la montée en charge, la reprise et les sauvegardes en exploitation.
4. Compléter la recette d’accessibilité au lecteur d’écran et les traductions selon le public cible.

[Matrice de conformité détaillée](docs/CONFORMITE.md)
