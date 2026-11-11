#!/bin/bash
# Probes for the staged verify-tests-ran.sh. Usage: stop-probes.sh <hook>
# Uses fixture projects in the scratchpad. Creates no test-marker file anywhere.
hook="$1"
base=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-JxRhg3/a5e37d12-8fa5-4965-93cb-229fc22e5337/scratchpad/stopfix
real=/Users/roserobot456/Projects/scholar_chain
mkdir -p "$base/projA/src" "$base/projOther" "$base/projD" "$base/bin-nolsof"
printf 'object A\n' > "$base/projA/src/A.scala"
printf 'class Sleep { public static void main(String[] a) throws Exception { Thread.sleep(Long.parseLong(a[0]) * 1000); } }\n' > "$base/Sleep.java"
for t in jq ps find sed tr wc head cat sort; do ln -sf "$(command -v $t)" "$base/bin-nolsof/$t"; done

pass=0; fail=0
probe() { # id expect dir json [PATH]
  local id="$1" expect="$2" dir="$3" json="$4" p="${5:-$PATH}" out err rc got
  out=$(cd "$dir" && printf '%s' "$json" | CLAUDE_PROJECT_DIR="$dir" PATH="$p" "$hook" 2>"$base/err.txt")
  rc=$?
  err=$(head -1 "$base/err.txt")
  if [ "$rc" -eq 2 ]; then got=block; elif [ "$rc" -eq 0 ]; then got=allow; else got="rc$rc"; fi
  if [ "$got" = "$expect" ]; then res=PASS; pass=$((pass + 1)); else res=FAIL; fail=$((fail + 1)); fi
  printf '%-4s %-40s expect=%-5s got=%-5s stdout=%s\n      stderr1=%s\n' "$res" "$id" "$expect" "$got" "${out:-<none>}" "${err:-<none>}"
}
stop0='{"hook_event_name":"Stop","stop_hook_active":false,"session_id":"s"}'
stop1='{"hook_event_name":"Stop","stop_hook_active":true,"session_id":"s"}'
sub1='{"hook_event_name":"SubagentStop","stop_hook_active":true,"session_id":"s","agent_id":"a1","agent_type":"spark-engineer"}'
sub1bare='{"hook_event_name":"SubagentStop","stop_hook_active":true,"session_id":"s"}'
stop1type='{"hook_event_name":"Stop","stop_hook_active":true,"session_id":"s","agent_type":"spark-engineer"}'
stop1id='{"hook_event_name":"Stop","stop_hook_active":true,"session_id":"s","agent_id":"a1"}'
stop1str='{"hook_event_name":"Stop","stop_hook_active":"true","session_id":"s"}'
noevent='{"stop_hook_active":true,"session_id":"s"}'

echo "== no sbt JVM running"
probe T01-stop-first-no-sbt          block "$base/projA" "$stop0"
probe T02-stop-repeat-no-sbt         block "$base/projA" "$stop1"

echo "== decoy: a bash process whose command line contains sbt-launch, cwd projA"
(cd "$base/projA" && exec bash -c 'sleep 25; : sbt-launch.jar') &
decoy=$!
sleep 1
probe T03-stop-repeat-decoy-shell    block "$base/projA" "$stop1"
kill "$decoy" 2>/dev/null; wait "$decoy" 2>/dev/null

echo "== fake sbt JVM in projOther (not this project)"
(cd "$base/projOther" && exec java -Dprobe.fake=sbt-launch.jar "$base/Sleep.java" 25) &
other=$!
sleep 4
probe T04-stop-repeat-sbt-elsewhere  block "$base/projA" "$stop1"
kill "$other" 2>/dev/null; wait "$other" 2>/dev/null

echo "== fake sbt JVM in projA"
(cd "$base/projA" && exec java -Dprobe.fake=sbt-launch.jar "$base/Sleep.java" 40) &
jvm=$!
sleep 4
ps -o pid=,args= -p "$jvm"
probe T05-stop-first-sbt             block "$base/projA" "$stop0"
probe T06-stop-repeat-sbt            allow "$base/projA" "$stop1"
probe T07-subagentstop-sbt           block "$base/projA" "$sub1"
probe T08-subagentstop-bare-sbt      block "$base/projA" "$sub1bare"
probe T09-stop-agent-type-sbt        block "$base/projA" "$stop1type"
probe T10-stop-agent-id-sbt          block "$base/projA" "$stop1id"
probe T11-stop-active-string-sbt     block "$base/projA" "$stop1str"
probe T12-no-event-name-sbt          block "$base/projA" "$noevent"
probe T13-empty-input-sbt            block "$base/projA" ""
probe T14-no-lsof-sbt                block "$base/projA" "$stop1" "$base/bin-nolsof:/bin:/usr/bin/false-dir"
probe T15-no-sources-sbt             allow "$base/projD" "$stop0"
kill "$jvm" 2>/dev/null; wait "$jvm" 2>/dev/null

echo "== real project (read-only), marker present and newer than every source"
probe T16-real-stop                  allow "$real" "$stop0"
probe T17-real-subagentstop          allow "$real" "$sub1"
echo "TOTAL pass=$pass fail=$fail"
