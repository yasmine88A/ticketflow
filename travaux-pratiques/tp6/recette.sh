#!/bin/sh
set -eu

bin=/opt/kafka/bin
topic=ticketflow.payment.succeeded
group=notification-service
work=$(mktemp -d /tmp/tp6.XXXXXX)

k() {
    tool=$1
    shift
    "$bin/kafka-$tool.sh" --bootstrap-server kafka:9092 "$@"
}
require() {
    if ! "$@"; then
        printf 'ECHEC : %s (traces : %s)\n' "$*" "$work" >&2
        exit 1
    fi
}
stop() {
    kill -TERM "$1" 2>/dev/null || true
    wait "$1" 2>/dev/null || true
}
cleanup() {
    for pid in $(jobs -p); do stop "$pid"; done
}
trap cleanup EXIT

produce() {
    k console-producer --topic "$topic" --sync "$@"
}
keyed() {
    produce --property parse.key=true --property key.separator=:
}
consume() {
    k console-consumer --topic "$topic" --timeout-ms 15000 "$@"
}
start_member() {
    output=$1
    shift
    "$bin/kafka-console-consumer.sh" --bootstrap-server kafka:9092 --topic "$topic" \
        --group "$group" --consumer-property auto.commit.interval.ms=1000 \
        --consumer-property session.timeout.ms=6000 --consumer-property heartbeat.interval.ms=1000 \
        --property print.partition=true --property print.key=true "$@" \
        >"$work/$output" 2>"$work/$output.err" &
    member=$!
}
membership() {
    wanted=$1
    for unused in 1 2 3 4 5 6 7 8 9 10 11 12; do
        table=$(k consumer-groups --describe --group "$group" --members --verbose 2>/dev/null || true)
        distribution=$(printf '%s\n' "$table" | awk -v g="$group" '$1==g && $5~/^[0-9]+$/ {print $5}' | sort -n | xargs)
        if [ "$distribution" = "$wanted" ]; then printf '%s\n' "$table"; return; fi
        sleep 1
    done
    printf 'Attributions attendues : %s ; obtenues : %s\n' "$wanted" "$distribution" >&2
    return 1
}
lag() {
    wanted=$1
    for unused in 1 2 3 4 5 6 7 8 9 10 11 12; do
        table=$(k consumer-groups --describe --group "$group" 2>/dev/null || true)
        actual=$(printf '%s\n' "$table" | awk -v t="$topic" '$2==t && $6~/^[0-9]+$/ {s+=$6; n++} END {if(n==3) print s+0}')
        if [ "$actual" = "$wanted" ]; then printf '%s\n' "$table"; return; fi
        sleep 1
    done
    printf 'Lag attendu : %s ; obtenu : %s\n' "$wanted" "$actual" >&2
    return 1
}
end_offsets() {
    k get-offsets --topic "$topic" "$@"
}
count_lines() {
    runs=$1
    shift
    awk 'END {print NR+0}' "$@" | grep -qx "$runs"
}
no_members() {
    for unused in 1 2 3 4 5 6 7 8 9 10 11 12; do
        state=$(k consumer-groups --describe --group "$group" --state 2>/dev/null || true)
        if printf '%s\n' "$state" | grep -q 'Empty'; then return; fi
        sleep 1
    done
    return 1
}

echo '=== 1. Topics et replication ==='
for name in "$topic" ticketflow.payment.failed ticketflow.booking.cancelled; do
    k topics --create --topic "$name" --partitions 3 --replication-factor 1
    k topics --describe --topic "$name" | tee "$work/description"
    require grep -Eq 'PartitionCount: *3.*ReplicationFactor: *1' "$work/description"
done
k topics --list
if k topics --create --topic tp6-replication-refusee --partitions 1 --replication-factor 3 >"$work/replication" 2>&1; then
    echo 'La replication de facteur 3 aurait du echouer' >&2
    exit 1
fi
require grep -Ei 'InvalidReplicationFactor|replication factor.*broker' "$work/replication"

echo '=== 2. Production, relecture, latest ==='
consume --from-beginning --max-messages 3 >"$work/live" 2>"$work/live.err" &
reader=$!
produce <<'EOF'
{"bookingId":1,"amount":300.00}
{"bookingId":2,"amount":150.00}
{"bookingId":3,"amount":90.00}
EOF
wait "$reader"
consume --from-beginning --max-messages 3 >"$work/replay"
sort "$work/live" >"$work/live.sorted"
sort "$work/replay" >"$work/replay.sorted"
require cmp "$work/live.sorted" "$work/replay.sorted"
require count_lines 3 "$work/live"
cat "$work/replay"
k console-consumer --topic "$topic" --timeout-ms 5000 >"$work/latest" 2>"$work/latest.err" || true
require test ! -s "$work/latest"
require grep -qi 'TimeoutException\|Processed a total of 0 messages' "$work/latest.err"
echo 'Nouveau consommateur latest : 0 ancien message.'

echo '=== 3. Cles, partitions, offsets ==='
keyed <<'EOF'
booking-10:{"event":"PaymentSucceeded","bookingId":10}
booking-11:{"event":"PaymentSucceeded","bookingId":11}
booking-10:{"event":"BookingConfirmed","bookingId":10}
booking-12:{"event":"PaymentSucceeded","bookingId":12}
booking-11:{"event":"BookingConfirmed","bookingId":11}
booking-10:{"event":"TicketIssued","bookingId":10}
booking-12:{"event":"BookingConfirmed","bookingId":12}
booking-11:{"event":"TicketIssued","bookingId":11}
EOF
consume --from-beginning --max-messages 11 --property print.partition=true \
    --property print.offset=true --property print.key=true >"$work/keys"
