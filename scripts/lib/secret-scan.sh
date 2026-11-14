# shellcheck shell=bash
# ScholarChain scripts/lib/secret-scan.sh: the secret-shape pattern scan used
# by scripts/archive-evidence.sh and tested by scripts/tests/run-script-tests.sh.
# Sourced, never executed. Defines functions and three readonly arrays only;
# it runs nothing when sourced.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY). Phase 13 repair round 1
# (findings T1-M1, T1-m1).
#
# THE SCAN IS A PATTERN GREP, NOT A PROOF that no secret is present. It
# reports FILE and LINE NUMBER and PATTERN NAME only; the matched text is
# never printed (line numbers are cut out of the grep output, the text is
# dropped inside the pipeline).
#
# Patterns (extended regular expressions, C locale, every file read as text
# with grep -a, so a file grep would call binary is still scanned):
#   aws-access-key-id           AKIA or ASIA plus 16 upper-case letters or digits
#   aws-secret-access-key       an assignment of a 40-character key value to a
#                               name like aws_secret_access_key or
#                               SecretAccessKey (any case; = or :; optional
#                               quotes). The NAME alone is not a hit.
#   pem-private-key             -----BEGIN ... PRIVATE KEY-----
#   github-token                ghp_, gho_, ghu_, ghs_, ghr_ plus 20 or more
#   github-pat                  github_pat_ plus 20 or more
#   slack-token                 xoxa-, xoxb-, xoxp-, xoxr-, xoxs- plus 10 or more
#   sk-api-key                  sk- plus 20 or more key characters (covers the
#                               Anthropic sk-ant- shape)
#   voyage-api-key              pa- plus 32 or more key characters. The Voyage
#                               AI key shape is ASSUMED from memory, UNVERIFIED;
#                               it may also match long hyphenated words that
#                               start with "pa-" (a false positive fails closed).
#   authorization-bearer        Authorization: Bearer <8 or more token
#                               characters> (any case; also "authorization":
#                               "Bearer ..." in JSON). A placeholder such as
#                               <token> is not a hit.
#   jwt                         eyJ<8+>.eyJ<8+>.<signature> (base64url JSON
#                               header and payload)
#   aws-account-id              a standalone 12-digit number (bounded by
#                               non-alphanumeric characters, so hex hashes and
#                               longer numbers are not matched), searched AFTER
#                               every canonical UUID (8-4-4-4-12 hex) on the
#                               line is replaced by <uuid>. Reason (T1-M1): the
#                               last group of a run id such as
#                               run-8d1e2f3a-0301-4000-8000-000000000301 is 12
#                               digits; it is not an account ID. An account ID
#                               in an ARN, an ECR host, an SQS URL, a bucket
#                               name (scholarchain-raw-<12 digits>-...) or on a
#                               line of its own is still matched. Residual: an
#                               account ID written as the last group of a
#                               UUID-shaped string is not matched.
#   aws-session-token           an assignment of a 40-or-more-character value
#                               (base64 characters) to a name like
#                               aws_session_token or SessionToken (any case;
#                               = or :; optional quotes). Repair round 3,
#                               R1-N10. The NAME alone is not a hit.
#   named-hex64-token           64 hexadecimal characters (the shape of the
#                               local smoke bearer tokens) assigned to, or
#                               following, a name that contains token, bearer,
#                               secret, api_key, apikey or password plus up to
#                               20 more letters or underscores (any case; =,
#                               : or white space; optional quotes), for
#                               example SC_API_TOKEN_READ=<64 hex>. Repair
#                               round 3, R1-N10. A BARE 64-hex value with no
#                               such name is NOT matched: every sha256 in the
#                               archive (MANIFEST.sha256, package records,
#                               manifests) has that shape, so a bare rule
#                               would fail every archive. Residual: a token
#                               written with no name next to it is not found.
#
# Fail-closed false positives (accepted): a name such as token_hash followed
# by a 64-hex value is reported as named-hex64-token.
#
# Fail closed (T1-m1): grep exit 1 means "no match"; grep exit 2 or more, a
# sed or cut failure, or a failed file listing is a SCAN ERROR, counted in
# SC_SECRET_ERRORS, never read as "0 hits".
#
# API
#   sc_secret_scan_tree <root dir>
#     Scans every regular file under <root dir> (symbolic links are not
#     followed). Prints one line per hit to stderr:
#       SECRET-SHAPE HIT pattern=<name> at <path relative to root>:<line> (matched text not shown)
#     and one line per error:
#       SECRET-SCAN ERROR pattern=<name> file=<relative path> (exit <codes>)
#     Sets SC_SECRET_HITS, SC_SECRET_ERRORS and SC_SECRET_FILES (files scanned).
#     Returns 0 when there is no hit and no error, 1 otherwise.
#   sc_secret_scan_file <file> <pattern index>
#     Prints the line numbers of the hits, one per line. Returns 0 hit(s),
#     1 no hit, 2 error. In a script with an ERR trap and errtrace, call it as
#     out="$(trap - ERR; sc_secret_scan_file ...)" || rc=$? so the trap does
#     not fire inside the substitution and replace the code.
#   sc_secret_pattern_names
#     Prints the pattern names, space-separated.

