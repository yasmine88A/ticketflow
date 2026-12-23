#!/bin/sh
set -eu

bin=/opt/kafka/bin
input=streams-plaintext-input
pipe=streams-pipe-output
output=streams-wordcount-output
app=streams-wordcount
store=/tmp/kafka-streams/streams-wordcount
work=$(mktemp -d /tmp/tp7.XXXXXX)

k() {
    tool=$1
    shift
    "$bin/kafka-$tool.sh" --bootstrap-server kafka:9092 "$@"
}
start_demo() {
    class=$1
    log=$2
    "$bin/kafka-run-class.sh" "$class" >"$work/$log" 2>&1 &
    demo=$!
}
stop() {
    kill -TERM "$1" 2>/dev/null || true
    wait "$1" 2>/dev/null || true
}
cleanup() {
    for pid in $(jobs -p); do stop "$pid"; done
}
trap cleanup EXIT
require() {
    if ! "$@"; then
        printf 'ECHEC : %s (traces : %s)\n' "$*" "$work" >&2
        exit 1
    fi
}
send() {
    printf '%s\n' "$@" | k console-producer --topic "$input" --sync
}
values() {
    awk -F '\t' 'NF==2 {last[$1]=$2} END {for(k in last) print k ":" last[k]}' "$work/counts" | sort
}
expect_values() {
    expected=$1
    for unused in $(seq 1 60); do
        observed=$(values)
        if [ "$observed" = "$expected" ]; then printf '%s\n' "$observed"; return; fi
        sleep 1
    done
    printf 'Attendu :\n%s\nObserve :\n%s\n' "$expected" "$observed" >&2
    return 1
}
wordcount='org.apache.kafka.streams.examples.wordcount.WordCountDemo'

echo '=== Outils et topics ==='
ls /opt/kafka/libs/*streams-examples-4.0.0.jar
ls /usr/lib/libstdc++.so.6
for topic in "$input" "$pipe"; do
    k topics --create --topic "$topic" --partitions 3 --replication-factor 1
done
k topics --create --topic "$output" --partitions 3 --replication-factor 1 --config cleanup.policy=compact
k topics --describe --topic "$output"

echo '=== A. PipeDemo ==='
start_demo org.apache.kafka.streams.examples.pipe.PipeDemo pipe.log
pipe_pid=$demo
send PaymentSucceeded PaymentFailed
k console-consumer --topic "$pipe" --from-beginning --max-messages 2 --timeout-ms 45000 >"$work/pipe"
printf '%s\n' PaymentFailed PaymentSucceeded >"$work/pipe.expected"
sort "$work/pipe" >"$work/pipe.actual"
require cmp "$work/pipe.expected" "$work/pipe.actual"
cat "$work/pipe"
stop "$pipe_pid"

echo '=== B. WordCountDemo sur le meme topic ==='
"$bin/kafka-console-consumer.sh" --bootstrap-server kafka:9092 --topic "$output" --from-beginning \
    --property print.key=true --property value.deserializer=org.apache.kafka.common.serialization.LongDeserializer \
    >"$work/counts" 2>"$work/counts.err" &
observer=$!
start_demo "$wordcount" wordcount.log
word_pid=$demo
expect_values "$(printf '%s\n' paymentfailed:1 paymentsucceeded:1)"
send 'PaymentSucceeded PaymentSucceeded PaymentFailed'
expect_values "$(printf '%s\n' paymentfailed:2 paymentsucceeded:3)"
send 'PaymentSucceeded BookingCancelled'
expect_values "$(printf '%s\n' bookingcancelled:1 paymentfailed:2 paymentsucceeded:4)"

echo '=== Topics internes, groupe et offsets ==='
k topics --list | grep "^$app-" | tee "$work/internal"
require grep -q -- '-changelog$' "$work/internal"
require grep -q -- '-repartition$' "$work/internal"
for unused in $(seq 1 15); do
    k consumer-groups --describe --group "$app" >"$work/group"
    if awk '$2=="streams-plaintext-input" || $2~/-repartition$/ {
        if($6!="0" && !($4=="-" && $5=="0" && $6=="-")) exit 1; seen++
    } END {if(seen!=6) exit 1}' "$work/group"; then break; fi
    sleep 1
done
cat "$work/group"
require awk '$2=="streams-plaintext-input" || $2~/-repartition$/ {
    if($6!="0" && !($4=="-" && $5=="0" && $6=="-")) exit 1; seen++
} END {if(seen!=6) exit 1}' "$work/group"

echo '=== Redemarrage et restauration depuis le changelog ==='
stop "$word_pid"
require test -d "$store"
mv "$store" "$work/state-first-run"
require test ! -e "$store"
start_demo "$wordcount" wordcount-restart.log
word_pid=$demo
send PaymentFailed
expect_values "$(printf '%s\n' bookingcancelled:1 paymentfailed:3 paymentsucceeded:4)"
require test -d "$store"
stop "$word_pid"
stop "$observer"
cat "$work/counts"

echo '=== Nettoyage du laboratoire ==='
# Kafka peut encore signaler le dernier membre après l’arrêt du processus.
for unused in $(seq 1 15); do
    k consumer-groups --describe --group "$app" --state >"$work/cleanup-state"
    if grep -Eq '[[:space:]]Empty[[:space:]]' "$work/cleanup-state"; then break; fi
    sleep 2
done
require grep -Eq '[[:space:]]Empty[[:space:]]' "$work/cleanup-state"
k streams-application-reset --application-id "$app" --input-topics "$input" --dry-run
k streams-application-reset --application-id "$app" --input-topics "$input"
mv "$store" "$work/state-after-restart"
k topics --delete --topic "$output"
for unused in $(seq 1 15); do
    remaining=$(k topics --list)
    if ! printf '%s\n' "$remaining" | grep -Eq "^($output|$app-.*-(repartition|changelog))$"; then break; fi
    sleep 1
done
if printf '%s\n' "$remaining" | grep -Eq "^($output|$app-.*-(repartition|changelog))$"; then exit 1; fi
k consumer-groups --describe --group "$app" | tee "$work/reset-group"
require awk '$2=="streams-plaintext-input" {if($4!=0) exit 1; n++} END {if(n!=3) exit 1}' "$work/reset-group"
echo 'TP7 verifie : copie, comptage, restauration et reinitialisation du seul groupe du TP.'
