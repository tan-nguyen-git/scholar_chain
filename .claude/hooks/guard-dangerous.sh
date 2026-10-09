#!/bin/bash
# guard-dangerous.sh
# PreToolUse hook for Bash, Read, Grep, and Glob.
#
# Floor invariants enforced here (docs/agents.md section 13):
#   dangerous-command guard, secret-read denial, Terraform apply and destroy denial,
#   destructive AWS denial (including EMR termination and scale-out), force-push denial,
#   recursive delete denial, test-marker tamper denial, sudo denial,
#   constitutional writes through Bash by any agent other than factory-engineer (D8), and
#   writes through Bash under scripts/ by any agent other than infra-engineer (D9).
#
# Exit 2 blocks the tool call and returns stderr to the agent. Exit 0 allows the call.
# Matching is text based and deliberately broad: a command that only mentions a blocked
# form (for example inside echo) is blocked. This is intended.
# settings.json deny rules are the second layer and do not replace this hook.
# Identity is read from the hook input field agent_type (UNVERIFIED until probe 7).
set -u

deny() {
  echo "BLOCKED by guard-dangerous [$1]: $2" >&2
  echo "Route: $3" >&2
  echo "This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence." >&2
  exit 2
}

if ! command -v jq >/dev/null 2>&1; then
  echo "BLOCKED by guard-dangerous: jq is not installed, so tool input cannot be inspected. Install jq and retry." >&2
  exit 2
fi

input=$(cat)
tool=$(printf '%s' "$input" | jq -r '.tool_name // empty')
agent=$(printf '%s' "$input" | jq -r '.agent_type // empty')

case "$tool" in
  Bash) text=$(printf '%s' "$input" | jq -r '.tool_input.command // empty') ;;
  Read) text=$(printf '%s' "$input" | jq -r '.tool_input.file_path // empty') ;;
  Grep) text=$(printf '%s' "$input" | jq -r '[(.tool_input.path // ""), (.tool_input.glob // "")] | join(" ")') ;;
  Glob) text=$(printf '%s' "$input" | jq -r '[(.tool_input.path // ""), (.tool_input.pattern // "")] | join(" ")') ;;
  *) exit 0 ;;
esac
[ -n "$text" ] || exit 0
cmd=$(printf '%s' "$text" | tr '[:upper:]' '[:lower:]')

# S1: secret files, key material, credential stores, Terraform state, secret directories (all tools)
SECRET_RE='(^|[^a-z0-9_])\.env([^a-z0-9_]|$)|\.env\.|\.tfstate|\.pem([^a-z0-9]|$)|\.p12([^a-z0-9]|$)|\.pfx([^a-z0-9]|$)|\.jks([^a-z0-9]|$)|\.key([^a-z0-9]|$)|id_rsa|id_ed25519|\.aws([^a-z0-9_]|$)|\.ssh([^a-z0-9_]|$)|(^|[^a-z0-9_])secrets/|\.netrc|(^|/)credentials([^a-z0-9]|$)|\.gnupg([^a-z0-9_]|$)|\.kube/config|\.docker/config'
if printf '%s\n' "$cmd" | grep -E -q -- "$SECRET_RE"; then
  deny "S1-secret-read" "the request references a .env file, key, credential store, Terraform state, or secret directory" "No agent reads secret material. Use approved local placeholders (docs/agents.md section 12) or ask the human architect."
fi

[ "$tool" = "Bash" ] || exit 0

# S2: retrieval of secret values
if printf '%s\n' "$cmd" | grep -E -q 'aws[[:space:]]+secretsmanager[[:space:]]+get-secret-value|aws[[:space:]]+ssm[[:space:]]+get-parameters?([^a-z0-9-]|$).*--with-decryption'; then
  deny "S2-secret-value" "reading secret values from Secrets Manager or SSM is denied to every agent" "infra-engineer designs the secret wiring in Terraform. The human architect handles any secret value."
fi

# D1: Terraform apply and destroy, any wrapper, any position
if printf '%s\n' "$cmd" | grep -E -q '(^|[^a-z0-9_-])(terraform|tofu)([[:space:]].*)?[[:space:]](apply|destroy)([^a-z0-9_-]|$)'; then
  deny "D1-terraform-apply-destroy" "terraform apply and terraform destroy are denied to every agent" "infra-engineer authors and plans. The human architect runs apply through the path in docs/agents.md section 7."
