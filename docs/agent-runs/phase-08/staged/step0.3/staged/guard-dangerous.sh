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
#
# Two narrowings keep the text match from refusing inert text (docs/agents.md sections 10 and 14):
#   H1 inert data heredoc: a Bash command that is exactly one `cat > FILE <<'TAG'` (or `>>`,
#      or `cat <<'TAG' > FILE`) with a quoted delimiter, whose first line equal to TAG is its
#      last non-blank line, and which contains no control character other than tab and newline,
#      writes the body as data. The body is not executed or expanded (probed under /bin/bash and
#      /bin/zsh), so every rule below is applied to the header line only. Any other shape
#      (unquoted delimiter, a pipe, a second command, text after the terminator, a CR, NUL or
#      other control character anywhere) is checked in full.
#   S1-b exemptions, Bash only: the code idioms sys.env.<member>, process.env.<NAME> and the
#      host in ://docs.aws.amazon.com are rewritten before the S1 match. The S1 pattern itself
#      is unchanged, so every other .env. and .aws match is kept.
# Variables are not resolved. A $NAME write target stays unresolved and fails closed.
# Escapes are not decoded. A write target with a backslash, or one quoted as $'...' or $"...",
# fails closed (D8 and D9).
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

nl=$'\n'
ws=$' \t'

# H1: prints the header line and returns 0 if $1 is an inert data heredoc; returns 1 otherwise.
# Matches the shell semantics observed on 2026-11-10 under /bin/bash 3.2 and /bin/zsh 5.9 (also
# through the Bash tool's zsh eval wrapper): only a line exactly equal to the delimiter ends the
# body (a trailing or leading space or tab does not), lines after it are executed, and a quoted
# delimiter suppresses all expansion in the body. A CR, VT or other control character next to the
# delimiter becomes part of the delimiter word, and zsh does not end the body at a delimiter
# followed by NUL while bash does. The caller therefore applies H1 only when the command has no
# control character other than tab and newline, and the header allows only space and tab.
data_heredoc_header() {
  local all="$1" first rest tag="" line found=0 t
  local tgt='[A-Za-z0-9_./~+,:@%=-]+'
  local tq="'([A-Za-z_][A-Za-z0-9_]*)'|\"([A-Za-z_][A-Za-z0-9_]*)\""
  local re1="^[${ws}]*cat[${ws}]*>>?[${ws}]*${tgt}[${ws}]+<<[${ws}]*(${tq})[${ws}]*\$"
  local re2="^[${ws}]*cat[${ws}]*<<[${ws}]*(${tq})[${ws}]*>>?[${ws}]*${tgt}[${ws}]*\$"
  case "$all" in *"$nl"*) ;; *) return 1 ;; esac
  first="${all%%"$nl"*}"
  rest="${all#*"$nl"}"
  if [[ "$first" =~ $re1 ]] || [[ "$first" =~ $re2 ]]; then
    tag="${BASH_REMATCH[2]}${BASH_REMATCH[3]}"
  fi
  [ -n "$tag" ] || return 1
  while IFS= read -r line || [ -n "$line" ]; do
    if [ "$found" -eq 0 ]; then
      [ "$line" = "$tag" ] && found=1
    else
      t="${line//[$ws]/}"
      [ -z "$t" ] || return 1
    fi
  done <<EOF
$rest
EOF
  [ "$found" -eq 1 ] || return 1
  printf '%s' "$first"
}

scan="$text"
if [ "$tool" = "Bash" ]; then
  # Count control characters other than tab and newline in the raw command; any jq failure
  # counts as present, so H1 is not applied.
  ctl=$(printf '%s' "$input" | jq -r '[.tool_input.command // "" | explode[] | select((. < 32 and . != 9 and . != 10) or . == 127)] | length' 2>/dev/null) || ctl=1
  if [ "$ctl" = "0" ] && hdr=$(data_heredoc_header "$text"); then scan="$hdr"; fi
fi
cmd=$(printf '%s' "$scan" | tr '[:upper:]' '[:lower:]')

# S1-b exemptions (Bash only). Case-sensitive idioms first, on the original text:
#   sys.env.<member> (Scala), with <member> one of the listed Map methods, and
#   process.env.<NAME> (JavaScript), with an upper-case NAME;
# each must not follow a path or name character, so ./sys.env.get and a.process.env.X still match.
# Then, on the lower-cased text, the host in ://docs.aws.amazon.com followed by / : ? # a quote,
# a space or the end. System.getenv needs no exemption: the S1 pattern never matched it.
s1cmd="$cmd"
if [ "$tool" = "Bash" ]; then
  s1cmd=$(printf '%s' "$scan" | sed -E \
    -e 's#(^|[^A-Za-z0-9_/~.-])sys\.env\.(get|getOrElse|contains|apply|keys|keySet|toMap|toList|toSeq|iterator|filter|filterKeys|map|foreach|collect|find|lift|isDefinedAt|view|head)([^A-Za-z0-9_]|$)#\1sys_env_\2\3#g' \
    -e 's#(^|[^A-Za-z0-9_/~.-])process\.env\.([A-Z_][A-Z0-9_]*)([^A-Za-z0-9_.]|$)#\1process_env_\2\3#g' \
    | tr '[:upper:]' '[:lower:]' \
    | sed -E -e "s,://docs\\.aws\\.amazon\\.com([/:?#\"' ]|\$),://docs_aws_amazon_com\\1,g")
