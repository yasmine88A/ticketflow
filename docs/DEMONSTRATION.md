# TicketFlow — démonstration locale

Cette branche part du TP5 (e57523b). Elle relie le catalogue, l’administration, les réservations temporaires et le paiement simulé à la consultation de billets dans Angular.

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

Le catalogue affiche les informations de l’événement, son tarif de départ et la disponibilité. Les événements historiques gardent leur visibilité et leur identifiant. Une fiche historique sans tarifs configurés reste visible avec réservation indisponible.

## Démarrer sur Windows

Ouvrir **Docker Desktop** et attendre que le moteur Linux soit prêt. Le lanceur démarre lui-même Keycloak, les services Java et Angular. Le poste de démonstration utilise JDK 21.0.10, Maven 3.9.12 et Node 20.19.6. Maven est requis pour la reconstruction. Les dépendances Angular sont figées dans `frontend/package-lock.json`.

Ouvrir PowerShell et exécuter les commandes suivantes depuis la racine du projet. La commande Docker doit répondre `linux`.

~~~powershell
Set-Location -LiteralPath 'C:\Users\user\IdeaProjects\ticketflow'
docker info --format '{{.OSType}}'
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo
~~~

`-SkipBuild` réutilise les JAR présents dans `target`. Sur le poste préparé, ils incluent Payment, Ticket et la correction H2 2.5.250. Si un JAR manque, si les services ont changé ou si la pile tourne avec d’anciens exécutables, arrêter la pile si nécessaire puis reconstruire avec la commande suivante. Le script installe aussi les dépendances Angular si `frontend/node_modules` est absent.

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
| POST /api/v1/payments/{bookingId}/simulate | Profils de démonstration ou de test | CUSTOMER, propriétaire |
| GET /api/v1/payments/{bookingId}, /api/v1/payments/attempts/{id} | Historique et détail du paiement | CUSTOMER, propriétaire |
| GET /api/v1/me/tickets, /api/v1/me/tickets/{code} | Liste et état des billets | CUSTOMER, propriétaire |
| /api/customers/** | Routes CRUD inchangées | ADMIN |

La création reçoit eventId, tierId et quantity, avec un en-tête Idempotency-Key au format UUID. La réponse expose le statut, le total et l’échéance. Les routes historiques respectent le même contrat de création.

Le contrat versionné de cette étape est disponible dans [openapi.json](openapi.json).

Une migration locale renseigne le statut publié sur les événements présents avant l’ajout de la colonne de statut. Toute création administrative reçoit le statut brouillon. Pour modifier un événement publié, dépubliez-le, enregistrez les corrections, puis republiez-le. Les actions administratives sont journalisées avec le sujet Keycloak, l’action et l’identifiant de l’événement.

Après dépublication, une fiche publique ou une nouvelle tentative de réservation renvoie HTTP 404. Les blocages déjà accordés gardent leur échéance, y compris lorsque Booking récupère leur résultat après une panne. La modification du brouillon reste bloquée tant que l’événement possède des places temporairement retenues ou vendues.

La liste des événements renvoie un tableau, avec page à partir de zéro, taille entre 1 et 100, tri fixe par ID et recherche limitée à 100 caractères. Les erreurs utilisent 400, 401, 403, 404 et 503, plus 502 pour une réponse Event Service incohérente. Angular traduit ces statuts en messages français.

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

## Limites de cette étape

- Event, Booking, Payment et Ticket utilisent des bases H2 séparées sur disque avec migrations versionnées. Le déploiement PostgreSQL complet et les migrations Customer restent à qualifier.
- Le paiement est simulé. L’annulation de la réservation, le remboursement et les rappels d’un prestataire réel restent à réaliser.
- Après déconnexion, un ancien JWT copié peut rester valide jusqu’à son expiration courte de 5 minutes. Le navigateur supprime ses jetons et termine la session Keycloak ; la révocation immédiate côté API demanderait un mécanisme supplémentaire.
- Pas de limitation de débit ni d’audit complet de production. Les diagnostics Gateway ne sont pas exposés publiquement.
- Compose est livré pour Keycloak. Java et Angular tournent sur Windows. L’intégration métier Kafka est une étape distincte.

Références : [Keycloak JS](https://www.keycloak.org/securing-apps/javascript-adapter), [import/export du realm](https://www.keycloak.org/server/importExport), [compatibilité Angular](https://angular.dev/reference/versions), [JWT Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