fi

# D2: force push, mirror push, and remote branch deletion
if printf '%s\n' "$cmd" | grep -E -q 'git[[:space:]]+push([[:space:]].*)?[[:space:]](--force[a-z-]*|-[a-z]*f[a-z]*|\+[^[:space:]]+|--mirror|--delete|:[^[:space:]]+)([[:space:]]|$)'; then
  deny "D2-force-push" "force push, mirror push, and remote branch deletion are denied to every agent" "The human architect performs any history rewrite. Agents never push history rewrites."
fi

# D3: destructive local git operations
if printf '%s\n' "$cmd" | grep -E -q 'git[[:space:]]+(reset[[:space:]]+--hard|clean([[:space:]]|$)|checkout[[:space:]]+(--[[:space:]]|\.([[:space:]]|$))|restore[[:space:]]+(--worktree[[:space:]]+)?\.([[:space:]]|$)|branch[[:space:]]+-d|tag[[:space:]]+-d|stash[[:space:]]+(drop|clear))'; then
  deny "D3-destructive-git" "commands that discard work or history are denied" "Return BLOCKED-ON to the orchestrator. Discarding work needs human approval."
fi

# D4: recursive or bulk deletion
if printf '%s\n' "$cmd" | grep -E -q '(^|[^a-z0-9_])rm[[:space:]]+([^;&|]*[[:space:]])?(-[a-z]*r[a-z]*|--recursive)([[:space:]]|$)|find[[:space:]][^;&|]*-delete|(^|[^a-z0-9_])(shred|mkfs)([^a-z0-9_]|$)|dd[[:space:]]+if='; then
  deny "D4-recursive-delete" "recursive deletion, find -delete, shred, mkfs, and dd are denied" "Build output is removed with sbt clean. Any other deletion of data is data destruction and needs human approval (docs/agents.md section 7)."
fi

# D5: privilege escalation
if printf '%s\n' "$cmd" | grep -E -q '(^|[^a-z0-9_])sudo([[:space:]]|$)'; then
  deny "D5-privilege" "sudo is denied to every agent" "Ask the human architect to run the privileged step."
fi

# D6: destructive AWS CLI (S3 removal, delete/terminate/remove/cancel/disable/schedule-key-deletion/batch-delete, EMR termination and scale-out)
if printf '%s\n' "$cmd" | grep -E -q 'aws[[:space:]]+s3[[:space:]]+(rm|rb)([^a-z0-9]|$)|aws[[:space:]]+s3api[[:space:]]+delete-|aws[[:space:]]+[a-z0-9-]+[[:space:]]+(delete|terminate|remove|cancel|disable|schedule-key|deregister|batch-delete|purge|destroy|revoke|detach|set-termination|modify-instance|add-instance|scale|rb|rm)([^a-z0-9]|$)'; then
  deny "D6-destructive-aws" "destructive AWS operations are denied to every agent: S3 removal, delete-*, terminate, remove, cancel, disable, schedule-key-deletion, batch-delete, and EMR termination or scale-out" "infra-engineer changes the Terraform definition. The human architect approves any data-destroying or cost-bearing action (docs/agents.md section 7)."
fi

# D7: tampering with the test marker outside sbt markTestRun
if printf '%s\n' "$cmd" | grep -E -q '(>>?|(^|[^a-z0-9_])(tee|touch|cp|mv|rm|dd)[[:space:]]|sed[[:space:]]+-i)[^;&|]*last-test-run'; then
  deny "D7-test-marker" "the test marker .claude/.last-test-run is written only by sbt markTestRun after tests pass" "build-engineer owns the markTestRun task. Run sbt check."
fi

