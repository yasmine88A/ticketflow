# Réservations temporaires et inventaire

Event Service possède les catégories, les limites, les prix et la capacité. Booking Service possède le sujet du client, la clé de la demande, l’identifiant de réservation et le résultat. Chaque base est écrite uniquement par son service.

## Réservation et reprise

1. Angular lit la disponibilité publiée et envoie événement, catégorie et quantité à Booking avec un en-tête Idempotency-Key UUID. Le serveur associe cette clé au sujet du JWT. L’UI conserve la clé et le contenu de la demande incertaine dans le stockage de session de l’onglet pour permettre le rejeu. Les jetons d’identité restent en mémoire.
2. Booking persiste une demande PENDING et un UUID d’opération interne avant l’appel OpenFeign. Un index unique empêche la création simultanée de deux demandes pour le même compte et la même clé. Une même clé avec une autre quantité ou catégorie donne HTTP 409.
3. Event reçoit la demande sur son API interne, protégée par un secret de service et absente des routes Gateway. Il verrouille la ligne de l’événement en base, retrouve une éventuelle décision antérieure pour cet UUID, puis vérifie publication, date, catégorie, limite et disponibilité. Le prix et le total sont calculés côté Event et copiés dans Booking lors du rapprochement.
4. Un résultat perdu ou une panne intermédiaire laisse la demande PENDING et renvoie HTTP 202 lorsque Booking est joignable. La tâche de reprise et le rejeu utilisent le même UUID. Un HTTP 201 signifie que le blocage a été enregistré. Un HTTP 200 lors du rejeu restitue la même réservation. Une défaillance de Booking avant sa réponse peut être rejouée avec la même clé.
5. Event calcule le stock libre à partir des blocages actifs. Un blocage cesse d’être actif à expiresAt. Aucune tâche n’incrémente un compteur à la restitution. Le même blocage ne peut donc pas libérer des places deux fois. Booking affiche EXPIRED après cette échéance et renvoie HTTP 410 sur un rejeu de création expiré.

Une demande en attente ne peut créer un nouveau blocage après son échéance initiale. Si Event avait déjà bloqué des places avant la panne, sa décision durable permet de reconstituer la réservation, éventuellement déjà expirée. Les deux écritures sont indépendantes. La récupération peut attendre qu’Event soit de nouveau joignable.

## Règles de cette étape

- Une demande porte sur une catégorie. Le tarif de départ affiché correspond au prix minimal des catégories renseignées. Chaque catégorie fixe ses places et sa limite par commande. La somme des places par catégorie est bornée par la capacité de l’événement.
- Les réservations ferment au début de l’événement. Un blocage ne dépasse ni cette date ni la durée configurée (10 minutes par défaut).
- Dépublication et fermeture prennent le même verrou qu’une allocation. Elles interdisent les nouvelles allocations tout en conservant les blocages actifs et les réservations historiques. Une fermeture est définitive à cette étape.
- Un brouillon ne peut être modifié tant qu’un blocage de cet événement reste actif. Après expiration, le prix et le libellé conservés dans les anciennes réservations ne changent pas.
- Les lignes historiques sans catégorie ni échéance restent historiques. Elles ne décomptent pas un stock fictif. Un ancien événement public sans catégorie tarifaire est visible avec réservation indisponible jusqu’à configuration de ses tarifs.
- Les clients ne font que créer ou lire leurs demandes. Paiement, confirmation définitive, billets, annulation et remboursement relèvent des étapes suivantes.

## Persistance et lancement

Flyway gère les migrations V1 et V2 des deux services. V1 adopte la structure existante. V2 ajoute les données d’inventaire et de réservation temporaire. Hibernate valide ensuite les schémas. Le profil Windows utilise les bases H2 sur disque existantes. Les migrations et les tests ciblés passent aussi sur deux bases PostgreSQL 16 séparées. La restauration d’une sauvegarde reste à qualifier avant le déploiement.

Le lanceur charge un secret de service depuis TICKETFLOW_INVENTORY_TOKEN ou le génère dans .local-data/inventory-token. Les deux services doivent utiliser la même valeur. Le profil de production devra gérer ce secret et sécuriser le transport. Les répertoires .local-data et .local-run contiennent des données locales et sont exclus de Git.

Pour une démo d’expiration rapide, recommencer sur la même base après arrêt de la pile :

~~~powershell
.\scripts\Stop-Demo.ps1 -KeepKeycloak
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo -HoldDuration PT60S
~~~

## Démo Admin, Alice et Bob

1. Avec catalogue-admin, créer « Dernière place démo », choisir une date future, une capacité de 1 et un tarif Standard de 120 MAD avec 1 place et une limite de 1. Publier.
2. Avec Alice, ouvrir l’événement, choisir Standard et une place, vérifier le total, puis confirmer. Relever la référence et l’échéance dans Mes réservations.
3. Avec Bob dans un autre profil de navigateur, actualiser la fiche et observer Complet. Bob ne voit pas la réservation d’Alice. Après l’échéance, actualiser la fiche et réserver la place rendue disponible.
4. Dépublier l’événement pendant le blocage de Bob. La fiche disparaît et sa réservation reste visible. Attendre l’échéance pour modifier le brouillon. En démo, le test automatisé arrête et redémarre aussi Event et Booking pendant une demande PENDING.

Comptes et démarrage Windows détaillés dans [DEMONSTRATION.md](DEMONSTRATION.md). Les parcours publics et les erreurs sont décrits dans [OpenAPI](openapi.json).
