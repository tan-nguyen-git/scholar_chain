#!/bin/bash
# Usage: run-probes.sh <hook> <cases.jsonl> [agent_type]
# Each case line: {"id":..,"expect":"block"|"allow","note":..,"tool":..,"input":{tool_input}}
# Optional per-case "agent" overrides the default agent_type ("" means absent).
hook="$1"; cases="$2"; default_agent="${3:-}"
export CLAUDE_PROJECT_DIR=/Users/roserobot456/Projects/scholar_chain
pass=0; fail=0
while IFS= read -r line; do
  [ -n "$line" ] || continue
  case "$line" in '#'*) continue ;; esac
  id=$(printf '%s' "$line" | jq -r '.id')
  expect=$(printf '%s' "$line" | jq -r '.expect')
  agent=$(printf '%s' "$line" | jq -r --arg d "$default_agent" 'if has("agent") then .agent else $d end')
  payload=$(printf '%s' "$line" | jq -c --arg a "$agent" '{tool_name: .tool, tool_input: .input} + (if $a == "" then {} else {agent_type: $a} end)')
  err=$(printf '%s' "$payload" | (cd /Users/roserobot456/Projects/scholar_chain && "$hook") 2>&1 >/dev/null)
  rc=$?
  if [ "$rc" -eq 2 ]; then got=block; elif [ "$rc" -eq 0 ]; then got=allow; else got="rc$rc"; fi
  rule=$(printf '%s' "$err" | sed -n 's/^BLOCKED by guard-dangerous \[\([^]]*\)\].*/\1/p' | head -1)
  if [ "$got" = "$expect" ]; then res=PASS; pass=$((pass + 1)); else res=FAIL; fail=$((fail + 1)); fi
  printf '%-4s %-34s expect=%-5s got=%-5s %s\n' "$res" "$id" "$expect" "$got" "${rule:--}"
done < "$cases"
echo "TOTAL pass=$pass fail=$fail"
[ "$fail" -eq 0 ]
