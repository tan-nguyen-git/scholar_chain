#!/bin/bash
# validate-agent-files.sh
# Validates the agent control plane.
#   - Agent frontmatter: name, description, explicit tools; name equals filename; no ": " in description
#   - Unique agent names
#   - Reviewer tool fence: code-reviewer has no Write, Edit, NotebookEdit, MultiEdit, or Bash
#   - Hooks: executable, bash -n clean, .sh only
#   - Commands: frontmatter with description
#   - JSON: settings.json and .mcp.json parse
#   - Orphans: every agent is named in docs/agents.md, every command path is in docs/agents.md, every hook is in settings.json
#
# Modes:
#   PostToolUse hook (default): reads hook JSON on stdin and validates only after a control-plane file was written.
#   --all: validates everything regardless of stdin. Use this for manual validation.
# Exit 0 = pass. Exit 2 = fail in hook mode (stderr goes to the agent). Exit 1 = fail in --all mode.
set -u

project_dir="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project_dir" || exit 2

mode="${1:-hook}"
if [ "$mode" != "--all" ]; then
  if ! command -v jq >/dev/null 2>&1; then
    echo "validate-agent-files: jq is required to read hook input" >&2
    exit 2
  fi
  written=$(jq -r '.tool_input.file_path // empty')
  case "$written" in
    */.claude/agents/*|*/.claude/hooks/*|*/.claude/commands/*|*/.claude/settings.json|*/.mcp.json|*/CLAUDE.md|*/docs/agents.md) ;;
    .claude/agents/*|.claude/hooks/*|.claude/commands/*|.claude/settings.json|.mcp.json|CLAUDE.md|docs/agents.md) ;;
    *) exit 0 ;;
  esac
fi

fail=0
report() { echo "validate-agent-files: $*" >&2; fail=1; }

has_tool() { # $1 = tools line, $2 = tool name
  case " $(printf '%s' "$1" | tr ',' ' ') " in
    *" $2 "*) return 0 ;;
  esac
  return 1
}

names=""
agent_count=0
for f in .claude/agents/*.md; do
  [ -f "$f" ] || { report "no agent files found under .claude/agents"; break; }
  agent_count=$((agent_count + 1))
  base=$(basename "$f" .md)
  if [ "$(sed -n '1p' "$f")" != "---" ]; then
    report "$f: missing frontmatter opening line"
  fi
  fm=$(awk 'NR==1 && $0=="---" {inb=1; next} inb && $0=="---" {exit} inb {print}' "$f")
  name=$(printf '%s\n' "$fm" | sed -n 's/^name:[[:space:]]*//p' | head -1)
  desc=$(printf '%s\n' "$fm" | sed -n 's/^description:[[:space:]]*//p' | head -1)
  tools=$(printf '%s\n' "$fm" | sed -n 's/^tools:[[:space:]]*//p' | head -1)
  [ -n "$name" ] || report "$f: missing name"
  [ "$name" = "$base" ] || report "$f: name '$name' does not match filename '$base'"
  [ -n "$desc" ] || report "$f: missing description"
  case "$desc" in
    *": "*) report "$f: description contains ': ', which breaks YAML plain scalars. Reword it." ;;
  esac
  [ -n "$tools" ] || report "$f: missing explicit tools field"
  names="$names $name"
  if [ "$name" = "code-reviewer" ]; then
    for t in Write Edit NotebookEdit MultiEdit Bash; do
      if has_tool "$tools" "$t"; then report "$f: reviewer must not have tool $t"; fi
    done
  fi
  if [ -f docs/agents.md ] && ! grep -q -F "\`$name\`" docs/agents.md; then
    report "$f: agent '$name' is not named in docs/agents.md (routing orphan)"
  fi
done

dups=$(printf '%s\n' $names | sort | uniq -d)
[ -z "$dups" ] || report "duplicate agent names: $dups"

hook_count=0
for h in .claude/hooks/*; do
  [ -f "$h" ] || continue
  hook_count=$((hook_count + 1))
  case "$h" in
    *.sh) ;;
    *) report "$h: the hooks directory may contain only .sh scripts"; continue ;;
  esac
  [ -x "$h" ] || report "$h: not executable"
  bash -n "$h" || report "$h: bash -n failed"
  hb=$(basename "$h")
  if ! grep -q -F "$hb" .claude/settings.json 2>/dev/null; then
    report "$h: not referenced from .claude/settings.json (orphan)"
  fi
done

cmd_count=0
for c in .claude/commands/*.md; do
  [ -f "$c" ] || continue
  cmd_count=$((cmd_count + 1))
  [ "$(sed -n '1p' "$c")" = "---" ] || report "$c: missing frontmatter"
  grep -q '^description:' "$c" || report "$c: missing description"
  if [ -f docs/agents.md ] && ! grep -q -F "$c" docs/agents.md; then
    report "$c: command is not listed in docs/agents.md (orphan)"
  fi
done

for j in .claude/settings.json .mcp.json; do
  if [ -f "$j" ]; then
    jq empty "$j" >/dev/null 2>&1 || report "$j: JSON does not parse"
  else
    report "$j: missing"
  fi
done

if [ "$fail" -eq 0 ]; then
  [ "$mode" = "--all" ] && echo "validate-agent-files: OK ($agent_count agents, $hook_count hooks, $cmd_count commands)"
  exit 0
fi
[ "$mode" = "--all" ] && exit 1
exit 2
