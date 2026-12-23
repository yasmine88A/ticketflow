# TP7 · Kafka Streams en ligne de commande

Kafka Streams est une bibliothèque Java. Les deux programmes fournis dans le JAR Kafka illustrent une transformation sans état et un comptage avec état. Le TP utilise uniquement leurs commandes de lancement et les clients CLI. Le broker et son stockage sont séparés du TP6 et de TicketFlow.

## Lancer depuis PowerShell

Depuis la racine du dépôt, avec Docker Desktop en mode Linux et un broker de TP7 sans les topics d’exercice :

~~~powershell
$tp7 = 'travaux-pratiques/tp7/compose.yml'
docker compose -f $tp7 up -d --build --wait
docker compose -f $tp7 cp travaux-pratiques/tp7/recette.sh kafka:/tmp/tp7-recette.sh
docker compose -f $tp7 exec -T kafka sh /tmp/tp7-recette.sh
docker compose -f $tp7 stop
~~~

[recette.sh](recette.sh) contient les commandes, les entrées et les vérifications. Elle crée les topics, lance de vrais processus PipeDemo et WordCountDemo, vérifie les compteurs, puis réinitialise uniquement WordCountDemo dans ce laboratoire. Le volume nommé reste disponible. Pour une nouvelle recette complète, utiliser un laboratoire TP7 vierge. Conserver le volume existant si ses données restent utiles.

## Refaire les observations en trois terminaux

Initialiser les topics une fois dans PowerShell.

~~~powershell
$tp7 = 'travaux-pratiques/tp7/compose.yml'
foreach ($topic in 'streams-plaintext-input','streams-pipe-output') {
    docker compose -f $tp7 exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --topic $topic --partitions 3 --replication-factor 1
}
docker compose -f $tp7 exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --topic streams-wordcount-output --partitions 3 --replication-factor 1 --config cleanup.policy=compact
~~~

**A. Copie.** Dans le terminal 1, lancer PipeDemo. Lire dans le terminal 2 et publier les deux lignes depuis le terminal 3, chaque terminal étant à la racine du dépôt.

~~~powershell
# Terminal 1
docker compose -f travaux-pratiques/tp7/compose.yml exec kafka /opt/kafka/bin/kafka-run-class.sh org.apache.kafka.streams.examples.pipe.PipeDemo

# Terminal 2
docker compose -f travaux-pratiques/tp7/compose.yml exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic streams-pipe-output --from-beginning --max-messages 2

# Terminal 3
'PaymentSucceeded', 'PaymentFailed' | docker compose -f travaux-pratiques/tp7/compose.yml exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic streams-plaintext-input --sync
~~~

**B. Comptage.** Arrêter PipeDemo avec Ctrl+C. Dans le terminal 1, lancer WordCountDemo. Lire la sortie avec un désérialiseur Long et envoyer les deux lignes dans le terminal 3, l’une après l’autre.

~~~powershell
# Terminal 1
docker compose -f travaux-pratiques/tp7/compose.yml exec kafka /opt/kafka/bin/kafka-run-class.sh org.apache.kafka.streams.examples.wordcount.WordCountDemo

# Terminal 2
docker compose -f travaux-pratiques/tp7/compose.yml exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic streams-wordcount-output --from-beginning --property print.key=true --property value.deserializer=org.apache.kafka.common.serialization.LongDeserializer

# Terminal 3
'PaymentSucceeded PaymentSucceeded PaymentFailed' | docker compose -f travaux-pratiques/tp7/compose.yml exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic streams-plaintext-input --sync
'PaymentSucceeded BookingCancelled' | docker compose -f travaux-pratiques/tp7/compose.yml exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic streams-plaintext-input --sync
~~~

WordCountDemo utilise son propre groupe et lit aussi les deux messages de A. Vérifier les **dernières valeurs par clé**. Les mises à jour intermédiaires peuvent être regroupées par le cache et l’ordre entre clés n’est pas garanti.

