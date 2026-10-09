#!/bin/bash
# format-scala.sh
# PostToolUse hook for Write, Edit, and MultiEdit.
#
# Formats the edited file when it ends in .scala or .sbt.
# Exits 0 without doing anything for every other file.
# Floor invariant: formatting runs as configured and never silently skips a Scala or sbt file.
# If the file cannot be formatted, the hook exits 2 and reports why.
#
# Formatter order:
#   1. sbt scalafmtOnly or scalafmtSbt, using the scalafmt version pinned by project/plugins.sbt (when build.sbt exists)
#   2. scalafmt CLI with .scalafmt.conf (when sbt is not available)
set -u

if ! command -v jq >/dev/null 2>&1; then
  echo "format-scala: jq is required to read hook input. Install jq and retry." >&2
  exit 2
fi

input=$(cat)
file=$(printf '%s' "$input" | jq -r '.tool_input.file_path // empty')

case "$file" in
  *.scala|*.sbt) ;;
  *) exit 0 ;;
esac

project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project_dir" || { echo "format-scala: cannot enter the project directory. Formatting was NOT applied." >&2; exit 2; }

if [ ! -f "$file" ]; then
  echo "format-scala: $file does not exist after the write. Formatting was NOT applied." >&2
  exit 2
fi

rel="${file#"$project_dir"/}"
rel="${rel#./}"

if [ -f build.sbt ] && command -v sbt >/dev/null 2>&1; then
  case "$rel" in
    *.sbt) task="scalafmtSbt" ;;
    *)     task="scalafmtOnly $rel" ;;
  esac
  out=$(sbt --batch "$task" 2>&1)
  status=$?
  if [ "$status" -ne 0 ]; then
    printf '%s\n' "$out" | tail -40 >&2
    echo "format-scala: 'sbt $task' failed for $rel. Formatting was NOT confirmed. Fix the build or the file and retry." >&2
    exit 2
  fi
  exit 0
fi

if command -v scalafmt >/dev/null 2>&1 && [ -f .scalafmt.conf ]; then
  if ! scalafmt --config .scalafmt.conf "$rel"; then
    echo "format-scala: scalafmt failed for $rel. Formatting was NOT confirmed." >&2
    exit 2
  fi
  exit 0
fi

echo "format-scala: no formatter is available for $rel. Need build.sbt with sbt on PATH, or scalafmt on PATH with .scalafmt.conf. Formatting was NOT applied." >&2
exit 2
