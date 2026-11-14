# shellcheck shell=bash
# ScholarChain scripts/lib/experiment-manifest.sh: the input-pairing reader,
# the input status rules and the gate G3 decision of scripts/run-experiment.sh,
# kept here so scripts/tests/run-script-tests.sh tests the same code. Sourced,
# never executed; it runs nothing when sourced.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY). Phase 13 repair round 1
# (findings T1-m3, T1-i4, T3-F7).
#
# API
#   sc_mi_inputs <manifest file>
#     Prints "<path><TAB><sha256 or ->" for every `path:` key. The sha256 is
#     the value of a `sha256:` key at the SAME key column in the SAME mapping,
#     after the path and before the mapping ends. A mapping ends at a line
#     whose key column is left of the path's, or at the next `- ` item of the
#     same sequence. (The Phase 12 reader took the next `sha256:` anywhere
#     before the next `path:`, finding T1-m3.) Matching outer single or double
#     quotes are removed from both values. An empty value is printed as
#     <EMPTY>. A `sha256:` key BEFORE the `path:` key in its mapping is not
#     paired (the path is then listed as not checked); an inline # comment is
#     kept in the value and so fails the checks (fail closed). This is a
#     line-based awk reader for two-space-indented block YAML with scalar
#     values, not a general YAML parser.
#   sc_mi_secret_path <repository-relative path>
#     Returns 0 when the path matches a docs/agents.md section 12 secret
#     pattern (.env files, key files, credential stores, Terraform state and
#     saved plans, secret directories), compared in lower case; 1 otherwise.
#   sc_mi_status <root dir> <path> <sha256 or ->
#     Prints one status: EMPTY-PATH, UNSAFE-PATH, SECRET-PATH-REFUSED,
#     NOT-CHECKED (no sha256 key), BAD-SHA256-VALUE, SYMLINK-REFUSED, MISSING,
#     NOT-A-REGULAR-FILE, MATCH or MISMATCH. Only MATCH and NOT-CHECKED are not
#     failures; MISSING IS a failure (T1-m3: the manifest declares a sha256 for
#     the path, so the file must be present to be checked). SYMLINK-REFUSED
#     covers the file itself AND every intermediate directory of the path
#     (repair round 3, R1-N8): a symbolic link anywhere on the path below
#     <root dir> could lead outside the repository. <root dir> itself is not
#     tested (it is the repository root).
#   sc_mi_is_failure <status>
#     Returns 0 when the status fails the manifest check.
#   sc_mi_g3 <cost_limit_usd or empty> <execution_scope or empty> <manifest file>
#     Prints "PASS <detail>" or "FAIL <detail>" for cloud gate G3 (T3-F7,
#     human decision D5). The manifest key is
#         execution_scope: local_only
#     (top level). Allowed values: local_only, cloud; absent means cloud.
#       cloud (or absent): cost_limit_usd must be above 0 (unchanged).
#       local_only:        cost_limit_usd must be exactly 0, AND the manifest
#                          text must not name a cloud script or an S3 URI
#                          (run-bounded-pipeline.sh, deploy.sh, rollback.sh,
#                          cleanup.sh, plan.sh, s3://). Then G3 PASSES at cost 0.
#     A cost-0 manifest without execution_scope: local_only still FAILS G3.
#     G3 is one gate; --execute stays refused by gate G5 in this revision.

sc_mi_sha256() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | cut -d ' ' -f 1
  else
    sha256sum "$1" | cut -d ' ' -f 1
  fi
}

sc_mi_inputs() {
  awk -v q="'" '
    function strip(v,   f, l) {
      sub(/^[ \t]+/, "", v); sub(/[ \t]+$/, "", v)
      f = substr(v, 1, 1); l = substr(v, length(v), 1)
      if (length(v) >= 2 && f == l && (f == "\"" || f == q)) v = substr(v, 2, length(v) - 2)
      return v
    }
    function flush() {
      if (have) print p "\t" (h == "" ? "-" : h)
      have = 0; p = ""; h = ""; pc = -1
    }
    BEGIN { have = 0; pc = -1 }
    /^[ \t]*$/ { next }
    /^[ \t]*#/ { next }
    {
      line = $0
      match(line, /^ */); ind = RLENGTH
      rest = substr(line, ind + 1)
      dash = 0; kc = ind
      while (substr(rest, 1, 2) == "- ") {
        dash = 1
        rest = substr(rest, 3)
        match(rest, /^ */); kc = kc + 2 + RLENGTH
        rest = substr(rest, RLENGTH + 1)
      }
      if (have) {
        if (kc < pc || (dash && ind < pc)) {
          flush()
        } else if (kc == pc && rest ~ /^sha256:([ \t]|$)/) {
          v = rest; sub(/^sha256:/, "", v); h = strip(v)
          if (h == "") h = "<EMPTY>"
          flush(); next
        }
      }
      if (rest ~ /^path:([ \t]|$)/) {
        flush()
        v = rest; sub(/^path:/, "", v); p = strip(v)
        if (p == "") p = "<EMPTY>"
        have = 1; pc = kc; next
      }
    }
    END { flush() }
  ' "$1"
}