fi

# S1: secret files, key material, credential stores, Terraform state, secret directories (all tools)
SECRET_RE='(^|[^a-z0-9_])\.env([^a-z0-9_]|$)|\.env\.|\.tfstate|\.pem([^a-z0-9]|$)|\.p12([^a-z0-9]|$)|\.pfx([^a-z0-9]|$)|\.jks([^a-z0-9]|$)|\.key([^a-z0-9]|$)|id_rsa|id_ed25519|\.aws([^a-z0-9_]|$)|\.ssh([^a-z0-9_]|$)|(^|[^a-z0-9_])secrets/|\.netrc|(^|/)credentials([^a-z0-9]|$)|\.gnupg([^a-z0-9_]|$)|\.kube/config|\.docker/config'
if printf '%s\n' "$s1cmd" | grep -E -q -- "$SECRET_RE"; then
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
# or under $CLAUDE_PROJECT_DIR, ~/ or $HOME/ resolving into the project, or the absolute project
# directory. A path such as /Users/x/.claude/projects/... is outside the project and is not
# constitutional. Variables are never resolved: an unresolved $variable target fails closed.
# Rules, per command segment (split on newline, ;, &&, ||, |):
#   cp, install: blocked only if the destination (last argument, or any -t form) is constitutional
#                or cannot be parsed (unresolved $variable). A constitutional source is allowed.
#   redirects (> >>) and tee: blocked if the target is constitutional or unparsable ($variable).
#   sed -i, perl -i, mv, rm, chmod, touch: blocked if any argument is constitutional.
#   cd or pushd into a constitutional directory, plus any write verb: blocked.
#   command substitution, backticks, process substitution, plus a constitutional path and a write verb
#   anywhere: blocked (ambiguous, fail closed).
#   ANSI-C $'...' and $"..." quoting is unwrapped first, so a quoted verb such as $'cp' is seen as cp.
#   The unwrap leaves a marker byte (\037) in the token, and escapes are never decoded:
#     - a redirect target, cp or install destination, or tee argument that carries a backslash or
#       the marker (it was $'...' or $"..." quoted) is unparsable and fails closed;
#     - an ANSI-C escape token (marker plus backslash, for example $'\056claude') in a segment
#       makes mv, rm, chmod, touch, sed -i, perl -i and cp -t fail closed, counts as a constitutional
#       cd target, and blocks the segment if it also names a protected path, or if the segment has
#       two such tokens (an escaped verb with an escaped operand);
#     - backslashes and the marker are removed before verb and path matching, so \cp, c\p and
#       \.claude are seen as cp, cp and .claude, as the shell sees them.
#   Redirects to /dev/null, /dev/stdout, /dev/stderr and fd duplications (2>&1) are not write verbs
#   for the last two rules.
d8_proj=$(printf '%s' "${CLAUDE_PROJECT_DIR:-$(pwd)}" | tr '[:upper:]' '[:lower:]')
d8_proj="${d8_proj%/}"
d8_home=$(printf '%s' "${HOME:-}" | tr '[:upper:]' '[:lower:]')
d8_home="${d8_home%/}"

# Marker left by the ANSI-C unwrap in path_write_violation (octal 037, unit separator).
amark=$'\037'

# 0 if a write target cannot be read as a literal path: it carries a backslash, or it was
# $'...' or $"..." quoted (marker). Escapes are never decoded, so such a target fails closed.
unparsable() {
  case "$1" in
    *'\'*|*"$amark"*) return 0 ;;
  esac
  return 1
}

# 0 if the token is an ANSI-C escape: it was $'...' quoted (marker) and carries a backslash.
ansi_esc() {
  case "$1" in
    *"$amark"*) case "$1" in *'\'*) return 0 ;; esac ;;
  esac
  return 1
}

