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
#   1. sbt, when build.sbt exists and sbt is on PATH:
#        sbt --batch "<project>/scalafmtOnly <absolute path>"
#      <project> is the sbt project whose base directory contains the file, read from the
#      `lazy val <id> = project .in(file("<dir>"))` declarations in build.sbt. A file under no
#      module base (build.sbt, project/*.sbt, project/*.scala, any other path) uses the first
#      declared project whose base is not the build root. The root project is never used,
#      because it aggregates every module: an unscoped or root-scoped scalafmtOnly runs once per
#      aggregated project, resolves a relative path against each project's own base directory,
#      fails in all but one ("Failed to read .../modules/<x>/modules/..."), and leaves empty
#      directories behind. The path is passed absolute, so every project resolves it to the same
#      existing file and no directory is ever created. The scalafmt configuration is the
#      build-level .scalafmt.conf, and its fileOverride rules pick the dialect from the path
#      (scala3, scala212 for project/*.scala, sbt1 for *.sbt), so the project choice does not
#      change the result.
#   2. scalafmt CLI with .scalafmt.conf (only when sbt is not available).
#
# Exit 2 ("Formatting NOT confirmed") when:
#   - the file is missing after the write;
#   - no formatter is available;
#   - another sbt process is running in this project directory (two sbt instances on one build
#     contend for the build's target and server files; run `sbt fmt` after it finishes);
#   - no non-aggregating sbt project can be read from build.sbt;
#   - sbt or scalafmt exits non-zero (for example, a syntax error in the file).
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
project_dir="${project_dir%/}"
cd "$project_dir" || { echo "format-scala: cannot enter the project directory. Formatting was NOT applied." >&2; exit 2; }

case "$file" in
  /*) abs="$file" ;;
  *)  abs="$project_dir/${file#./}" ;;
esac

if [ ! -f "$abs" ]; then
  echo "format-scala: $file does not exist after the write. Formatting was NOT applied." >&2
  exit 2
fi

case "$abs" in
  "$project_dir"/*) rel="${abs#"$project_dir"/}" ;;
  *) rel="$abs" ;;
esac

# Prints the PIDs of sbt launcher processes whose working directory is this project.
# If lsof is unavailable, every sbt launcher process is reported (fail closed).
sbt_in_project() {
  local here pid cwd
  here=$(cd "$project_dir" && pwd -P)
  for pid in $(pgrep -f 'sbt-launch' 2>/dev/null); do
    if command -v lsof >/dev/null 2>&1; then
      cwd=$(lsof -a -p "$pid" -d cwd -Fn 2>/dev/null | sed -n 's/^n//p' | head -1)
      [ -n "$cwd" ] || continue
      cwd=$( (cd "$cwd" 2>/dev/null && pwd -P) || printf '%s' "$cwd")
      [ "$cwd" = "$here" ] && echo "$pid"
    else
      echo "$pid"
    fi
  done
}

if [ -f build.sbt ] && command -v sbt >/dev/null 2>&1; then
  busy=$(sbt_in_project)
  if [ -n "$busy" ]; then
    echo "format-scala: another sbt process is running in this project (pid $(printf '%s' "$busy" | tr '\n' ' '| sed 's/ $//')). Formatting of $rel was NOT confirmed. Run 'sbt fmt' after that sbt finishes; 'sbt check' also verifies formatting." >&2
    exit 2
  fi

  # id|base pairs from build.sbt: `lazy val <id> = project` followed by `.in(file("<base>"))`.
  projects=$(awk '
    match($0, /^[[:space:]]*lazy[[:space:]]+val[[:space:]]+[A-Za-z0-9_]+[[:space:]]*=[[:space:]]*project/) {
      s = $0; sub(/^[[:space:]]*lazy[[:space:]]+val[[:space:]]+/, "", s); sub(/[[:space:]]*=.*/, "", s); id = s
    }
    id != "" && match($0, /\.in\(file\("[^"]*"\)\)/) {
      b = substr($0, RSTART, RLENGTH); sub(/^\.in\(file\("/, "", b); sub(/"\)\)$/, "", b)
      print id "|" b; id = ""
    }
  ' build.sbt)

  target=""
  fallback=""
  best=0
  while IFS='|' read -r id base; do
    [ -n "$id" ] || continue
    base="${base#./}"; base="${base%/}"
    case "$base" in ""|.) continue ;; esac
    [ -n "$fallback" ] || fallback="$id"
    case "$rel" in
      "$base"/*)
        if [ "${#base}" -gt "$best" ]; then best=${#base}; target="$id"; fi
        ;;
    esac
  done <<EOF
$projects
EOF
  [ -n "$target" ] || target="$fallback"
  if [ -z "$target" ]; then
    echo "format-scala: no sbt project other than the build root could be read from build.sbt, so $rel cannot be formatted without running scalafmtOnly once per aggregated project. Formatting was NOT confirmed." >&2
    exit 2
  fi

  task="$target/scalafmtOnly $abs"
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
  if ! scalafmt --config .scalafmt.conf "$abs"; then
    echo "format-scala: scalafmt failed for $rel. Formatting was NOT confirmed." >&2
    exit 2
  fi
  exit 0
fi

echo "format-scala: no formatter is available for $rel. Need build.sbt with sbt on PATH, or scalafmt on PATH with .scalafmt.conf. Formatting was NOT applied." >&2
exit 2