readonly SC_MI_SECRET_RE='(^|/)\.env([^a-z0-9_]|$)|\.env\.|\.tfstate|\.tfplan|(^|/)\.terraform(/|$)|\.pem$|\.p12$|\.pfx$|\.jks$|\.key$|id_rsa|id_ed25519|(^|/)\.aws(/|$)|(^|/)\.ssh(/|$)|(^|/)secrets?/|\.netrc|(^|/)credentials([^a-z0-9]|$)|(^|/)\.gnupg(/|$)|\.kube/config|\.docker/config'
readonly SC_MI_SHA_RE='^[0-9a-f]{64}$'
readonly SC_MI_ZERO_RE='^0*([.]0*)?$'

sc_mi_secret_path() {
  # Bash regex match (no pipe, so no early-exit SIGPIPE under pipefail).
  local lower
  lower="$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')"
  [[ "$lower" =~ $SC_MI_SECRET_RE ]]
}

sc_mi_status() {
  local root="$1" p="$2" h="$3"
  if [ "$p" = "<EMPTY>" ] || [ -z "$p" ]; then
    printf 'EMPTY-PATH'
    return 0
  fi
  case "/${p}/" in
    *[[:space:]]* | //* | */../* | */./* | *//*)
      printf 'UNSAFE-PATH'
      return 0
      ;;
  esac
  if sc_mi_secret_path "$p"; then
    printf 'SECRET-PATH-REFUSED'
    return 0
  fi
  if [ "$h" = "-" ]; then
    printf 'NOT-CHECKED (no sha256 key)'
    return 0
  fi
  if ! [[ "$h" =~ $SC_MI_SHA_RE ]]; then
    printf 'BAD-SHA256-VALUE'
    return 0
  fi
  # R1-N8: every intermediate directory, then the file itself.
  local rest="$p" prefix=""
  while :; do
    case "$rest" in */*) ;; *) break ;; esac
    prefix="${prefix:+${prefix}/}${rest%%/*}"
    rest="${rest#*/}"
    if [ -L "${root}/${prefix}" ]; then
      printf 'SYMLINK-REFUSED'
      return 0
    fi
  done
  if [ -L "${root}/${p}" ]; then
    printf 'SYMLINK-REFUSED'
    return 0
  fi
  if [ ! -e "${root}/${p}" ]; then
    printf 'MISSING'
    return 0
  fi
  if [ ! -f "${root}/${p}" ]; then
    printf 'NOT-A-REGULAR-FILE'
    return 0
  fi
  if [ "$(sc_mi_sha256 "${root}/${p}")" = "$h" ]; then
    printf 'MATCH'
  else
    printf 'MISMATCH'
  fi
}

sc_mi_is_failure() {
  case "$1" in
    MATCH | NOT-CHECKED*) return 1 ;;
  esac
  return 0
}

sc_mi_g3() {
  local cost="$1" scope="${2:-cloud}" manifest="$3" zero="false"
  [ -n "$scope" ] || scope="cloud"
  if [ -z "$cost" ]; then
    printf 'FAIL no valid cost_limit_usd'
    return 0
  fi
  if [[ "$cost" =~ $SC_MI_ZERO_RE ]]; then zero="true"; fi
  case "$scope" in
    cloud)
      if [ "$zero" = "true" ]; then
        printf 'FAIL cost_limit_usd is %s: the manifest authorizes no cloud spend (a local-only manifest must declare execution_scope: local_only)' "$cost"
      else
        printf 'PASS cost_limit_usd %s (the human approves it; prices are UNVERIFIED)' "$cost"
      fi
      ;;
    local_only)
      local rc=0
      grep -Eq 'run-bounded-pipeline\.sh|deploy\.sh|rollback\.sh|cleanup\.sh|(^|[^a-z-])plan\.sh|s3://' "$manifest" || rc=$?
      if [ "$zero" != "true" ]; then
        printf 'FAIL execution_scope is local_only but cost_limit_usd is %s; a local-only manifest has cost 0' "$cost"
      elif [ "$rc" -eq 0 ]; then
        printf 'FAIL execution_scope is local_only but the manifest names a cloud script or an s3:// URI'
      elif [ "$rc" -ne 1 ]; then
        printf 'FAIL the manifest could not be searched for cloud script names (grep exit %s)' "$rc"
      else
        printf 'PASS cost_limit_usd 0 allowed: execution_scope local_only and no cloud script or s3:// URI named'
      fi
      ;;
    *)
      printf 'FAIL execution_scope %s is not local_only or cloud' "$scope"
      ;;
  esac
}
