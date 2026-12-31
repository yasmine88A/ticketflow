# TicketFlow — démonstration locale

Cette branche part du TP5 (e57523b). Elle relie le catalogue, l’administration, les réservations temporaires et le paiement simulé à la consultation de billets dans Angular. La recette du rendu ajoute Kafka, les notifications et les deux assistants avec des fournisseurs de démonstration.

Le [README de rendu](../README.md) décrit le démarrage complet avec Compose et PostgreSQL sur des volumes isolés. Le présent guide conserve les commandes Windows avec H2.

## Ce qui est livré

- Accueil, catalogue public avec recherche et pagination, fiche événement, connexion et déconnexion, confirmation explicite, espace « Mes réservations ».
- Interface française responsive, blanc, rouge et noir ; chargement, listes vides, erreurs et boutons bloqués pendant l’enregistrement.
- Keycloak OIDC : Authorization Code avec PKCE S256, client public, aucun secret ni mot de passe dans le frontend, jetons uniquement en mémoire.
- Routes Gateway explicites. Validation JWT à la Gateway **et dans chaque service métier** : signature RS256, expiration, issuer, audience ticketflow-api, sujet obligatoire. Rôles CUSTOMER/ADMIN vérifiés dans les services.
- Propriété des réservations par le sub vérifié du jeton. Les identifiants envoyés par le navigateur ne déterminent jamais le propriétaire. Chaque lecture par identifiant filtre le propriétaire ; une réservation d’un autre compte renvoie 404.
- Les anciennes réservations sans propriétaire restent sans propriétaire et invisibles aux clients.
- OpenFeign et Resilience4j gèrent les échanges interservices. Une demande au résultat incertain est conservée pour rapprochement.
- Configuration de démonstration centralisée via Config Server, H2 sur disque par domaine, Keycloak persistant dans un volume Docker.
- Administration avec le rôle ADMIN pour créer, modifier, publier et dépublier les événements. Les routes publiques et la validation OpenFeign de Booking lisent uniquement les événements publiés.
- Les [réservations temporaires](RESERVATIONS-TEMPORAIRES.md) affichent les catégories, les places disponibles, le total serveur et l’échéance de maintien. Voir aussi la [matrice de conformité](CONFORMITE.md).
- Les profils de démonstration activent le [paiement simulé et les billets](PAIEMENT-BILLETS.md). Chaque service a sa propre base et la confirmation convertit le blocage en places vendues.
- L’inscription passe par Keycloak. **Mes réservations** permet d’annuler ses propres réservations sous la politique locale ci-dessous.
- La démo FR-014 ajoute **Notifications**, les confirmations, les rappels et les alertes simulés. [Recette Kafka et notifications](KAFKA-BOOKING.md)
- Après connexion, le bouton robot rouge ouvre l’assistant flottant pour la recherche et les fiches du catalogue public. [Recette de l’assistant public](ASSISTANT-PUBLIC.md)
- **Mes réservations → Lier Telegram** permet de tester une liaison et de lire ses réservations avec un webhook local simulé. [Recette Telegram](TELEGRAM.md)

Le catalogue affiche les informations de l’événement, son tarif de départ et la disponibilité. Les événements historiques gardent leur visibilité et leur identifiant. Une fiche historique sans tarifs configurés reste visible avec réservation indisponible.

## Démarrer la recette complète du rendu

Ouvrir Docker Desktop et attendre le moteur Linux. Si une ancienne pile Java répond déjà sur `localhost:4200`, l’arrêter avec `.\scripts\Stop-Demo.ps1 -KeepKeycloak`. Les commandes suivantes utilisent un projet Kafka distinct sur `29093` et un dossier H2 propre à la recette. Le realm Keycloak local est conservé.

~~~powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
$env:TICKETFLOW_KAFKA_HOST_PORT = '29093'
$env:TICKETFLOW_KAFKA_BOOTSTRAP_SERVERS = 'localhost:29093'
docker compose -p ticketflow-suite-kafka -f infra/compose.kafka.yml up -d --wait
foreach ($topic in 'ticketflow.booking.confirmed.v1', 'ticketflow.booking.confirmed.v1.DLT') {
    docker compose -p ticketflow-suite-kafka -f infra/compose.kafka.yml exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic $topic --partitions 3 --replication-factor 1
}
.\scripts\Start-Demo.ps1 -SeedDemo -Notifications -TelegramDemo -DataDirectory '.local-data/rendu'
.\scripts\Test-DemoReadiness.ps1 -Assistant -Notifications -KafkaProject ticketflow-suite-kafka
& "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe" 'http://localhost:4200'
~~~

