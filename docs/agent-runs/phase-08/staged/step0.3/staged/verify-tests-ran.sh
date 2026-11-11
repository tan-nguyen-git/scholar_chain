#!/bin/bash
# verify-tests-ran.sh
# Stop and SubagentStop hook. Blocks the session from ending when Scala or sbt sources exist and
# the test marker is missing or older than the newest source file.
#
# The marker .claude/.last-test-run is written only by sbt markTestRun, and only after tests pass.
# A marker newer than every source file therefore proves a passing run of the current sources.
#
# Exit 0 = the session may stop. Exit 2 = the session cannot stop; stderr goes back to the agent.
# Phase 1 has no Scala or sbt sources and no marker, so this hook exits 0.
#
# Scoped wait exemption (docs/agents.md sections 13 and 14). The main session may stop with a
# missing or stale marker only when ALL of these hold:
#   - hook_event_name is exactly "Stop" (never SubagentStop, never a missing event name);
#   - stop_hook_active is true, so this hook has already blocked once and the agent has seen why;
#   - the input carries no agent_id and no agent_type (it is not a subagent);
#   - an sbt JVM (a java process running sbt-launch) has this project as its working directory,
#     confirmed through lsof. Without lsof, or with no such process, the exemption does not apply.
# Even then the stale state is reported: the hook prints a systemMessage that names the running
# sbt process and the newer sources, and the phase is not done until sbt check passes.
# SubagentStop is always strict: a subagent cannot end with a missing or stale marker.
# Without jq, or with unreadable input, the hook is strict.
set -u

project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project_dir" || { echo "verify-tests-ran: cannot enter the project directory. Stop is blocked." >&2; exit 2; }

marker=".claude/.last-test-run"

input=""
[ -t 0 ] || input=$(cat)
event=""; active="false"; agent_id=""; agent_type=""
if [ -n "$input" ] && command -v jq >/dev/null 2>&1; then
  event=$(printf '%s' "$input" | jq -r '.hook_event_name // empty' 2>/dev/null) || event=""
  active=$(printf '%s' "$input" | jq -r 'if .stop_hook_active == true then "true" else "false" end' 2>/dev/null) || active="false"
  agent_id=$(printf '%s' "$input" | jq -r '.agent_id // empty' 2>/dev/null) || agent_id="x"
  agent_type=$(printf '%s' "$input" | jq -r '.agent_type // empty' 2>/dev/null) || agent_type="x"
fi

# Prints the PIDs of sbt JVMs whose working directory is this project. Prints nothing if lsof is
# unavailable (strict). A shell whose command line merely contains "sbt-launch" is not a java
# process and is not counted.
sbt_jvms_in_project() {
  local here pid exe args cwd
  command -v lsof >/dev/null 2>&1 || return 0
  here=$(pwd -P)
  ps -axo pid=,args= 2>/dev/null | while read -r pid exe args; do
    case "${exe##*/}" in java) ;; *) continue ;; esac
    case "$args" in *sbt-launch*|*xsbt.boot.Boot*) ;; *) continue ;; esac
    cwd=$(lsof -a -p "$pid" -d cwd -Fn 2>/dev/null | sed -n 's/^n//p' | head -1)
    [ -n "$cwd" ] || continue
    cwd=$( (cd "$cwd" 2>/dev/null && pwd -P) || printf '%s' "$cwd")
    [ "$cwd" = "$here" ] && echo "$pid"
  done
}

# $1 = a one-line description of the unproven state. Exits 0 with a reported warning if the scoped
# wait exemption applies; returns otherwise.
main_session_wait_exemption() {
  local pids msg
  [ "$event" = "Stop" ] || return 0
  [ "$active" = "true" ] || return 0
  [ -z "$agent_id" ] && [ -z "$agent_type" ] || return 0
  pids=$(sbt_jvms_in_project | tr '\n' ' ' | sed 's/ $//')
  [ -n "$pids" ] || return 0
  msg="verify-tests-ran: main-session stop allowed while sbt (pid $pids) runs in this project. NOT VERIFIED: $1 The phase is not done until sbt check passes and writes the marker. Subagent stops stay strict."
  jq -cn --arg m "$msg" '{systemMessage: $m}'
  echo "$msg" >&2
  exit 0
}

sources=$(find . \( -name .git -o -name target -o -name node_modules \) -prune -o \( -name '*.scala' -o -name '*.sbt' \) -type f -print 2>/dev/null)
[ -n "$sources" ] || exit 0

if [ ! -f "$marker" ]; then
  count=$(printf '%s\n' "$sources" | wc -l | tr -d ' ')
  main_session_wait_exemption "$count Scala or sbt source file(s) exist, but $marker is missing."
  echo "BLOCKED by verify-tests-ran: $count Scala or sbt source file(s) exist, but $marker is missing." >&2
  echo "Run: sbt check. Its markTestRun step writes the marker only after tests pass. Then end the session again." >&2
  echo "If sbt check fails, report STATUS FAILED with the failing output. Do not end the session silently." >&2
  echo "Main session only: if a subagent or a background job is running sbt in this project, do not start a second sbt. Wait for it; a repeated stop is allowed while that sbt JVM runs (docs/agents.md section 16)." >&2
  exit 2
fi

newer=$(find . \( -name .git -o -name target -o -name node_modules \) -prune -o \( -name '*.scala' -o -name '*.sbt' \) -type f -newer "$marker" -print 2>/dev/null | head -5)
if [ -n "$newer" ]; then
  main_session_wait_exemption "source files changed after the last passing test marker: $(printf '%s' "$newer" | tr '\n' ' ')"
  echo "BLOCKED by verify-tests-ran: source files changed after the last passing test marker:" >&2
  printf '%s\n' "$newer" | sed 's/^/  /' >&2
  echo "Run: sbt check. Then end the session again." >&2
  echo "Main session only: if a subagent or a background job is running sbt in this project, do not start a second sbt. Wait for it; a repeated stop is allowed while that sbt JVM runs (docs/agents.md section 16)." >&2
  exit 2
fi

exit 0