# D8: constitutional files written through Bash (factory-engineer only)
# Constitutional paths: CLAUDE.md, docs/agents.md, .mcp.json, and .claude/ relative to the project,
# or under $CLAUDE_PROJECT_DIR (or the absolute project directory). A path such as
# /Users/x/.claude/projects/... is outside the project and is not constitutional.
# Rules, per command segment (split on newline, ;, &&, ||, |):
#   cp, install: blocked only if the destination (last argument, or any -t form) is constitutional
#                or cannot be parsed (unresolved $variable). A constitutional source is allowed.
#   redirects (> >>) and tee: blocked if the target is constitutional (redirect: or unparsable).
#   sed -i, perl -i, mv, rm, chmod, touch: blocked if any argument is constitutional.
#   cd or pushd into a constitutional directory, plus any write verb: blocked.
#   command substitution, backticks, process substitution, plus a constitutional path and a write verb
#   anywhere: blocked (ambiguous, fail closed).
d8_proj=$(printf '%s' "${CLAUDE_PROJECT_DIR:-$(pwd)}" | tr '[:upper:]' '[:lower:]')
d8_proj="${d8_proj%/}"

# Sets path_rel to the argument normalized relative to the project: parentheses, leading ./ and ../,
# $claude_project_dir/, and the absolute project prefix are stripped, and a trailing / is removed.
path_rel_of() {
  local t="$1"
  t="${t#(}"; t="${t%)}"
  while :; do
    case "$t" in
      ./*) t="${t#./}" ;;
      ../*) t="${t#../}" ;;
      *) break ;;
    esac
  done
  case "$t" in
    '$claude_project_dir'/*) t="${t#\$claude_project_dir/}" ;;
  esac
  if [ -n "$d8_proj" ]; then
    case "$t" in
      "$d8_proj"/*) t="${t#"$d8_proj"/}" ;;
    esac
  fi
  path_rel="${t%/}"
}

d8_is_const() {
  local t="$1"
  t="${t#(}"; t="${t%)}"
  while :; do
    case "$t" in
      ./*) t="${t#./}" ;;
      ../*) t="${t#../}" ;;
      *) break ;;
    esac
  done
  case "$t" in
    '$claude_project_dir'/*) t="${t#\$claude_project_dir/}" ;;
  esac
  if [ -n "$d8_proj" ]; then
    case "$t" in
      "$d8_proj"/*) t="${t#"$d8_proj"/}" ;;
    esac
  fi
  t="${t%/}"
  case "$t" in
    claude.md|docs/agents.md|.mcp.json|.claude|.claude/*) return 0 ;;
  esac
  case "$t" in
    */../*) case "$t" in *claude*|*agents.md*|*.mcp.json*) return 0 ;; esac ;;
  esac
  return 1
}

# D9 predicate: scripts/ or scripts/** relative to the project, or under $CLAUDE_PROJECT_DIR.
# A path with an inner ../ that mentions scripts is treated as scripts (fail closed).
d9_is_scripts() {
  path_rel_of "$1"
  case "$path_rel" in
    scripts|scripts/*) return 0 ;;
    */../*) case "$path_rel" in *scripts*) return 0 ;; esac ;;
  esac
  return 1
}

# Returns 0 (violation) if the command writes, in a forbidden way, a path for which the
# predicate named in $1 returns 0. D8 uses d8_is_const. D9 uses d9_is_scripts.
# The rules are the D8 rules listed above, applied with that predicate.
path_write_violation() {
  local pred="$1"
  local norm seg i n t base rest last tflag nargs verb anyconst allconst cdconst writere re amb
  re='^[0-9]*&?>>?\|?(.*)$'
  writere='(^|[^a-z0-9_])(cp|mv|rm|tee|touch|chmod|install|sed|perl|dd|ln|rsync)([^a-z0-9_]|$)|>'
  amb=0
  case "$cmd" in
    *'$('*|*'`'*|*'<('*|*'>('*) amb=1 ;;
  esac
  norm=$(printf '%s\n' "$cmd" | tr -d "\"'" | sed -e 's/\${claude_project_dir}/$claude_project_dir/g' -e 's/&&/\n/g' -e 's/||/\n/g' -e 's/;/\n/g' -e 's/|/\n/g' -e 's/ & /\n/g')
  allconst=0
  cdconst=0
  while IFS= read -r seg; do
    set -f
    # shellcheck disable=SC2086
    set -- $seg
    set +f
    [ "$#" -gt 0 ] || continue
    local toks=("$@")
    n=$#
    anyconst=0
    for ((i = 0; i < n; i++)); do
      if "$pred" "${toks[$i]}"; then anyconst=1; allconst=1; fi
    done
    # redirects
    for ((i = 0; i < n; i++)); do
      t="${toks[$i]}"
      if [[ "$t" =~ $re ]]; then
        rest="${BASH_REMATCH[1]}"
        if [ -z "$rest" ]; then
          if [ $((i + 1)) -lt "$n" ]; then rest="${toks[$((i + 1))]}"; else return 0; fi
        fi
        case "$rest" in
          '&'*) continue ;;
        esac
        if "$pred" "$rest"; then return 0; fi
        case "$rest" in
          *'$'*) return 0 ;;
        esac
      fi
    done
    # verbs, at any position in the segment
    for ((i = 0; i < n; i++)); do
      base="${toks[$i]##*/}"
      case "$base" in
        cp|install)
          tflag=0; nargs=0; last=""
          for ((j = i + 1; j < n; j++)); do
            t="${toks[$j]}"
            if [[ "$t" =~ $re ]]; then
              if [ -z "${BASH_REMATCH[1]}" ]; then j=$((j + 1)); fi
              continue
            fi
            case "$t" in
              -t*|--target-directory*) tflag=1; continue ;;
              -*) continue ;;
            esac
            nargs=$((nargs + 1)); last="$t"
          done
          if [ "$tflag" -eq 1 ] && [ "$anyconst" -eq 1 ]; then return 0; fi
          if [ "$nargs" -gt 0 ]; then
            if "$pred" "$last"; then return 0; fi
            case "$last" in
              *'$'*|*'`'*) return 0 ;;
            esac
          fi
          ;;
        tee)
          for ((j = i + 1; j < n; j++)); do
            t="${toks[$j]}"
            case "$t" in -*) continue ;; esac
            if "$pred" "$t"; then return 0; fi
          done
          ;;
        mv|rm|chmod|touch)
          if [ "$anyconst" -eq 1 ]; then return 0; fi
          ;;
        sed|perl)
          verb="$base"
          for ((j = i + 1; j < n; j++)); do
            t="${toks[$j]}"
            if [[ "$t" =~ ^-[a-z]*i ]] || [ "$t" = "--in-place" ]; then
              if [ "$anyconst" -eq 1 ]; then return 0; fi
            fi
          done
          ;;
        cd|pushd)
          for ((j = i + 1; j < n; j++)); do
            if "$pred" "${toks[$j]}"; then cdconst=1; fi
          done
          ;;
      esac
    done
  done <<EOF