Si les JAR correspondent déjà au code courant, ajouter `-SkipBuild`. `-TelegramDemo` lance aussi l’assistant et MCP. Pour faire la présentation avec Ollama, appliquer les deux variables du [guide FR-015](ASSISTANT-PUBLIC.md) avant le démarrage. Sans configuration de modèle, l’assistant utilise les règles locales. Le fournisseur cloud nécessite ses propres paramètres et une validation distincte.

1. **Admin** crée et publie un atelier futur à Casablanca de deux places Standard à 60 MAD. Il ouvre **Voir la synthèse** pour montrer les deux places disponibles.
2. **Alice** active la confirmation dans **Notifications**, réserve une place depuis **Les événements**, puis clique sur **Simuler une réussite**. Elle consulte son billet et sa confirmation simulée. Si l’atelier débute dans les prochaines 24 h et que les rappels sont activés, le rappel peut aussi apparaître.
3. **Alice** utilise le robot rouge pour chercher l’atelier et ouvrir sa fiche. Dans **Mes réservations → Lier Telegram**, elle peut générer le code et démontrer la lecture via le [script du webhook local](TELEGRAM.md).
4. **Alice** annule la réservation. Le billet devient invalide et le remboursement est simulé. Dans la synthèse, **Admin** retrouve deux places disponibles, 60 MAD de ventes brutes, 60 MAD remboursés et 0 MAD net.

~~~powershell
.\scripts\Stop-Demo.ps1 -KeepKeycloak
docker compose -p ticketflow-suite-kafka -f infra/compose.kafka.yml stop kafka
~~~

Le lanceur conserve les bases, les volumes et les comptes. Les captures et journaux restent locaux.

## Démarrer sur Windows

Ouvrir **Docker Desktop** et attendre que le moteur Linux soit prêt. Le lanceur démarre lui-même Keycloak, les services Java et Angular. Le poste de démonstration utilise JDK 21.0.10, Maven 3.9.12 et Node 20.19.6. Maven est requis pour la reconstruction. Les dépendances Angular sont figées dans `frontend/package-lock.json`.

Ouvrir PowerShell et exécuter les commandes suivantes depuis la racine du projet. La commande Docker doit répondre `linux`.

~~~powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
docker info --format '{{.OSType}}'
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo
~~~

`-SkipBuild` réutilise les JAR présents dans `target`. Pour appliquer la mise à jour H2 2.6.260, reconstruire une première fois sans cette option. Si la démo utilise des données existantes, faire un arrêt complet puis conserver une copie du dossier de données avant le premier lancement avec la nouvelle version. Le script installe aussi les dépendances Angular si `frontend/node_modules` est absent.

~~~powershell
.\scripts\Start-Demo.ps1 -SeedDemo
~~~

