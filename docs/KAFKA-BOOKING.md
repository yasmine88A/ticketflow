# FR-014 · Confirmation Kafka et notification simulée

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
