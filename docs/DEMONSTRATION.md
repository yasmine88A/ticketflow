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

Prérequis : JDK 21, Maven 3.9+, Node 20.19+ compatible Angular 21, Docker Desktop avec moteur Linux démarré, ports ci-dessous libres. Les versions npm exactes sont figées dans frontend/package-lock.json.

Depuis PowerShell :

~~~powershell
Set-Location C:\Users\user\IdeaProjects\ticketflow
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# Première installation
Push-Location frontend
npm.cmd ci --no-fund --no-audit
Pop-Location

# Vérifie, construit et démarre la pile ; crée explicitement les événements DÉMO.
.\scripts\Start-Demo.ps1 -SeedDemo

# Démarrages suivants, après une vérification et un build réussis
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo
~~~

Ouvrir **http://localhost:4200** avec le nom localhost, sans le remplacer par 127.0.0.1. Les URI OIDC sont volontairement limitées à localhost:4200.

L’option -SeedDemo ajoute trois événements publiés lors de l’initialisation du catalogue. Event Service les identifie ensuite par une clé de démonstration persistante. Ils gardent leurs modifications et leur statut après un redémarrage.

~~~powershell
# Arrêt des seuls processus enregistrés par le lanceur, puis de Keycloak
.\scripts\Stop-Demo.ps1

# Garder Keycloak actif
.\scripts\Stop-Demo.ps1 -KeepKeycloak
~~~

Le script d’arrêt conserve les données et vérifie les commandes des processus avant de les arrêter. Si le lancement échoue à mi-parcours, consulter .local-run/*.log puis lancer Stop-Demo avant de recommencer. Ne pas lancer une deuxième pile sur les mêmes ports.

Pour appliquer la correction du paiement sur une pile déjà démarrée, l’arrêter avec `Stop-Demo.ps1 -KeepKeycloak`, puis relancer `Start-Demo.ps1 -SeedDemo` pour reconstruire les exécutables avec H2 2.5.250. Actualiser l’onglet après le redémarrage. Keycloak conserve sa session tant qu’elle est valide.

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

1. **0:00–0:55.** Dans Edge, connecter catalogue-admin, puis ouvrir Administration et Nouvel événement. Saisir « Atelier photo démo », « Initiation au portrait », une date future, « Salle Horizon », « Atelier », et une capacité de 30 personnes. Ajouter un tarif Standard à 120 MAD, 30 places, limite de 2, puis enregistrer le brouillon.
2. **0:55–1:20.** Ouvrir Modifier et changer le lieu en « Grande Salle Horizon ». Enregistrer, puis cliquer sur Publier dans la liste.
3. **1:20–2:05.** Dans une fenêtre InPrivate, connecter Alice. Chercher « Atelier photo démo », ouvrir la fiche, cliquer sur Réserver et confirmer. Repérer la réservation dans Mes réservations.
4. **2:05–2:45.** Revenir à la fenêtre de l’administrateur, cliquer sur Dépublier et confirmer. Dans la fenêtre d’Alice, actualiser le catalogue et chercher le nom. Ouvrir ensuite Mes réservations pour retrouver la référence enregistrée.
5. Dans la fenêtre d’Alice, ouvrir **Paiement · Simulation**, simuler une réussite et lire le billet. Ouvrir ensuite http://localhost:4200/administration pour montrer le refus. Le [scénario Alice/Bob](PAIEMENT-BILLETS.md#recette-dans-edge) détaille la reprise et l’isolation.

## Limites de cette étape

- Event, Booking, Payment et Ticket utilisent des bases H2 séparées sur disque avec migrations versionnées. Le déploiement PostgreSQL complet et les migrations Customer restent à qualifier.
- Le paiement est simulé. L’annulation de la réservation, le remboursement et les rappels d’un prestataire réel restent à réaliser.
- Après déconnexion, un ancien JWT copié peut rester valide jusqu’à son expiration courte de 5 minutes. Le navigateur supprime ses jetons et termine la session Keycloak ; la révocation immédiate côté API demanderait un mécanisme supplémentaire.
- Pas de limitation de débit ni d’audit complet de production. Les diagnostics Gateway ne sont pas exposés publiquement.
- Compose est livré pour Keycloak. Java et Angular tournent sur Windows. L’intégration métier Kafka est une étape distincte.

Références : [Keycloak JS](https://www.keycloak.org/securing-apps/javascript-adapter), [import/export du realm](https://www.keycloak.org/server/importExport), [compatibilité Angular](https://angular.dev/reference/versions), [JWT Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
