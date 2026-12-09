# TP6 · Kafka en ligne de commande

Le TP utilise les outils de l’image `apache/kafka:4.0.0` sur un broker KRaft unique. Les événements et le groupe `notification-service` sont des données d’exercice. Les applications Spring de TicketFlow ne sont pas nécessaires.

## Lancer sous Windows

Ouvrir Docker Desktop en mode Linux, puis exécuter ce bloc depuis la racine du dépôt. La recette attend un broker de TP sans ses topics d’exercice, puis lance les consommateurs en parallèle. Les commandes et données de chaque étape se trouvent dans [recette.sh](recette.sh).

~~~powershell
$tp6 = 'travaux-pratiques/tp6/compose.yml'
docker compose -f $tp6 up -d --wait
docker compose -f $tp6 cp travaux-pratiques/tp6/recette.sh kafka:/tmp/tp6-recette.sh
docker compose -f $tp6 exec -T kafka sh /tmp/tp6-recette.sh
~~~

Exécuter la vérification réseau et la comparaison des offsets après `stop` / `start`. Le commutateur `-Nettoyer` supprime les quatre topics synthétiques de ce seul TP après les observations. Le script arrête ensuite le broker et garde son volume. Sans ce commutateur, il garde aussi les topics et messages.

~~~powershell
.\travaux-pratiques\tp6\Verifier-Labo.ps1 -Nettoyer
~~~

Pour vérifier aussi le protocole Kafka depuis Windows avant d’arrêter le broker, le CLI Java de l’image peut être copié dans le dossier temporaire de Windows. Cette vérification complémentaire utilise le JDK du poste.

~~~powershell
$client = New-Item -ItemType Directory -Path (Join-Path $env:TEMP ('tp6-client-' + [guid]::NewGuid()))
docker compose -f $tp6 cp kafka:/opt/kafka/libs $client.FullName
java.exe -cp (Join-Path $client.FullName 'libs\*') org.apache.kafka.tools.TopicCommand --bootstrap-server localhost:19092 --list
~~~

## Objectifs et commandes

Dans PowerShell, cette fonction donne accès au CLI du broker du TP. Chaque appel passe directement ses arguments au client Kafka.

~~~powershell
$tp6 = 'travaux-pratiques/tp6/compose.yml'
function Kafka6($outil) {
    docker compose -f $tp6 exec -T kafka "/opt/kafka/bin/kafka-$outil.sh" --bootstrap-server kafka:9092 @args
}
$topic = 'ticketflow.payment.succeeded'
Kafka6 topics --describe --topic $topic
Kafka6 get-offsets --topic $topic
Kafka6 consumer-groups --describe --group notification-service --members --verbose
Kafka6 configs --entity-type topics --entity-name $topic --describe --all
~~~

| Exercice | Objectif et manipulations |
|---|---|
| 1. Topics | Créer les trois topics avec `topics --create`, puis vérifier avec `--list` et `--describe`. Demander trois répliques sur un seul broker et constater le refus. |
| 2. Production | Envoyer trois lignes avec `console-producer`. En consommer trois avec `--from-beginning`, relire et démarrer un nouveau lecteur en `latest` sans produire à nouveau. |
| 3. Clés et offsets | Envoyer les huit messages avec `parse.key=true` et `key.separator=:`. Afficher partition, offset et clé. Comparer `get-offsets` avec `--time -2`, puis lire deux messages à partir de l’offset 1 dans une partition assez remplie. |
| 4. Groupes | Lancer deux lecteurs réels, observer `--members --verbose`, en arrêter un, puis deux. Provoquer un lag de cinq, vérifier la reprise, relire avec `analytics`, simuler puis appliquer un retour au début et comparer les attributions de quatre lecteurs. |
| 5. Rétention | Modifier la configuration avec `configs --add-config retention.ms=60000`, puis retirer la surcharge. Créer le topic compacté et relire les trois états de la même réservation. |
| 6. Réseau | Utiliser un conteneur jetable sur `ticketflow-tp6_default`, vérifier le port Windows et provoquer une erreur en utilisant l’adresse destinée à l’hôte depuis Docker. |
| 7. Scénario | Produire neuf événements alternés sur les clés `booking-40` à `booking-42`. Observer l’ordre par clé et republier trois événements après l’arrêt du premier consommateur. |

## Résultats observés sur Windows