$norm
EOF
  if [ "$cdconst" -eq 1 ] && printf '%s\n' "$cmd" | grep -E -q "$writere"; then return 0; fi
  if [ "$amb" -eq 1 ] && [ "$allconst" -eq 1 ] && printf '%s\n' "$cmd" | grep -E -q "$writere"; then return 0; fi
  return 1
}

d8_violation() { path_write_violation d8_is_const; }

if d8_violation; then
  if [ "$agent" != "factory-engineer" ]; then
    deny "D8-constitution-bash-write" "a Bash write to a constitutional file is allowed only for factory-engineer" "factory-engineer, through the orchestrator, after human ratification and a session restart."
  fi
fi

# D9: writes under scripts/ through Bash (infra-engineer only)
# Same rules as D8, with scripts/ and scripts/** (relative to the project, or under
# $CLAUDE_PROJECT_DIR) as the protected paths. Executing a script (./scripts/x.sh,
# bash scripts/x.sh) is not a write and is not blocked here; the settings ask list governs it.
# A cp or install with a scripts/ source and a non-scripts destination is allowed.
# Depends on agent_type, like D8. Without agent_type, every Bash write to scripts/ is blocked.
d9_violation() { path_write_violation d9_is_scripts; }

if d9_violation; then
  if [ "$agent" != "infra-engineer" ]; then
    deny "D9-scripts-bash-write" "a Bash write under scripts/ is allowed only for infra-engineer" "infra-engineer authors and changes scripts under scripts/ (docs/agents.md section 3). Return BLOCKED-ON OWNER: infra-engineer."
  fi
fi

exit 0