| Après | paymentsucceeded | paymentfailed | bookingcancelled |
|---|---:|---:|---:|
| Les deux messages de A | 1 | 1 | 0 |
| Première ligne de B | 3 | 2 | 0 |
| Deuxième ligne de B | 4 | 2 | 1 |
| Redémarrage et un nouveau `PaymentFailed` | 4 | 3 | 1 |

**État, reprise et nettoyage.** Lister les topics internes et décrire le groupe pendant l’exécution. Arrêter WordCountDemo avant de déplacer son répertoire d’état. Relancer le programme avec le même identifiant et envoyer un seul `PaymentFailed`. La recette déplace les répertoires dans un dossier temporaire du conteneur. Elle remet ensuite les offsets d’entrée à zéro avec l’outil de reset, retire les topics internes et supprime le seul topic de sortie WordCount. L’entrée et la sortie Pipe restent disponibles dans le broker du TP.

~~~powershell
$tp7 = 'travaux-pratiques/tp7/compose.yml'
docker compose -f $tp7 exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list
docker compose -f $tp7 exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092 --describe --group streams-wordcount
~~~

## Résultats observés

- **A.** Les deux valeurs lues étaient exactement `PaymentSucceeded` et `PaymentFailed`.
- **B.** Les quatre étapes du tableau ont été vérifiées. Avant le redémarrage, le groupe `streams-wordcount` avait un retard de zéro sur les trois partitions d’entrée et les trois de repartition. Les topics internes se terminaient par `-changelog` et `-repartition`.
- **Redémarrage.** Le dossier RocksDB a été déplacé. Après relance avec le même identifiant, un nouveau `PaymentFailed` a fait passer son compteur de 2 à 3. Les compteurs des deux autres clés sont restés à 4 et 1. Le dossier d’état a été recréé.
- **Nettoyage.** Kafka signalait encore le dernier membre juste après l’arrêt. La recette attend désormais que le groupe soit vide. La simulation puis le reset ont remis les trois offsets d’entrée à zéro. Les topics internes et la sortie WordCount ont disparu. Les cinq messages d’entrée sont restés dans Kafka.

## Écarts de l’énoncé et notions pour la présentation

- Le PDF porte un en-tête TP6, mais le corps et les exercices forment le TP7. Le prérequis « broker de TicketFlow » est remplacé par le broker du TP7. Les clients Docker utilisent `kafka:9092`, les démos lancées sans argument dans ce même conteneur utilisent `localhost:9092` et Windows utilise `localhost:29092`. Le listener externe écoute sur `19092` à l’intérieur du conteneur.
- Le Dockerfile installe `libstdc++` dans une image dérivée de l’image officielle, ce qui rend l’installation RocksDB reproductible même après recréation du conteneur.
- Un **KStream** représente les événements. PipeDemo recopie chaque message. WordCountDemo découpe le texte et le met en minuscules. Une **KTable** représente la dernière valeur du compteur de chaque mot. Le topic de sortie compacté garde à terme la dernière valeur par clé.
- Le topic **repartition** rassemble les occurrences du même mot dans une partition après le changement de clé. Le **state store** garde les compteurs localement. Le **changelog** permet de reconstruire cet état et les offsets indiquent où reprendre l’entrée.
- Les démonstrations fournies traitent du texte brut. Analyser des propriétés JSON, filtrer des montants ou agréger les causes d’échec demanderait une autre topologie. [Kafka Streams Quick Start](https://kafka.apache.org/40/streams/quickstart/) et [outil de réinitialisation](https://kafka.apache.org/40/streams/developer-guide/app-reset-tool/).

WordCountDemo utilise sa configuration intégrée sans argument. Un argument désigne un fichier de configuration. Le Dockerfile installe la dépendance RocksDB depuis un miroir HTTPS Alpine. Le miroir par défaut a échoué sur son certificat pendant la recette.