# Pattern table: name, flags (- none, i ignore case, u mask UUIDs first), regex.
SC_SS_NAMES=(
  aws-access-key-id
  aws-secret-access-key
  pem-private-key
  github-token
  github-pat
  slack-token
  sk-api-key
  voyage-api-key
  authorization-bearer
  jwt
  aws-account-id
  aws-session-token
  named-hex64-token
)
SC_SS_FLAGS=(
  -
  i
  -
  -
  -
  -
  -
  -
  i
  -
  u
  i
  i
)
SC_SS_REGEX=(
  '(^|[^A-Z0-9])(AKIA|ASIA)[A-Z0-9]{16}([^A-Z0-9]|$)'
  '(aws_?)?secret_?access_?key["'"'"']?[[:space:]]*[:=][[:space:]]*["'"'"']?[A-Za-z0-9/+]{40}([^A-Za-z0-9/+]|$)'
  '-----BEGIN ([A-Z0-9]+ )*PRIVATE KEY-----'
  '(^|[^A-Za-z0-9_])(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}'
  'github_pat_[A-Za-z0-9_]{20,}'
  'xox[abprs]-[A-Za-z0-9-]{10,}'
  '(^|[^A-Za-z0-9_-])sk-[A-Za-z0-9_-]{20,}'
  '(^|[^A-Za-z0-9_-])pa-[A-Za-z0-9_-]{32,}'
  'authorization["'"'"']?[[:space:]]*[:=][[:space:]]*["'"'"']?bearer[[:space:]]+[A-Za-z0-9._~+/-]{8,}'
  'eyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*'
  '(^|[^0-9A-Za-z])[0-9]{12}([^0-9A-Za-z]|$)'
  '(aws_?)?session_?token["'"'"']?[[:space:]]*[:=][[:space:]]*["'"'"']?[A-Za-z0-9/+=]{40,}'
  '(token|bearer|secret|api_?key|password)[A-Za-z_]{0,20}["'"'"']?[[:space:]]*[:=]?[[:space:]]*["'"'"']?[0-9a-f]{64}([^0-9A-Za-z]|$)'
)
readonly SC_SS_NAMES SC_SS_FLAGS SC_SS_REGEX
readonly SC_SS_UUID_RE='[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}'

sc_secret_pattern_names() {
  printf '%s' "${SC_SS_NAMES[*]}"
}

sc_secret_scan_file() {
  # $1 file, $2 pattern index. Runs in a subshell with the ERR trap and -e
  # off, so a grep exit 1 never reaches the caller's ERR trap; the exit code
  # is computed from PIPESTATUS.
  local f="$1" i="$2"
  (
    trap - ERR
    set +e
    export LC_ALL=C
    flags="${SC_SS_FLAGS[$i]}"
    re="${SC_SS_REGEX[$i]}"
    gopt="-naE"
    case "$flags" in *i*) gopt="-naiE" ;; esac
    case "$flags" in
      *u*)
        sed -E "s/${SC_SS_UUID_RE}/<uuid>/g" "$f" | grep "$gopt" -e "$re" | cut -d ':' -f 1
        st=("${PIPESTATUS[@]}")
        [ "${st[0]}" -eq 0 ] || exit 2
        [ "${st[2]}" -eq 0 ] || exit 2
        case "${st[1]}" in 0) exit 0 ;; 1) exit 1 ;; *) exit 2 ;; esac
        ;;
      *)
        grep "$gopt" -e "$re" "$f" | cut -d ':' -f 1
        st=("${PIPESTATUS[@]}")
        [ "${st[1]}" -eq 0 ] || exit 2
        case "${st[0]}" in 0) exit 0 ;; 1) exit 1 ;; *) exit 2 ;; esac
        ;;
    esac
  )
}

sc_secret_scan_tree() {
  local root="${1%/}" list f rel i lines rc ln
  SC_SECRET_HITS=0
  SC_SECRET_ERRORS=0
  SC_SECRET_FILES=0
  if [ ! -d "$root" ]; then
    printf 'SECRET-SCAN ERROR root %s is not a directory\n' "$root" >&2
    SC_SECRET_ERRORS=1
    return 1
  fi
  if ! list="$(trap - ERR; find "$root" -type f -print | LC_ALL=C sort; exit "${PIPESTATUS[0]}")"; then
    printf 'SECRET-SCAN ERROR could not list the files under %s\n' "$root" >&2
    SC_SECRET_ERRORS=$((SC_SECRET_ERRORS + 1))
    return 1
  fi
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    rel="${f#"${root}/"}"
    SC_SECRET_FILES=$((SC_SECRET_FILES + 1))
    i=0
    while [ "$i" -lt "${#SC_SS_NAMES[@]}" ]; do
      rc=0
      # trap - ERR inside the substitution: with errtrace, the caller's ERR
      # trap would otherwise fire in this subshell on a return of 1 or 2 and
      # replace the code (found by scripts/tests test A1).
      lines="$(trap - ERR; sc_secret_scan_file "$f" "$i")" || rc=$?
      case "$rc" in
        0)
          while IFS= read -r ln; do
            [ -n "$ln" ] || continue
            printf 'SECRET-SHAPE HIT pattern=%s at %s:%s (matched text not shown)\n' "${SC_SS_NAMES[$i]}" "$rel" "$ln" >&2
            SC_SECRET_HITS=$((SC_SECRET_HITS + 1))
          done <<EOF
$lines
EOF
          ;;
        1) ;;
        *)
          printf 'SECRET-SCAN ERROR pattern=%s file=%s (grep, sed or cut failed; not counted as 0 hits)\n' "${SC_SS_NAMES[$i]}" "$rel" >&2
          SC_SECRET_ERRORS=$((SC_SECRET_ERRORS + 1))
          ;;
      esac
      i=$((i + 1))
    done
  done <<EOF
$list
EOF
  if [ "$SC_SECRET_HITS" -eq 0 ] && [ "$SC_SECRET_ERRORS" -eq 0 ]; then
    return 0
  fi
  return 1
}