# Sets path_rel to the argument normalized relative to the project: the unwrap marker and
# backslashes are removed (shell quote removal), then parentheses, leading ./ and ../,
# $claude_project_dir/, ~/ and $home/ (as the real home), and the absolute project prefix are
# stripped, and a trailing / is removed.
path_rel_of() {
  local t="$1"
  t="${t//"$amark"/}"; t="${t//\\/}"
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
  if [ -n "$d8_home" ]; then
    case "$t" in
      '~/'*) t="$d8_home/${t#\~/}" ;;
      '$home/'*) t="$d8_home/${t#\$home/}" ;;
      '${home}/'*) t="$d8_home/${t#\$\{home\}/}" ;;
    esac
  fi
  if [ -n "$d8_proj" ]; then
    case "$t" in
      "$d8_proj"/*) t="${t#"$d8_proj"/}" ;;
    esac
  fi
  path_rel="${t%/}"
}

d8_is_const() {
  path_rel_of "$1"
  case "$path_rel" in
    claude.md|docs/agents.md|.mcp.json|.claude|.claude/*) return 0 ;;
  esac
  case "$path_rel" in
    */../*) case "$path_rel" in *claude*|*agents.md*|*.mcp.json*) return 0 ;; esac ;;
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
  local norm seg i j n t base rest last tflag nargs anyconst allconst cdconst escseg writere re amb cw
  re='^[0-9]*&?>>?\|?(.*)$'
  writere='(^|[^a-z0-9_])(cp|mv|rm|tee|touch|chmod|install|sed|perl|dd|ln|rsync)([^a-z0-9_]|$)|>'
  amb=0
  case "$cmd" in
    *'$('*|*'`'*|*'<('*|*'>('*) amb=1 ;;
  esac
  # $'...' (ANSI-C) and $"..." quoting: replace the $ with the marker inside the quotes, so a
  # quoted verb such as $'cp' is seen as cp, while a quoted target stays recognizable as unparsable.
  norm=$(printf '%s\n' "$cmd" | sed -e "s/\\\$'/'${amark}/g" -e "s/\\\$\"/\"${amark}/g" | tr -d "\"'" | sed -e 's/\${claude_project_dir}/$claude_project_dir/g' -e 's/&&/\n/g' -e 's/||/\n/g' -e 's/;/\n/g' -e 's/|/\n/g' -e 's/ & /\n/g')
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
    escseg=0
    for ((i = 0; i < n; i++)); do
      if "$pred" "${toks[$i]}"; then anyconst=1; allconst=1; fi
      if ansi_esc "${toks[$i]}"; then escseg=$((escseg + 1)); fi
    done
    # ANSI-C escapes are never decoded: an escape next to a protected path, or two escapes
    # (for example an escaped verb and an escaped operand), fail closed.
    if [ "$escseg" -gt 0 ] && [ "$anyconst" -eq 1 ]; then return 0; fi
    if [ "$escseg" -gt 1 ]; then return 0; fi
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
        if unparsable "$rest"; then return 0; fi
        case "$rest" in
          *'$'*) return 0 ;;
        esac
      fi
    done
    # verbs, at any position in the segment
    for ((i = 0; i < n; i++)); do
      base="${toks[$i]//"$amark"/}"; base="${base//\\/}"
      base="${base##*/}"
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
          if [ "$tflag" -eq 1 ] && { [ "$anyconst" -eq 1 ] || [ "$escseg" -gt 0 ]; }; then return 0; fi
          if [ "$nargs" -gt 0 ]; then
            if "$pred" "$last"; then return 0; fi
            if unparsable "$last"; then return 0; fi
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
            if unparsable "$t"; then return 0; fi
            case "$t" in
              *'$'*|*'`'*) return 0 ;;
            esac
          done
          ;;
        mv|rm|chmod|touch)
          if [ "$anyconst" -eq 1 ] || [ "$escseg" -gt 0 ]; then return 0; fi
          ;;
        sed|perl)
          for ((j = i + 1; j < n; j++)); do
            t="${toks[$j]}"
            if [[ "$t" =~ ^-[a-z]*i ]] || [ "$t" = "--in-place" ]; then
              if [ "$anyconst" -eq 1 ] || [ "$escseg" -gt 0 ]; then return 0; fi
            fi
          done
          ;;
        cd|pushd)
          for ((j = i + 1; j < n; j++)); do
            if "$pred" "${toks[$j]}" || ansi_esc "${toks[$j]}"; then cdconst=1; fi
          done
          ;;
      esac
    done
  done <<EOF
$norm
EOF
  cw=$(printf '%s\n' "$cmd" | sed -E -e 's#[0-9]*>>?[[:space:]]*/dev/(null|stdout|stderr)([[:space:];&|)]|$)# \2#g' -e 's#[0-9]*>&[0-9-]+# #g')
  if [ "$cdconst" -eq 1 ] && printf '%s\n' "$cw" | grep -E -q "$writere"; then return 0; fi
  if [ "$amb" -eq 1 ] && [ "$allconst" -eq 1 ] && printf '%s\n' "$cw" | grep -E -q "$writere"; then return 0; fi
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
