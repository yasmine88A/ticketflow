# FR-014 · Confirmation Kafka et notification simulée

## Rappels, alertes et canaux

Dans **Notifications**, chaque compte peut choisir les confirmations, rappels et changements importants pour TicketFlow et/ou l’e-mail. Toutes les options sont désactivées par défaut. Les e-mails du mode démo apparaissent uniquement dans l’historique.

Le rappel standard concerne les réservations confirmées dans les 24 heures précédant le début d’un événement publié. Le délai se règle avec `ticketflow.notification.reminder-lead`. L’alerte porte sur le retrait, la fermeture, la republication ou une date ou un lieu modifié. Notification Service compare l’état avec son dernier relevé, initialisé depuis les informations confirmées de Booking. Il relit le périmètre via les API internes protégées d’Event et de Booking. Un aller-retour entièrement compris entre deux relevés peut passer inaperçu.

Chaque combinaison réservation, changement ou horaire, type et canal a une clé unique. La préférence est relue avant l’envoi. Une annulation empêche les rappels encore en attente. Une panne entraîne au plus trois tentatives et ne modifie aucune réservation. En local, le fichier `notification-channel.offline` du dossier de données permet de provoquer la panne. Le lancement `-Notifications` active toujours le profil `demo`.

Pour un déploiement réel séparé, Notification Service peut tourner avec `notifications-live`. Configurer `TICKETFLOW_EMAIL_DELIVERY_URL` sur un relais HTTPS qui accepte un POST JSON `{to, subject, text}` et honore `Idempotency-Key`. Fournir `TICKETFLOW_EMAIL_DELIVERY_TOKEN` au processus Notification uniquement. L’adresse provient d’un jeton authentifié avec `email_verified=true` lors de l’enregistrement des préférences. Le canal ne contacte pas le relais en profil `demo`, même si l’URL est configurée.

## Recette des nouveaux canaux

Le laboratoire de la suite peut isoler son broker de celui de la recette historique. Dans PowerShell, depuis la racine, avec Docker Desktop ouvert :

```powershell
$env:TICKETFLOW_KAFKA_HOST_PORT = '29093'
$env:TICKETFLOW_KAFKA_BOOTSTRAP_SERVERS = 'localhost:29093'
docker compose -p ticketflow-suite-kafka -f infra/compose.kafka.yml up -d --wait
foreach ($topic in 'ticketflow.booking.confirmed.v1', 'ticketflow.booking.confirmed.v1.DLT') {
    docker compose -p ticketflow-suite-kafka -f infra/compose.kafka.yml exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic $topic --partitions 3 --replication-factor 1
}
.\scripts\Start-Demo.ps1 -SeedDemo -Assistant -Notifications -DataDirectory '.local-data/fr015-filters-lab'
```

Dans Brave, connectez Alice, activez **Rappel · Dans TicketFlow** et **Changement important · E-mail** dans **Notifications**, puis confirmez une réservation pour un événement publié qui commence dans moins de 24 h. Actualisez l’historique pour voir le rappel unique. Dépubliez ensuite cet événement avec `catalogue-admin`, puis revenez sur Alice pour observer l’e-mail simulé. Si le marqueur de panne est présent à la republication, l’historique indique l’échec au terme des trois tentatives. La recette automatisée retire ce marqueur après son passage.

Booking insère `BookingConfirmed` dans `booking_confirmation_outbox` au sein de la transaction qui confirme la réservation. Un relais indépendant attend l’accusé du broker avant de marquer la publication. Si Kafka est arrêté, les confirmations et paiements continuent. Une interruption après l’accusé peut provoquer un rejeu portant le même identifiant. Les confirmations antérieures à la migration restent historiques.

Le topic `ticketflow.booking.confirmed.v1` reçoit une clé Kafka égale à la référence de réservation. L’enveloppe JSON contient `id`, `type` (`BookingConfirmed`), `schemaVersion` (1), `occurredAt` (UTC), `aggregateId`, `correlationId` et `payload.eventId`. Aucun nom, e-mail ou jeton n’est publié.

Notification Service persiste le message avant de valider son offset Kafka. L’identifiant du message et la référence de réservation sont uniques dans sa base. Le service résout le propriétaire via une route interne de Booking, avec une identité dédiée. Les routes Gateway `GET /api/v1/me/notifications` et `GET|PUT /api/v1/me/notification-preferences` utilisent le sujet du jeton client vérifié. La préférence reçoit et renvoie `{"confirmationsEnabled": true}`. L’historique retourne les 50 dernières entrées du client avec `bookingId`, `status`, `attempts` et `updatedAt`.

