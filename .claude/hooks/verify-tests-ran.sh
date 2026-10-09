#!/bin/bash
# verify-tests-ran.sh
# Stop hook. Blocks the session from ending when Scala or sbt sources exist and the test marker
# is missing or older than the newest source file.
#
# The marker .claude/.last-test-run is written only by sbt markTestRun, and only after tests pass.
# A marker newer than every source file therefore proves a passing run of the current sources.
#
# Exit 0 = the session may stop. Exit 2 = the session cannot stop; stderr goes back to the agent.
# Phase 1 has no Scala or sbt sources and no marker, so this hook exits 0.
set -u

project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project_dir" || { echo "verify-tests-ran: cannot enter the project directory. Stop is blocked." >&2; exit 2; }

marker=".claude/.last-test-run"

sources=$(find . \( -name .git -o -name target -o -name node_modules \) -prune -o \( -name '*.scala' -o -name '*.sbt' \) -type f -print 2>/dev/null)
[ -n "$sources" ] || exit 0

if [ ! -f "$marker" ]; then
  count=$(printf '%s\n' "$sources" | wc -l | tr -d ' ')
  echo "BLOCKED by verify-tests-ran: $count Scala or sbt source file(s) exist, but $marker is missing." >&2
  echo "Run: sbt check. Its markTestRun step writes the marker only after tests pass. Then end the session again." >&2
  echo "If sbt check fails, report STATUS FAILED with the failing output. Do not end the session silently." >&2
  exit 2
fi

newer=$(find . \( -name .git -o -name target -o -name node_modules \) -prune -o \( -name '*.scala' -o -name '*.sbt' \) -type f -newer "$marker" -print 2>/dev/null | head -5)
if [ -n "$newer" ]; then
  echo "BLOCKED by verify-tests-ran: source files changed after the last passing test marker:" >&2
  printf '%s\n' "$newer" | sed 's/^/  /' >&2
  echo "Run: sbt check. Then end the session again." >&2
  exit 2
fi

exit 0
