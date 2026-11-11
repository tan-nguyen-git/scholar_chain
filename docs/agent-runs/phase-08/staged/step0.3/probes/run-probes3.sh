#!/bin/bash
# Step 0.3 guard probe harness. Runs every case against three hooks and prints old-vs-new.
# Usage: run-probes3.sh <cases.jsonl> <overrides.jsonl|-> <installed-hook> <step02-hook> <step03-hook>
# Case line: {"id":..,"expect":"block"|"allow","agent":..,"tool":..,"input":{tool_input}}
# Override line: {"id":..,"expect":..,"why":..} replaces the expectation.
# PASS/FAIL is judged against the step 0.3 hook. Columns: installed, step0.2, step0.3 (rule).
# Writes nothing; prints to stdout.
cases="$1"; over="$2"; h0="$3"; h2="$4"; h3="$5"
export CLAUDE_PROJECT_DIR=/Users/roserobot456/Projects/scholar_chain
pass=0; fail=0
run() { # $1 hook, $2 payload -> "got:rule"
  local err rc got rule
  err=$(printf '%s' "$2" | (cd /Users/roserobot456/Projects/scholar_chain && "$1") 2>&1 >/dev/null)
  rc=$?
  if [ "$rc" -eq 2 ]; then got=block; elif [ "$rc" -eq 0 ]; then got=allow; else got="rc$rc"; fi
  rule=$(printf '%s' "$err" | sed -n 's/^BLOCKED by guard-dangerous \[\([^]]*\)\].*/\1/p' | head -1)
  printf '%s:%s' "$got" "${rule:--}"
}
while IFS= read -r line; do
  [ -n "$line" ] || continue
  case "$line" in '#'*) continue ;; esac
  id=$(printf '%s' "$line" | jq -r '.id')
  expect=$(printf '%s' "$line" | jq -r '.expect')
  why=""
  if [ "$over" != "-" ]; then
    o=$(jq -c --arg id "$id" 'select(.id == $id)' "$over" | head -1)
    if [ -n "$o" ]; then expect=$(printf '%s' "$o" | jq -r '.expect'); why=" (override: $(printf '%s' "$o" | jq -r '.why'))"; fi
  fi
  agent=$(printf '%s' "$line" | jq -r 'if has("agent") then .agent else "" end')
  payload=$(printf '%s' "$line" | jq -c --arg a "$agent" '{tool_name: .tool, tool_input: .input} + (if $a == "" then {} else {agent_type: $a} end)')
  r0=$(run "$h0" "$payload"); r2=$(run "$h2" "$payload"); r3=$(run "$h3" "$payload")
  if [ "${r3%%:*}" = "$expect" ]; then res=PASS; pass=$((pass + 1)); else res=FAIL; fail=$((fail + 1)); fi
  printf '%-4s %-38s expect=%-5s installed=%-30s step02=%-30s step03=%s%s\n' "$res" "$id" "$expect" "$r0" "$r2" "$r3" "$why"
done < "$cases"
echo "TOTAL pass=$pass fail=$fail (judged on step 0.3)"
[ "$fail" -eq 0 ]