cat "$work/keys"
for key in booking-10 booking-11 booking-12; do
    require awk -F '\t' -v key="$key" '$3==key {
        split($2,o,":"); if(n && (p!=$1 || o[2]+0<=last)) exit 1; p=$1; last=o[2]+0; n++
    } END {if(n!=(key=="booking-12"?2:3)) exit 1}' "$work/keys"
done
end_offsets >"$work/end"
end_offsets --time -2 >"$work/start"
cat "$work/end" "$work/start"
require awk -F : '{sum+=$3} END {exit !(NR==3 && sum==11)}' "$work/end"
require awk -F : '$3!=0 {exit 1} END {if(NR!=3) exit 1}' "$work/start"
partition=$(awk -F : '$3>=3 {print $2; exit}' "$work/end")
consume --partition "$partition" --offset 1 --max-messages 2 --property print.offset=true >"$work/seek"
require count_lines 2 "$work/seek"
cat "$work/seek"

echo '=== 4. Groupe, reequilibrage, lag, rejeu ==='
start_member t1 --from-beginning
t1=$member
start_member t2 --from-beginning
t2=$member
membership '1 2'
lag 0
keyed <<'EOF'
booking-20:{"event":"PaymentSucceeded"}
booking-21:{"event":"PaymentSucceeded"}
booking-22:{"event":"PaymentSucceeded"}
booking-20:{"event":"BookingConfirmed"}
booking-21:{"event":"BookingConfirmed"}
booking-22:{"event":"BookingConfirmed"}
EOF
lag 0
for key in booking-20 booking-21 booking-22; do
    require awk -F '\t' -v key="$key" '$2==key {if(n && file!=FILENAME) exit 1; file=FILENAME; n++}
        END {if(n!=2) exit 1; print key, file}' "$work/t1" "$work/t2"
done
stop "$t2"
membership 3
printf '%s\n' 'rebalance-1:one' 'rebalance-2:two' | keyed
lag 0
require grep -q 'rebalance-2' "$work/t1"
start_member t2-return
t2=$member
membership '1 2'
stop "$t2"
stop "$t1"
require no_members
printf '%s\n' 'missed-1:one' 'missed-2:two' 'missed-3:three' 'missed-4:four' 'missed-5:five' | keyed
lag 5
start_member caught
t1=$member
lag 0
require count_lines 5 "$work/caught"
require grep -q 'missed-5' "$work/caught"
cat "$work/caught"
stop "$t1"
require no_members
consume --group analytics --from-beginning --max-messages 24 >"$work/analytics"
require count_lines 24 "$work/analytics"
k consumer-groups --list
k consumer-groups --group "$group" --topic "$topic" --reset-offsets --to-earliest --dry-run
lag 0
k consumer-groups --group "$group" --topic "$topic" --reset-offsets --to-earliest --execute
lag 24
start_member replay-group
t1=$member
lag 0
require count_lines 24 "$work/replay-group"
start_member four-2
t2=$member
start_member four-3
t3=$member
start_member four-4
t4=$member
membership '0 1 1 1'
stop "$t4"
stop "$t3"
stop "$t2"
stop "$t1"
require no_members

echo '=== 5. Retention et compaction ==='
k configs --entity-type topics --entity-name "$topic" --describe
k configs --entity-type topics --entity-name "$topic" --alter --add-config retention.ms=60000
k configs --entity-type topics --entity-name "$topic" --describe | tee "$work/retention"
require grep -q 'retention.ms=60000' "$work/retention"
k configs --entity-type topics --entity-name "$topic" --alter --delete-config retention.ms
k configs --entity-type topics --entity-name "$topic" --describe --all | grep 'retention.ms=604800000'
k topics --create --topic ticketflow.booking.status --partitions 1 --replication-factor 1 --config cleanup.policy=compact
printf '%s\n' 'booking-30:PENDING' 'booking-30:CONFIRMED' 'booking-30:CANCELLED' |
    k console-producer --topic ticketflow.booking.status --sync --property parse.key=true --property key.separator=:
k console-consumer --topic ticketflow.booking.status --from-beginning --max-messages 3 \
    --timeout-ms 15000 --property print.key=true >"$work/compact"
require count_lines 3 "$work/compact"
cat "$work/compact"

echo '=== 7. Scenario TicketFlow simule ==='
start_member scenario1
t1=$member
start_member scenario2
t2=$member
membership '1 2'
for event in PaymentSucceeded BookingConfirmed TicketIssued; do
    for key in booking-40 booking-41 booking-42; do
        printf '%s:{"event":"%s"}\n' "$key" "$event"
    done
done | keyed
lag 0
for key in booking-40 booking-41 booking-42; do
    require awk -F '\t' -v key="$key" '$2==key {
        if(n && f!=FILENAME) exit 1; f=FILENAME; n++
        if((n==1 && $3!~/PaymentSucceeded/)||(n==2 && $3!~/BookingConfirmed/)||(n==3 && $3!~/TicketIssued/)) exit 1
        print
    } END {if(n!=3) exit 1}' "$work/scenario1" "$work/scenario2"
done
stop "$t1"
membership 3
printf '%s\n' 'booking-40:apres-arret-1' 'booking-40:apres-arret-2' 'booking-40:apres-arret-3' | keyed
lag 0
require test "$(grep -c 'apres-arret-' "$work/scenario2")" = 3
stop "$t2"
require awk -F : '{sum+=$3} END {exit !(NR==3 && sum==36)}' <<EOF
$(end_offsets)
EOF
echo 'TP6 etapes 1-5 et 7 verifiees, 36 messages du scenario conserves.'