| Exercice | Résultat vérifié |
|---|---|
| 1 | Trois topics métier fictifs, chacun avec 3 partitions, réplication 1 et leader 1. Une demande de 3 répliques a renvoyé `InvalidReplicationFactorException`. |
| 2 | Les montants 300, 150 et 90 sont apparus et ont été relus avec `--from-beginning`. Un nouveau lecteur en `latest` a reçu 0 ancien message. |
| 3 | Offsets de début `0 / 0 / 0`, offsets de fin `3 / 5 / 3`, soit 11 messages. Les 3 messages sans clé sont allés en partition 2. Pour `booking-10`, les trois écritures sont dans la partition 0 aux offsets `0, 1, 2`. La lecture à partir de 1 a rendu `BookingConfirmed` et `TicketIssued`. |
| 4 | Répartition `2 + 1`, puis `3` après arrêt d’un membre et retour à `2 + 1`. Après cinq nouveaux messages sans lecteur, le lag est passé à 5, puis à 0 après reprise de ces seuls cinq messages. `analytics` a lu 24 messages. Le dry-run a laissé le lag à 0. Après application du retour à zéro, le lag est devenu 24, puis 0 après rejeu. À quatre membres, les attributions étaient `1, 1, 1, 0`. |
| 5 | Surcharge observée à `60000` ms, puis valeur effective `604800000` ms après retrait. Le topic compacté a livré `PENDING`, `CONFIRMED`, `CANCELLED` pour `booking-30`. La suppression physique n’a pas été chronométrée. |
| 6 | Le CLI listait les topics depuis un conteneur sur le réseau du TP et depuis Windows sur `localhost:19092`. Avec le listener externe utilisé depuis Docker, le producteur ne pouvait pas joindre le leader annoncé sur `localhost:19092` et a expiré. Les offsets du topic ciblé sont restés à zéro. |
| 7 | Les clés 40, 41 et 42 ont livré chacune `PaymentSucceeded → BookingConfirmed → TicketIssued`, dans une partition et chez un seul membre par clé. Après arrêt du premier lecteur, le second détenait les 3 partitions et a reçu les 3 événements supplémentaires. Total final 36 et lag 0. |
| Arrêt, reprise et nettoyage | Les offsets de fin `13 / 16 / 7` sont restés identiques après `docker compose stop` puis `docker compose start`. Les quatre topics synthétiques ont ensuite été supprimés. `docker compose down` a retiré le conteneur et le réseau du TP en conservant `ticketflow-tp6_data`. |

## Corrections de l’énoncé et explication orale

- L’en-tête « TP7 - Kafka CLI » appartient au PDF dont le corps dit TP6. Le Compose utilise trois ports de bind distincts. Les clients Docker utilisent `kafka:9092`, Windows `localhost:19092` et le contrôleur écoute sur `9093` sans publication hôte.
- L’énoncé répète `kafka:9092` pour le test négatif. L’essai corrigé amorce sur `kafka:19092` depuis un autre conteneur et tente une écriture. Le broker annonce alors `localhost:19092`, qui désigne le conteneur client lui-même. Une simple liste de topics peut répondre pendant l’amorçage.
- Une partition est un journal ordonné. Un offset est sa position, et l’offset validé par un groupe est la prochaine position à lire. Le lag mesure l’écart avec la fin du journal. Le nombre d’offsets de fin s’interprète avec les offsets de début si la rétention en a supprimé.
- Avec le partitionneur du producteur et un nombre de partitions fixe, une même clé garde sa partition. L’ordre entre partitions est libre, et les envois sans clé peuvent rester sur une seule partition. Trois partitions donnent au plus trois lecteurs utiles par groupe. Chaque groupe conserve ses propres offsets.
- Une reprise se fait depuis l’offset validé. Une panne après traitement et avant validation peut faire relire le même message. Le traitement doit donc être idempotent. Une partition avec trois répliques requiert trois brokers différents.
- La rétention s’applique périodiquement par segment. Pour la compaction, plusieurs versions d’une clé restent visibles avant nettoyage. Les démonstrations vérifient les réglages et la lecture, sans mesurer un délai de suppression.
- Ici le volume nommé `ticketflow-tp6_data` persiste lors d’un arrêt et d’un `docker compose down` normal. Pour retirer uniquement le conteneur et le réseau de ce TP, utiliser `docker compose -f $tp6 down` depuis la racine. Les données du broker et les traces en conteneur ne font pas partie du dépôt. [Documentation des listeners Kafka](https://kafka.apache.org/40/security/listener-configuration/)