La réception est désactivée tant que le client ne l’a pas activée. Le traitement démo vérifie la préférence à chaque tentative. Il termine en `SIMULATED`, en `SKIPPED` si la préférence est désactivée, ou en `FAILED` après trois échecs, avec des délais de deux puis quatre secondes. Les tentatives et l’échéance sont persistées. L’historique expose `PENDING` lorsque le propriétaire est déjà connu. Aucune tentative n’émet de message externe ou n’écrit dans Booking ou Payment. Les messages Kafka non traitables sont isolés dans `ticketflow.booking.confirmed.v1.DLT`. Aucun rejeu automatique depuis ce topic n’est fourni.

## Démo Windows dans Brave

Ouvrir Docker Desktop, attendre que le moteur soit prêt, puis exécuter depuis la racine du dépôt. Si TicketFlow tourne déjà, utiliser d’abord `Stop-Demo.ps1 -KeepKeycloak` pour libérer ses propres ports. Garder le même dossier de données et le même volume Kafka lors des redémarrages de cette démo.

```powershell
Set-Location C:\Users\user\IdeaProjects\ticketflow
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml up -d --wait
$topics = 'ticketflow.booking.confirmed.v1', 'ticketflow.booking.confirmed.v1.DLT'
foreach ($topic in $topics) {
    docker compose -p ticketflow-kafka -f infra/compose.kafka.yml exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic $topic --partitions 3 --replication-factor 1
}
.\scripts\Start-Demo.ps1 -SeedDemo -Notifications -DataDirectory '.local-data/fr014-lab'
```

Au redémarrage, ajouter `-SkipBuild` si les JAR et les dépendances Angular correspondent à la version locale. Cette pile de recette conserve ses propres bases H2 et réutilise l’instance Keycloak locale. Le broker hôte écoute sur `localhost:29092` et les commandes dans son conteneur utilisent `kafka:9092`. Les journaux sont enregistrés dans `.local-run`. Vérifier la pile et ouvrir Brave.

```powershell
(Invoke-RestMethod http://localhost:8086/actuator/health).status
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml ps
& "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe" 'http://localhost:4200'
```

Se connecter avec le compte local Alice. Ouvrir **Notifications**, cocher la réception des confirmations et enregistrer. Dans **Les événements**, choisir un événement futur avec une place disponible, réserver, puis cliquer sur **Simuler une réussite** dans le paiement. Revenir dans **Notifications** et cliquer sur **Actualiser**. La référence de réservation apparaît avec **Confirmation simulée**. Décocher la préférence avant un nouvel achat pour observer son effet.

Pour reproduire la reprise, arrêter Kafka seul, confirmer une nouvelle réservation dans Brave, relancer Kafka et comparer la référence dans le topic et l’historique. Le lecteur Kafka se termine par un délai d’attente après les derniers messages.

```powershell
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml stop kafka
# Dans Brave, confirmer une nouvelle réservation avant de relancer Kafka.
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml up -d --wait kafka
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic ticketflow.booking.confirmed.v1 --from-beginning --property print.key=true --timeout-ms 8500
```

## Recette automatisée

La recette Brave sans fenêtre crée des événements et des réservations de test dans `.local-data/fr014-lab`. Le scénario du canal pose et retire le marqueur `notification-channel.offline` dans ce dossier. Réserver ce broker et ce dossier pour la recette afin que l’arrêt du broker et le marqueur ne touchent aucune autre démo.

```powershell
$env:TICKETFLOW_E2E_BROWSER_PATH = "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe"
$env:TICKETFLOW_NOTIFICATION_OUTAGE_FILE = Join-Path $PWD '.local-data\fr014-lab\notification-channel.offline'
Push-Location frontend
npm.cmd run test:e2e -- --grep FR014 --workers=1
Pop-Location
```

Arrêt en conservant les bases H2 et le volume du broker.

```powershell
.\scripts\Stop-Demo.ps1 -KeepKeycloak
docker compose -p ticketflow-kafka -f infra/compose.kafka.yml stop kafka
```

Voir les résultats observés dans [VALIDATION.md](VALIDATION.md#fr-014--confirmation-et-notifications).