Attendre **TicketFlow est prêt**, puis ouvrir [http://localhost:4200](http://localhost:4200). Utiliser le nom `localhost`, prévu par la configuration Keycloak pour les redirections.

`-SeedDemo` retrouve les trois événements de démonstration par clé unique persistante. Lors de l’adoption d’anciennes données, le code peut retrouver un événement par son nom. Un nouveau démarrage conserve les références, les dates déjà renseignées et les statuts. Pour le parcours de réservation, créer un atelier daté dans le futur, car les événements initiaux peuvent être passés.

Sur une copie du catalogue existant, deux démarrages d’Event Service avec l’initialisation activée ont conservé les trois clés, leurs références et le nombre total d’événements.

## Arrêter et dépanner

Garder Docker Desktop actif pendant l’arrêt.

~~~powershell
# Arrêt des seuls processus enregistrés par le lanceur, puis de Keycloak
.\scripts\Stop-Demo.ps1

# Garder Keycloak actif
.\scripts\Stop-Demo.ps1 -KeepKeycloak
~~~

Après arrêt ou redémarrage du PC, le catalogue, les réservations, le stock, les paiements et les billets restent dans `.local-data`. Les comptes et réglages Keycloak restent dans son volume Docker. L’échéance d’une réservation temporaire continue à s’appliquer pendant l’arrêt. La session navigateur peut expirer, auquel cas il faut se reconnecter.

- Si le message signale un **port occupé**, vérifier d’abord si TicketFlow est déjà prêt. Si le port appartient à une pile TicketFlow déjà lancée, utiliser le script d’arrêt avant de relancer. Pour un autre programme, identifier le processus et décider quelle application arrêter. Par exemple, pour Payment :

  ~~~powershell
  Get-NetTCPConnection -State Listen -LocalPort 8084 |
      Select-Object LocalAddress, LocalPort, OwningProcess,
          @{Name='Processus'; Expression={(Get-Process -Id $_.OwningProcess).ProcessName}}
  ~~~

- Si un **service ne démarre pas**, lire son journal dans `.local-run`. Après un démarrage partiel, utiliser `.\scripts\Stop-Demo.ps1 -KeepKeycloak` avant de réessayer. Pour un problème Keycloak, vérifier Docker Desktop et le port 8180. Pour un JAR absent, relancer sans `-SkipBuild`.

  ~~~powershell
  Get-Content .local-run/payment-service.log -Tail 50
  Get-Content .local-run/payment-service.err.log -Tail 50
  docker compose -f infra/compose.keycloak.yml logs --tail 50 keycloak
  ~~~

## Ordre et ports

| Ordre | Composant | Port | Vérification |
|---|---|---:|---|
| 1 | Keycloak Docker | 8180 | /realms/ticketflow/.well-known/openid-configuration |
| 2 | Config Server, profils native,demo | 8888 | /actuator/health |
| 3 | Eureka | 8761 | / |
| 4 | Customer Service | 8081 | /actuator/health |
| 5 | Event Service | 8082 | /actuator/health |
| 6 | Ticket Service | 8085 | /actuator/health |
| 7 | Booking Service | 8083 | /actuator/health |
| 8 | Payment Service, profil demo | 8084 | /actuator/health |
| 9 | Gateway | 8080 | /api/v1/events |
| 10 | Angular | 4200 | / |

Le lanceur attend chaque service. Eureka peut nécessiter quelques secondes supplémentaires pour annoncer les instances.

Une fois le message de fin affiché, ces commandes vérifient les services, la route du catalogue via la Gateway et l’interface Angular. Attendre HTTP 200 à chaque ligne et `healthy` pour Keycloak dans la sortie Docker.

~~~powershell
docker compose -f infra/compose.keycloak.yml ps
$urls = [ordered]@{
    Keycloak  = '8180/realms/ticketflow/.well-known/openid-configuration'
    Config    = '8888/actuator/health'
    Eureka    = '8761/'
    Customer  = '8081/actuator/health'
    Event     = '8082/actuator/health'
    Booking   = '8083/actuator/health'
    Payment   = '8084/actuator/health'
    Ticket    = '8085/actuator/health'
    Gateway   = '8080/actuator/health'
    Catalogue = '8080/api/v1/events'
    Angular   = '4200/'
}
$urls.GetEnumerator() | ForEach-Object {
    $response = Invoke-WebRequest -UseBasicParsing -TimeoutSec 12 -ErrorAction Stop -Uri ('http://localhost:' + $_.Value)
    '{0,-10} HTTP {1}' -f $_.Key, $response.StatusCode
}
~~~

## Comptes exclusivement locaux de démonstration

| Compte | Mot de passe fictif | Rôles |
|---|---|---|
| alice | AliceDemo-2026! | CUSTOMER |
| bob | BobDemo-2026! | CUSTOMER |
| catalogue-admin | CatalogueDemo-2026! | ADMIN, CUSTOMER |

Console Keycloak : http://localhost:8180/admin ; compte bootstrap admin-demo / AdminDemo-2026!, dans le realm master. Ce compte admin Keycloak est distinct de catalogue-admin.

Ces valeurs sont publiques, synthétiques et réservées au poste local. Elles ne doivent jamais être réutilisées en production. KC_BOOTSTRAP_ADMIN_USERNAME et KC_BOOTSTRAP_ADMIN_PASSWORD permettent de remplacer les identifiants bootstrap au premier lancement. Aucun secret réel n’est présent dans les fichiers livrés.

L’import du realm a lieu à la création initiale. Keycloak ignore un realm déjà existant lors d’un nouveau démarrage : modifier le JSON ne modifie pas automatiquement les comptes d’un volume déjà initialisé.

Sur un volume local existant, démarrer Keycloak puis appliquer les réglages reproductibles. Le script utilise le compte d’administration du conteneur local, vérifie les rôles par défaut et applique la mise à jour dans le realm en place. Le volume et les comptes sont conservés.

~~~powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
docker compose -f infra/compose.keycloak.yml up -d --wait
.\scripts\Update-DemoRealm.ps1
~~~

La sortie attendue indique `registrationAllowed=True`, `verifyEmail=False` et `passwordPolicy=length(12)`. Dans Angular, ouvrir **Connexion → Créer un compte**, ou utiliser le lien d’inscription dans le formulaire Keycloak. Le nouveau compte reçoit le rôle métier CUSTOMER. Customer Service initialise le profil par le sujet du JWT au retour dans l’application. Un retour ou une connexion répétée conserve la même date de création du profil. L’e-mail doit être unique. Aucun serveur d’envoi ou de capture d’e-mail n’est configuré pour cette démo.

Le fichier infra/keycloak/ticketflow-realm.json est importable et versionné. Pour exporter l’état effectif du realm local, arrêter Keycloak pendant l’export, puis le redémarrer :

~~~powershell
docker compose -f infra/compose.keycloak.yml stop keycloak
docker compose -f infra/compose.keycloak.yml run --rm --no-deps keycloak export --realm ticketflow --file /opt/keycloak/data/ticketflow-export.json
docker compose -f infra/compose.keycloak.yml cp keycloak:/opt/keycloak/data/ticketflow-export.json .local-run/ticketflow-export.json
docker compose -f infra/compose.keycloak.yml up -d --wait
~~~

Un export réel peut contenir des données de compte : conserver ce fichier dans .local-run, ignoré par Git.

## Configuration et compatibilité TP

Le Config Server par défaut utilise toujours la variable CONFIG_GIT_URI et le label main. Le dépôt externe ticketflow-config, voisin du projet mais hors de l’espace de travail autorisé, n’a pas été modifié.

Le profil explicite native,demo charge infra/config-local/ via le même Config Server et préserve les délais et paramètres Resilience4j du TP5. Le lanceur fournit un chemin absolu dans TICKETFLOW_CONFIG_DIR et TICKETFLOW_DATA_DIR. La configuration TP par défaut n’est pas remplacée silencieusement.

Pour intégrer ensuite ces changements au dépôt central Git, reprendre la configuration des services depuis infra/config-local, en conservant les réglages nécessaires aux TP et en adaptant les sources des secrets et des bases. Pour la Gateway, reprendre le bloc CORS et garder discovery.locator.enabled à false. Les routes métier explicites sont dans BusinessRoutes. Le dépôt externe n’est pas requis pour la démonstration locale.

| API v1 utilisée par Angular | Compatibilité TP | Autorisation |
|---|---|---|
| GET /api/v1/events?q=&page=0&size=12 | GET /api/events | Public |
| GET /api/v1/events/{id} | GET /api/events/{id} | Public |
| POST /api/v1/events | POST /api/events (brouillon avec nom seul) | ADMIN |
| GET, POST /api/v1/admin/events | Liste paginée avec brouillons, création d’un brouillon complet | ADMIN |
| GET, PUT /api/v1/admin/events/{id} | Fiche administrative, modification d’un brouillon | ADMIN |
| POST /api/v1/admin/events/{id}/publish | Publication d’un brouillon complet | ADMIN |
| POST /api/v1/admin/events/{id}/unpublish | Retour au brouillon | ADMIN |
| POST /api/v1/admin/events/{id}/close | Fermeture définitive | ADMIN |
| POST /api/v1/bookings | POST /api/bookings | CUSTOMER |
| GET /api/v1/me/bookings | GET /api/bookings, GET /api/v1/bookings | CUSTOMER, réservations propres |
| GET /api/v1/bookings/{id} | GET /api/bookings/{id} | CUSTOMER, propriétaire |
| PUT /api/v1/bookings/{id}/cancellation | Annulation idempotente, selon la politique locale | CUSTOMER, propriétaire |
| GET, PUT /api/v1/me/profile | Consultation et initialisation du profil par sujet | CUSTOMER |
| POST /api/v1/payments/{bookingId}/simulate | Profils de démonstration ou de test | CUSTOMER, propriétaire |
| GET /api/v1/payments/{bookingId}, /api/v1/payments/attempts/{id} | Historique et détail du paiement | CUSTOMER, propriétaire |
| GET /api/v1/me/tickets, /api/v1/me/tickets/{code} | Liste et état des billets | CUSTOMER, propriétaire |
| /api/customers/** | Routes CRUD inchangées | ADMIN |

La création reçoit eventId, tierId et quantity, avec un en-tête Idempotency-Key au format UUID. La réponse expose le statut, le total et l’échéance. Les routes historiques respectent le même contrat de création.

Le contrat versionné de cette étape est disponible dans [openapi.json](openapi.json).

Une migration locale renseigne le statut publié sur les événements présents avant l’ajout de la colonne de statut. Toute création administrative reçoit le statut brouillon. Pour modifier un événement publié, dépubliez-le, enregistrez les corrections, puis republiez-le. Les actions administratives sont journalisées avec le sujet Keycloak, l’action et l’identifiant de l’événement.

Après dépublication, une fiche publique ou une nouvelle tentative de réservation renvoie HTTP 404. Les blocages déjà accordés gardent leur échéance, y compris lorsque Booking récupère leur résultat après une panne. La modification du brouillon reste bloquée tant que l’événement possède des places temporairement retenues ou vendues.

La liste des événements publiés suit l’ordre de création, du plus récent au plus ancien, y compris avec une recherche. Le backend applique ce tri avant la pagination, à partir des identifiants attribués à la création. La date de l’événement n’intervient pas dans l’ordre. Les pages commencent à zéro, leur taille est comprise entre 1 et 100 et la recherche est limitée à 100 caractères. Les erreurs utilisent 400, 401, 403, 404 et 503, plus 502 pour une réponse Event Service incohérente. Angular traduit ces statuts en messages français.

La consultation TP de toutes les réservations devient volontairement une consultation des seules réservations du compte. Aucun endpoint global d’administration des réservations n’a été ajouté.

## Vérifications reproductibles

~~~powershell
mvn.cmd -B -ntp '-Dmaven.jar.forceCreation=true' verify
Push-Location frontend
npm.cmd run build
# Avec la pile démarrée et les événements DÉMO présents
npm.cmd run test:e2e
Pop-Location
~~~

Les tests Maven sont autonomes : configuration externe et clients Eureka désactivés pour les tests métier, H2 en mémoire. BookingSecurityTests signe de vrais JWT avec une clé RSA de test et publie une JWKS locale : les protections ne sont pas testées uniquement avec des utilisateurs simulés. BookingResilienceTests utilise les vrais beans OpenFeign et Resilience4j vers une dépendance HTTP contrôlée.

Les tests Playwright utilisent Microsoft Edge, les vraies pages Keycloak et des sessions distinctes pour l’administrateur, Alice et Bob. Le scénario d’administration crée un événement DÉMO et laisse le brouillon dépublié et la réservation dans la base locale. Les rapports et captures figurent dans frontend/playwright-report/ et frontend/test-results/, ignorés par Git.

Voir [les résultats effectivement exécutés](VALIDATION.md).

## Présentation de trois minutes

1. Dans Edge, connecter `catalogue-admin`. Ouvrir **Administration → Nouvel événement**. Créer « Atelier photo — présentation », avec une description, une date et une heure futures, le lieu « Salle Horizon », la catégorie « Atelier » et une capacité de 2. Saisir un tarif **Standard** à **60 MAD**, 2 places et une limite de 2 par commande. Enregistrer le brouillon, puis cliquer sur **Publier**.
2. Dans une fenêtre Edge InPrivate, connecter `alice`. Rechercher l’atelier, ouvrir la fiche et choisir deux places Standard. Cliquer sur **Réserver**, puis **Confirmer la réservation**. Dans **Mes réservations**, montrer les places bloquées, le total de **120 MAD** et l’échéance, fixée à dix minutes par défaut.
3. Ouvrir **Paiement · Simulation** et cliquer sur **Simuler une réussite**. Quand **Réservation confirmée** apparaît, ouvrir **Voir les billets**. Montrer les deux codes distincts et actualiser pour vérifier qu’ils restent identiques. Le [scénario Alice/Bob](PAIEMENT-BILLETS.md#recette-dans-edge) détaille les vérifications facultatives de refus, d’expiration et d’isolation.

## Politique d’annulation de démonstration

Cette politique est une hypothèse à faire valider. Le cahier des charges demande des règles configurées. Sur la pile Windows, `ticketflow.cancellation.enabled=true` active les demandes dans Booking. Event applique `ticketflow.cancellation.cutoff-before-start=PT0S`, soit une annulation autorisée jusqu’avant le début de l’événement. Configurer par exemple `PT15M` dans `infra/config-local/event-service.yml` pour avancer cette limite de quinze minutes, puis redémarrer Event.

1. Dans **Mes réservations**, annuler une réservation temporaire non payée. Lire les conséquences et valider dans la boîte de confirmation. Voir la réservation annulée et les places redevenues disponibles.
2. Réserver de nouveau, simuler une réussite et ouvrir les billets. Revenir dans **Mes réservations** et annuler la réservation entière. Observer l’état **Annulation en cours**, puis **Réservation annulée** et le montant du remboursement simulé. Les anciens codes restent consultables avec le statut **Billet invalidé**.
3. Pour la reprise, interrompre Ticket Service avant une annulation de vente avec `.\scripts\Set-DemoTicketService.ps1 -Action Stop`, puis le remettre en service avec l’action `Start`. La réservation et le blocage de stock restent en cours jusqu’à la reprise. Un rejeu conserve le résultat et le même montant.

L’API d’annulation agit uniquement sur les réservations du compte. La décision de délai est prise par Event à la réception de la demande. Une confirmation de paiement en cours doit d’abord être rapprochée. Une annulation autorisée reprend même si l’heure de début est ensuite dépassée. La libération d’une vente suit l’invalidation des billets et l’enregistrement du remboursement dans Payment. Le remboursement intégral est simulé dans les profils autorisés de Payment. Le bouton **Annuler la tentative** sur la page de simulation agit sur le paiement, tandis que **Annuler la réservation** change la commande elle-même.

## Limites de cette étape

- Customer, Event, Booking, Payment et Ticket utilisent des bases H2 séparées sur disque avec migrations versionnées. Le profil Windows écrit les transactions sans temporisation H2 (`WRITE_DELAY=0`). Le déploiement PostgreSQL complet reste à qualifier.
- Le paiement et le remboursement sont simulés. La vérification d’e-mail, la fermeture de compte et les rappels d’un prestataire réel restent à réaliser.
- Après déconnexion, un ancien JWT copié peut rester valide jusqu’à son expiration courte de 5 minutes. Le navigateur supprime ses jetons et termine la session Keycloak ; la révocation immédiate côté API demanderait un mécanisme supplémentaire.
- Pas de limitation de débit ni d’audit complet de production. Les diagnostics Gateway ne sont pas exposés publiquement.
- Keycloak et le broker Kafka dédié utilisent chacun Docker Compose. Les services Java et Angular tournent sur Windows. Avec les notifications activées, la recette couvre les confirmations, rappels et alertes de changement en mode simulé.

Références : [Keycloak JS](https://www.keycloak.org/securing-apps/javascript-adapter), [import/export du realm](https://www.keycloak.org/server/importExport), [compatibilité Angular](https://angular.dev/reference/versions), [JWT Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).

## Ouvrir la synthèse d’un événement

Dans Brave, connectez-vous avec `catalogue-admin`, puis ouvrez **Administration → Voir la synthèse** sur la ligne de l’événement. L’adresse directe est `http://localhost:4200/administration/<id>/synthese`. Le bouton **Actualiser** recalcule la synthèse côté serveur.

Le rôle `EVENT_MANAGER` donne un accès en lecture à **Gestion des événements**. Pour un compte existant de démonstration, ouvrez PowerShell à la racine du dépôt et attribuez-lui ce rôle par un choix explicite.

~~~powershell
.\scripts\Update-DemoRealm.ps1 -ManagerUsername 'identifiant-du-compte'
~~~

Le script affiche le `ManagerSubject` du compte. Dans la synthèse de l’événement, l’administrateur saisit cet identifiant sous **Périmètre de gestion** puis clique sur **Enregistrer l’affectation**. Chaque événement peut avoir un gestionnaire affecté. Après une modification du rôle Keycloak, reconnectez le gestionnaire. Le rôle seul ne donne accès à aucun événement. Un lien direct hors périmètre reçoit HTTP 404. Les clients sans ce rôle reçoivent HTTP 403.

Pour la recette, créez un événement futur de deux places **Standard** à **60 MAD**. La synthèse initiale indique deux places disponibles et des ventes à zéro. Réservez une place avec un compte client, simulez un paiement réussi, puis annulez la réservation. Après le statut **Réservation annulée**, actualisez la synthèse. Elle affiche deux places disponibles, une réservation annulée, **60 MAD** de ventes brutes, **60 MAD** de remboursements et **0 MAD** net.

Les places disponibles suivent les catégories effectivement ouvertes à la vente. Les places bloquées comptent les retenues non expirées et les places confirmées comptent les ventes dont le stock n’a pas encore été libéré. Les remboursements proviennent du registre Payment et restent visibles avec les ventes brutes correspondantes. L’heure affichée sert de référence au calcul. Les lectures sont réalisées auprès de services distincts et peuvent refléter un paiement ou une annulation en cours. Si une source requise est indisponible, l’API renvoie HTTP 503.
