#!/usr/bin/env bash
# ScholarChain scripts/tests/run-script-tests.sh: offline test harness for the
# shared script libraries (Phase 13 repair round 1, finding T1-M4):
#   A  scripts/lib/secret-scan.sh          (archive-evidence.sh secret scan)
#   B  scripts/lib/experiment-manifest.sh  (run-experiment.sh input reader,
#                                           input status rules, gate G3)
#   C  scripts/lib/aws-bounds.sh           (the aws() wrapper, against a FAKE
#                                           aws executable; no AWS contact;
#                                           its exit code, the errtrace
#                                           capture form, export to a child,
#                                           and the type -P tool check of the
#                                           four cloud scripts, read as TEXT:
#                                           those scripts are NOT executed)
#   D  scripts/archive-evidence.sh         (repair round 3: EXECUTED on
#                                           synthetic source trees under the
#                                           work directory only, through
#                                           SC_OPS_EVIDENCE_SOURCE_DIR and
#                                           SC_OPS_EVIDENCE_DIR: revision and
#                                           check-result labels, LIST-ERROR,
#                                           the overlap refusal, *.tfvars)
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY). Run by scripts/check.sh gate 9.
#
# No cloud call, no sbt, no Docker, no network. It writes only under
# <repo>/target/script-tests/run-<UTC timestamp>-<pid>/ (git-ignored) and
# deletes nothing; the directory is kept for inspection. Every synthetic
# secret value is assembled at run time from two parts, so this file itself
# contains no complete secret shape. Two verbatim lines of real evidence are
# embedded as fixtures: smoke-record.txt lines 10-11 of
# target/smoke-runs/local-20261113T200955Z-37048/ and line 1838 of
# target/phase13-logs/check-a1.log (an sbt check log). When those git-ignored
# files exist, test A9 also scans them in place (read-only); on a clean clone
# A9 prints SKIP.
#
# Configuration: none (no environment variable is read). Section D sets
# SC_OPS_EVIDENCE_SOURCE_DIR and SC_OPS_EVIDENCE_DIR for its child runs only.
#
# Output: one line per test, "TEST <id> PASS|FAIL|SKIP <detail>", then
# "SCRIPT-TESTS RESULT passed=<n> failed=<n> skipped=<n>".
# Exit codes: 0 no test failed; 1 one or more tests failed; 2 refused (not
# run from inside its own repository, or a library is missing).

set -uo pipefail

SC_PASSED=0
SC_FAILED=0
SC_SKIPPED=0

t_pass() { printf 'TEST %s PASS %s\n' "$1" "$2"; SC_PASSED=$((SC_PASSED + 1)); }
t_fail() { printf 'TEST %s FAIL %s\n' "$1" "$2"; SC_FAILED=$((SC_FAILED + 1)); }
t_skip() { printf 'TEST %s SKIP %s\n' "$1" "$2"; SC_SKIPPED=$((SC_SKIPPED + 1)); }
t_eq() {
  # $1 id, $2 expected, $3 actual, $4 description
  if [ "$2" = "$3" ]; then t_pass "$1" "$4"; else t_fail "$1" "$4 (expected '$2', got '$3')"; fi
}

SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
SC_TOPLEVEL="$(git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
if [ -z "$SC_TOPLEVEL" ] || [ "$(cd "$SC_TOPLEVEL" && pwd -P)" != "$SC_SCRIPT_ROOT" ]; then
  printf 'SCRIPT-TESTS REFUSED: run from inside the repository that holds this script (%s)\n' "$SC_SCRIPT_ROOT" >&2
  exit 2
fi
SC_REPO_ROOT="$SC_SCRIPT_ROOT"
SC_LIB_DIR="${SC_REPO_ROOT}/scripts/lib"
for lib in secret-scan.sh experiment-manifest.sh aws-bounds.sh; do
  [ -f "${SC_LIB_DIR}/${lib}" ] || {
    printf 'SCRIPT-TESTS REFUSED: %s/%s not found\n' "$SC_LIB_DIR" "$lib" >&2
    exit 2
  }
done
# shellcheck source=/dev/null
. "${SC_LIB_DIR}/secret-scan.sh"
# shellcheck source=/dev/null
. "${SC_LIB_DIR}/experiment-manifest.sh"
# shellcheck source=/dev/null
. "${SC_LIB_DIR}/aws-bounds.sh"

SC_WORK="${SC_REPO_ROOT}/target/script-tests/run-$(date -u +%Y%m%dT%H%M%SZ)-$$"
# Repair round 3 (R1-N6): resolve the nearest EXISTING ancestor of
# target/script-tests physically BEFORE mkdir -p, so no directory is created
# through a symbolic link outside the repository; checked again after.
sc_anc="${SC_REPO_ROOT}/target/script-tests"
while [ ! -d "$sc_anc" ]; do sc_anc="$(dirname "$sc_anc")"; done
case "$(cd "$sc_anc" && pwd -P)/" in
  "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
  *) printf 'SCRIPT-TESTS REFUSED: target/script-tests resolves outside target/ (symbolic link?)\n' >&2; exit 2 ;;
esac
mkdir -p "${SC_REPO_ROOT}/target/script-tests"
case "$(cd "${SC_REPO_ROOT}/target/script-tests" && pwd -P)/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) printf 'SCRIPT-TESTS REFUSED: target/script-tests resolves outside target/\n' >&2; exit 2 ;;
esac
mkdir "$SC_WORK" || exit 2
printf 'work directory: %s\n' "$SC_WORK"

# Count the hits of one directory scan for one pattern name. Runs the scan in
# a subshell under the callers' strict mode and ERR trap, so an ERR firing
# inside the library is caught (printed as ERR-TRAP).
scan_dir() {
  # $1 directory. Prints "<return code> <hits> <errors> <files>" and leaves
  # the scan's stderr (hit and error lines) in ${SC_WORK}/last-scan.txt; an
  # ERR trap firing inside the library appends ERR-TRAP to err-trap.txt.
  (
    set -euo pipefail
    set -o errtrace
    trap 'printf "ERR-TRAP\n" >>"${SC_WORK}/err-trap.txt"' ERR
    rc=0
    if sc_secret_scan_tree "$1" 2>"${SC_WORK}/last-scan.txt"; then rc=0; else rc=1; fi
    printf '%s %s %s %s\n' "$rc" "$SC_SECRET_HITS" "$SC_SECRET_ERRORS" "$SC_SECRET_FILES"
  )
}

# ------------------------------------------------------------ A secret scan
A_DIR="${SC_WORK}/scan"
mkdir -p "${A_DIR}/clean" "${A_DIR}/shapes" "${A_DIR}/negatives"

# A1: the T1-M1 false positive. Verbatim real lines; must be 0 hits.
cat >"${A_DIR}/clean/smoke-record-lines.txt" <<'EOF'
container_export_dir=/fixture/_load/graph=graph-v1-er-researcher-v1/run=run-8d1e2f3a-0301-4000-8000-000000000301
spark_run=run-8d1e2f3a-0301-4000-8000-000000000301
EOF
cat >"${A_DIR}/clean/sbt-check-line.log" <<'EOF'
[info]   + every manifest provenance is SNAPSHOT level (source reference j09-export:run-6a1b2c3d-0002-4000-8000-000000000002), so it names no resolvable source record
EOF
: >"${SC_WORK}/err-trap.txt"
read -r rc hits errs files <<EOF
$(scan_dir "${A_DIR}/clean")
EOF
if [ "$rc" = "0" ] && [ "$hits" = "0" ] && [ "$errs" = "0" ] && [ "$files" = "2" ] && [ ! -s "${SC_WORK}/err-trap.txt" ]; then
  t_pass A1 "real smoke-record and sbt-log lines with run-id UUIDs: 0 hits, 0 errors, 2 files, no ERR trap"
else
  t_fail A1 "real run-id lines: rc=${rc} hits=${hits} errors=${errs} files=${files} (expected 0 0 0 2); $(tr '\n' ';' <"${SC_WORK}/last-scan.txt")"
fi

# A2: the old Phase 12 rule DID match these lines (proves A1 tests the fix).
old_rule='(^|[^0-9A-Za-z])[0-9]{12}([^0-9A-Za-z]|$)'
old_hits="$(LC_ALL=C grep -hcE "$old_rule" "${A_DIR}/clean/smoke-record-lines.txt" "${A_DIR}/clean/sbt-check-line.log" | awk '{s += $1} END {print s + 0}')"
t_eq A2 "3" "$old_hits" "the Phase 12 twelve-digit rule matches the 3 fixture lines (the broken behaviour A1 guards against)"

# A3: each shape detected exactly once, by the expected pattern, at line 2.
k_aki="AKIA""Q3EXAMPLEKEY0042"
k_s40="$(printf 'abcdEFGH%.0s' 1 2 3 4 5)"
k_pem="-----BEGIN ""RSA PRIVATE KEY-----"
k_ghp="ghp""_$(printf 'a1B2c3%.0s' 1 2 3 4 5 6)"
k_pat="github""_pat_$(printf 'x9Y8z7%.0s' 1 2 3 4 5)"
k_slk="xox""b-1234567890-abcdefghij"
k_sk="sk""-ant-$(printf 'Qw3rTy%.0s' 1 2 3 4 5)"
k_pa="pa""-$(printf 'Zx8Cv7Bn%.0s' 1 2 3 4 5)"
k_brr="Authorization: ""Bearer abc.def-ghi_jkl~mno"
k_jwt="eyJ""hbGciOiJIUzI1NiJ9.eyJ""zdWIiOiJ0ZXN0In0.c2lnbmF0dXJl"
k_acct="1234""56789012"
k_st="IQoJb3""JpZ2luX2Vj$(printf 'AbCd1234%.0s' 1 2 3 4 5 6)"
k_h64="$(printf '0123abcd%.0s' 1 2 3 4 5 6 7 8)"
: >"${SC_WORK}/err-trap.txt"
i=0
for spec in \
  "aws-access-key-id|key_id=${k_aki}" \
  "aws-secret-access-key|aws_secret_access_key = ${k_s40}" \
  "aws-secret-access-key|{\"SecretAccessKey\": \"${k_s40}\"}" \
  "pem-private-key|${k_pem}" \
  "github-token|token ${k_ghp}" \
  "github-pat|${k_pat}" \
  "slack-token|${k_slk}" \
  "sk-api-key|ANTHROPIC key ${k_sk}" \
  "voyage-api-key|voyage key ${k_pa}" \
  "authorization-bearer|${k_brr}" \
  "authorization-bearer|{\"authorization\":\"bearer ${k_s40}\"}" \
  "jwt|${k_jwt}" \
  "aws-account-id|arn:aws:iam::${k_acct}:role/x" \
  "aws-account-id|${k_acct}.dkr.ecr.us-east-2.amazonaws.com/scholarchain" \
  "aws-account-id|${k_acct}" \
  "aws-account-id|s3://scholarchain-raw-${k_acct}-us-east-2/key" \
  "aws-session-token|aws_session_token = ${k_st}" \
  "aws-session-token|{\"SessionToken\": \"${k_st}\"}" \
  "named-hex64-token|SC_API_TOKEN_READ=${k_h64}" \
  "named-hex64-token|{\"bearerToken\": \"${k_h64}\"}" \
  "named-hex64-token|bearer ${k_h64}"; do
  i=$((i + 1))
  want="${spec%%|*}"
  body="${spec#*|}"
  d="${A_DIR}/shapes/s${i}"
  mkdir -p "$d"
  printf 'header line without any shape\n%s\n' "$body" >"${d}/f.txt"
  read -r rc hits errs files <<EOF
$(scan_dir "$d")
EOF
  got="$(sed -n 's/^SECRET-SHAPE HIT pattern=\([^ ]*\) at f\.txt:\([0-9]*\) .*/\1:\2/p' "${SC_WORK}/last-scan.txt" | tr '\n' ' ')"
  if [ "$rc" = "1" ] && [ "$hits" = "1" ] && [ "$errs" = "0" ] && [ "$got" = "${want}:2 " ]; then
    t_pass "A3.${i}" "${want} detected once at line 2"
  else
    t_fail "A3.${i}" "${want}: rc=${rc} hits=${hits} errors=${errs} got='${got}'"
  fi
  if grep -F -e "$body" "${SC_WORK}/last-scan.txt" >/dev/null 2>&1; then
    t_fail "A3.${i}t" "the matched text appears in the scan output"
  fi
done
if [ -s "${SC_WORK}/err-trap.txt" ]; then
  t_fail A3.e "the caller's ERR trap fired during a scan with hits"
else
  t_pass A3.e "no ERR trap fired during the ${i} scans with hits (strict mode, errtrace)"
fi

# A4: negatives (must be 0 hits).
{
  printf 'sha256 9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde\n'
  printf 'git sha 29f010ac17b853f7e6630aa2670913b9d665236d\n'
  printf 'run-11111111-2222-4333-8444-555555555555 run-8d1e2f3a-0301-4000-8000-000000000301\n'
  printf 'the variable AWS_SECRET_ACCESS_KEY is a name only\n'
  printf 'Authorization: Bearer <token>\n'
  printf 'epoch millis 1763050000000 and 13 digits\n'
  printf 'a spa-resort-name and a pa-short\n'
  printf '  "tokenSha256": "9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde",\n'
  printf 'hadoop_jar_sha256=9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde\n'
  printf 'the variable AWS_SESSION_TOKEN is a name only; SC_API_TOKEN_READ=<64 hex>\n'
} >"${A_DIR}/negatives/n.txt"
read -r rc hits errs files <<EOF
$(scan_dir "${A_DIR}/negatives")
EOF
t_eq A4 "0 0 0" "${rc} ${hits} ${errs}" "negative controls (hashes incl. named sha256 fields, UUID run ids, variable names, placeholders, 13 digits, short pa-): 0 hits"

# A5: fail closed on an unreadable file (grep exit 2 is an ERROR, not 0 hits).
mkdir -p "${A_DIR}/unreadable"
printf 'nothing secret\n' >"${A_DIR}/unreadable/u.txt"
chmod 000 "${A_DIR}/unreadable/u.txt"
if [ "$(id -u)" = "0" ]; then
  t_skip A5 "running as root: an unreadable file cannot be made"
else
  : >"${SC_WORK}/err-trap.txt"
  read -r rc hits errs files <<EOF
$(scan_dir "${A_DIR}/unreadable")
EOF
  if [ "$rc" = "1" ] && [ "$hits" = "0" ] && [ "$errs" -ge 1 ] && [ ! -s "${SC_WORK}/err-trap.txt" ]; then
    t_pass A5 "unreadable file: return 1, ${errs} scan error(s), not reported as 0 hits"
  else
    t_fail A5 "unreadable file: rc=${rc} hits=${hits} errors=${errs} (the scan failed open)"
  fi
fi
chmod 644 "${A_DIR}/unreadable/u.txt"

# A6: fail closed when grep itself fails (a shell function shadows grep with exit 2).
read -r rc hits errs files <<EOF
$(
  # shellcheck disable=SC2329 # invoked indirectly: the library calls grep
  grep() { return 2; }
  scan_dir "${A_DIR}/clean"
)
EOF
if [ "$rc" = "1" ] && [ "$errs" -ge 1 ]; then
  t_pass A6 "grep exit 2: return 1, ${errs} scan error(s)"
else
  t_fail A6 "grep exit 2: rc=${rc} errors=${errs} (the scan failed open)"
fi

# A7: a missing root is an error.
read -r rc hits errs files <<EOF
$(scan_dir "${A_DIR}/does-not-exist")
EOF
t_eq A7 "1 1" "${rc} ${errs}" "missing scan root: return 1 with 1 error"

# A8: a binary-looking file (NUL bytes) is still scanned (grep -a).
mkdir -p "${A_DIR}/binary"
printf 'x\000y\nkey %s\n' "$k_aki" >"${A_DIR}/binary/b.bin"
read -r rc hits errs files <<EOF
$(scan_dir "${A_DIR}/binary")
EOF
t_eq A8 "1 1 0" "${rc} ${hits} ${errs}" "file with a NUL byte: scanned as text, 1 hit"

# A9: the real evidence in place, when present (read-only).
A9_FILES=""
for f in "${SC_REPO_ROOT}"/target/smoke-runs/*/smoke-record.txt "${SC_REPO_ROOT}/target/phase13-logs/check-a1.log"; do
  [ -f "$f" ] && A9_FILES="${A9_FILES}${f}"$'\n'
done
if [ -z "$A9_FILES" ]; then
  t_skip A9 "no real smoke record or check-a1.log here (git-ignored; clean clone)"
else
  a9_hits=0
  a9_err=0
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    j=0
    while [ "$j" -lt "${#SC_SS_NAMES[@]}" ]; do
      rcf=0
      out="$(sc_secret_scan_file "$f" "$j")" || rcf=$?
      case "$rcf" in
        0) a9_hits=$((a9_hits + $(printf '%s\n' "$out" | grep -c .))); printf '  A9 hit pattern=%s file=%s\n' "${SC_SS_NAMES[$j]}" "${f#"${SC_REPO_ROOT}/"}" ;;
        1) ;;
        *) a9_err=$((a9_err + 1)) ;;
      esac
      j=$((j + 1))
    done
  done <<EOF
$A9_FILES
EOF
  t_eq A9 "0 0" "${a9_hits} ${a9_err}" "real smoke-record.txt files and check-a1.log scanned in place: 0 hits, 0 errors"
fi

# ------------------------------------------------- B experiment manifest
B_DIR="${SC_WORK}/manifest"
mkdir -p "${B_DIR}/root/data"
printf 'cohort bytes\n' >"${B_DIR}/root/data/c1.jsonl"
h_c1="$(sc_mi_sha256 "${B_DIR}/root/data/c1.jsonl")"
h_other="$(printf '0%.0s' 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30 31 32 33 34 35 36 37 38 39 40 41 42 43 44 45 46 47 48 49 50 51 52 53 54 55 56 57 58 59 60 61 62 63 64)"

# B1: pairing stops at the mapping (old reader paired A with B's sha256).
cat >"${B_DIR}/m1.yaml" <<EOF
input:
  first:
    path: data/a-without-sha.jsonl
    note: none
  second:
    sha256: ${h_other}
EOF
t_eq B1 "$(printf 'data/a-without-sha.jsonl\t-')" "$(sc_mi_inputs "${B_DIR}/m1.yaml")" "a sha256 in the next mapping is not paired with the path"

# B2: quotes stripped; list item with path and sha256 at the same key column.
cat >"${B_DIR}/m2.yaml" <<EOF
input:
  cohorts:
    - id: c1
      path: "data/c1.jsonl"
      sha256: '${h_c1}'
    - path: data/c2.jsonl
      sha256: ${h_other}
    - id: c3
      path: data/c3.jsonl
    - id: c4
      sha256: ${h_other}
EOF
want="$(printf 'data/c1.jsonl\t%s\ndata/c2.jsonl\t%s\ndata/c3.jsonl\t-' "$h_c1" "$h_other")"
t_eq B2 "$want" "$(sc_mi_inputs "${B_DIR}/m2.yaml")" "quotes stripped; list items paired per item; c3 unpaired; c4's sha256 not given to c3"

# B3: deeper keys between path and sha256 do not end the mapping; a shallower key does.
cat >"${B_DIR}/m3.yaml" <<EOF
input:
  x:
    path: data/c1.jsonl
    details:
      sha256: ${h_other}
    sha256: ${h_c1}
  y:
    path: data/y.jsonl
  sha256: ${h_other}
EOF
want="$(printf 'data/c1.jsonl\t%s\ndata/y.jsonl\t-' "$h_c1")"
t_eq B3 "$want" "$(sc_mi_inputs "${B_DIR}/m3.yaml")" "nested sha256 ignored, same-column sha256 paired; a shallower sha256 not paired"

# B4: status rules.
t_eq B4.1 "MATCH" "$(sc_mi_status "${B_DIR}/root" data/c1.jsonl "$h_c1")" "existing file, right sha256"
t_eq B4.2 "MISMATCH" "$(sc_mi_status "${B_DIR}/root" data/c1.jsonl "$h_other")" "existing file, wrong sha256"
t_eq B4.3 "MISSING" "$(sc_mi_status "${B_DIR}/root" data/absent.jsonl "$h_other")" "absent file with a declared sha256"
if sc_mi_is_failure MISSING; then t_pass B4.4 "MISSING is a failure"; else t_fail B4.4 "MISSING is not a failure"; fi
if sc_mi_is_failure "NOT-CHECKED (no sha256 key)"; then t_fail B4.5 "NOT-CHECKED counted as a failure"; else t_pass B4.5 "a path without sha256 is listed, not failed"; fi
if sc_mi_is_failure MATCH; then t_fail B4.6 "MATCH counted as a failure"; else t_pass B4.6 "MATCH passes"; fi
t_eq B4.7 "BAD-SHA256-VALUE" "$(sc_mi_status "${B_DIR}/root" data/c1.jsonl "${h_c1} # note")" "inline comment in the sha256 value fails"
t_eq B4.8 "UNSAFE-PATH" "$(sc_mi_status "${B_DIR}/root" ../outside.txt "$h_c1")" "a .. segment is refused"
t_eq B4.9 "UNSAFE-PATH" "$(sc_mi_status "${B_DIR}/root" /etc/hosts "$h_c1")" "an absolute path is refused"
t_eq B4.10 "EMPTY-PATH" "$(sc_mi_status "${B_DIR}/root" '<EMPTY>' "$h_c1")" "an empty path value is refused"
ln -s "${B_DIR}/root/data/c1.jsonl" "${B_DIR}/root/data/link.jsonl"
t_eq B4.11 "SYMLINK-REFUSED" "$(sc_mi_status "${B_DIR}/root" data/link.jsonl "$h_c1")" "a symbolic link input is refused"
# B4.12 (R1-N8): a symbolic link as an INTERMEDIATE directory is refused too.
mkdir -p "${B_DIR}/outside/sub"
cp "${B_DIR}/root/data/c1.jsonl" "${B_DIR}/outside/sub/c1.jsonl"
ln -s "${B_DIR}/outside" "${B_DIR}/root/linkdir"
t_eq B4.12 "SYMLINK-REFUSED" "$(sc_mi_status "${B_DIR}/root" linkdir/sub/c1.jsonl "$h_c1")" "a symbolic link intermediate directory is refused (the file behind it would MATCH)"
t_eq B4.13 "MATCH" "$(sc_mi_status "${B_DIR}/root" data/c1.jsonl "$h_c1")" "a real nested directory still passes"

# B5: secret paths refused (T1-i4); ordinary paths not.
n=0
for p in .env config/.env.local keys/server.pem infra/terraform/environments/course/terraform.tfstate \
  target/terraform-plans/course-x.tfplan secrets/db.txt home/.aws/credentials .ssh/id_ed25519 deploy/app.KEY; do
  n=$((n + 1))
  t_eq "B5.${n}" "SECRET-PATH-REFUSED" "$(sc_mi_status "${B_DIR}/root" "$p" "$h_c1")" "secret-pattern path ${p} refused"
done
for p in datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz docs/environment.md modules/services/container/scholarchain-local.conf; do
  n=$((n + 1))
  if sc_mi_secret_path "$p"; then t_fail "B5.${n}" "ordinary path ${p} refused as secret"; else t_pass "B5.${n}" "ordinary path ${p} not refused"; fi
done

# B6: gate G3 (T3-F7, decision D5).
printf 'experiment_id: x\nexecution_scope: local_only\ncommands:\n  run: scripts/run-experiment.sh --manifest x.yaml\n' >"${B_DIR}/g3-local.yaml"
printf 'experiment_id: x\nexecution_scope: local_only\ncommands:\n  run: scripts/run-bounded-pipeline.sh --phase hadoop\n' >"${B_DIR}/g3-local-cloudscript.yaml"
printf 'experiment_id: x\nexecution_scope: local_only\ninput: s3://bucket/key\n' >"${B_DIR}/g3-local-s3.yaml"
t_eq B6.1 "PASS" "$(sc_mi_g3 0 local_only "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "cost 0 + local_only + no cloud script: PASS"
t_eq B6.2 "FAIL" "$(sc_mi_g3 0 "" "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "cost 0 without execution_scope: FAIL"
t_eq B6.3 "FAIL" "$(sc_mi_g3 0.00 cloud "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "cost 0.00 with execution_scope cloud: FAIL"
t_eq B6.4 "FAIL" "$(sc_mi_g3 0 local_only "${B_DIR}/g3-local-cloudscript.yaml" | cut -d ' ' -f 1)" "local_only naming run-bounded-pipeline.sh: FAIL"
t_eq B6.5 "FAIL" "$(sc_mi_g3 0 local_only "${B_DIR}/g3-local-s3.yaml" | cut -d ' ' -f 1)" "local_only naming an s3:// URI: FAIL"
t_eq B6.6 "FAIL" "$(sc_mi_g3 1.50 local_only "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "local_only with cost above 0: FAIL"
t_eq B6.7 "PASS" "$(sc_mi_g3 5.00 "" "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "cloud (absent scope) with cost 5.00: PASS"
t_eq B6.8 "FAIL" "$(sc_mi_g3 5.00 hybrid "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "unknown execution_scope: FAIL"
t_eq B6.9 "FAIL" "$(sc_mi_g3 "" cloud "${B_DIR}/g3-local.yaml" | cut -d ' ' -f 1)" "no valid cost: FAIL"
t_eq B6.10 "FAIL" "$(sc_mi_g3 0 local_only "${B_DIR}/no-such-manifest.yaml" 2>/dev/null | cut -d ' ' -f 1)" "unreadable manifest under local_only: FAIL (grep error is not a pass)"

# B7 (information only, no pass or fail): how the committed manifests parse
# today. The manifests are experiment-engineer's and change; this prints the
# reader's output and each input's status, it asserts nothing.
for m in "${SC_REPO_ROOT}"/experiments/manifests/*.yaml; do
  [ -f "$m" ] || continue
  mrel="${m#"${SC_REPO_ROOT}/"}"
  while IFS=$'\t' read -r p h; do
    [ -n "$p" ] || continue
    st="$(sc_mi_status "$SC_REPO_ROOT" "$p" "$h")"
    if sc_mi_is_failure "$st"; then verdict="fails"; else verdict="passes"; fi
    printf 'INFO B7 %s input %s: %s (%s)\n' "$mrel" "$p" "$st" "$verdict"
  done <<EOF
$(sc_mi_inputs "$m")
EOF
  printf 'INFO B7 %s execution_scope=%s\n' "$mrel" "$(awk 'index($0, "execution_scope:") == 1 { sub(/^execution_scope:[ \t]*/, ""); print; exit }' "$m")"
done

# ------------------------------------------------------- C aws() wrapper
C_BIN="${SC_WORK}/fake-bin"
mkdir -p "$C_BIN"
cat >"${C_BIN}/aws" <<'EOF'
#!/usr/bin/env bash
# FAKE aws for scripts/tests/run-script-tests.sh: prints what it received, calls nothing.
printf 'MAX=%s MODE=%s ARGS=%s\n' "${AWS_MAX_ATTEMPTS:-unset}" "${AWS_RETRY_MODE:-unset}" "$*"
[ "${FAKE_AWS_EXIT:-0}" = "0" ] || exit "$FAKE_AWS_EXIT"
EOF
chmod 755 "${C_BIN}/aws"
c_run() { PATH="${C_BIN}:${PATH}" aws "$@"; }
t_eq C1 "MAX=3 MODE=standard ARGS=--cli-connect-timeout 10 --cli-read-timeout 30 ecs describe-services --cluster c" \
  "$(c_run ecs describe-services --cluster c)" "read operation: 3 attempts, both timeouts"
t_eq C2 "MAX=1" "$(c_run ecs update-service --cluster c | cut -d ' ' -f 1)" "update-service: 1 attempt (no retry)"
t_eq C3 "MAX=1" "$(c_run ecs register-task-definition --cli-input-json x | cut -d ' ' -f 1)" "register-task-definition: 1 attempt"
t_eq C4 "MAX=3" "$(c_run ecs wait services-stable | cut -d ' ' -f 1)" "waiter: read attempts"
t_eq C5 "MAX=1" "$(c_run s3 cp a b | cut -d ' ' -f 1)" "s3 cp: 1 attempt"
t_eq C6 "MAX=1" "$(c_run stepfunctions start-execution --name n | cut -d ' ' -f 1)" "start-execution: 1 attempt"
t_eq C7 "MAX=3" "$(c_run s3api head-object --bucket b | cut -d ' ' -f 1)" "head-object: read attempts"
t_eq C8 "MAX=1" "$(c_run --region us-east-2 ecs describe-services | cut -d ' ' -f 1)" "leading option: treated as not a read"
t_eq C9 "MAX=3" "$(c_run sts get-caller-identity | cut -d ' ' -f 1)" "get-caller-identity: read attempts"
# C10: the wrapper inside `if` under strict mode does not fire the ERR trap.
c10="$(
  set -euo pipefail
  set -o errtrace
  trap 'printf "ERR-TRAP "' ERR
  if FAKE_AWS_EXIT=254 c_run ecr describe-images >/dev/null; then printf 'found'; else printf 'absent'; fi
)"
t_eq C10 "absent" "$c10" "a failing aws call tested by if: no ERR trap, else branch taken"
t_eq C11 "3" "${AWS_MAX_ATTEMPTS:-unset}" "AWS_MAX_ATTEMPTS exported for terraform's provider after sourcing"
# C12 (R1-N4): aws() returns the CLI's own exit code unchanged.
c12=0
FAKE_AWS_EXIT=254 c_run ecs describe-services >/dev/null || c12=$?
t_eq C12 "254" "$c12" "aws() returns the CLI's own exit code (fake aws exit 254)"
# C13 (R1-N4): x="$(aws ...)" under strict mode and errtrace. The callers'
# form, x="$(trap - ERR; aws ...)" || rc=$?, keeps the code and fires no
# ERR trap; the bare form fails closed (the ERR trap fires, nothing after it runs).
c13="$(
  set -euo pipefail
  set -o errtrace
  trap 'printf "ERR-TRAP "' ERR
  rc=0
  x="$(trap - ERR; FAKE_AWS_EXIT=254 c_run ecs describe-services)" || rc=$?
  printf 'rc=%s out=%s' "$rc" "${x%% *}"
)"
t_eq C13 "rc=254 out=MAX=3" "$c13" "x=\"\$(trap - ERR; aws ...)\" || rc=\$? under errtrace: code 254 kept, output captured, no ERR trap"
c13b="$(
  set -euo pipefail
  set -o errtrace
  trap 'printf "ERR-TRAP "; exit 1' ERR
  x="$(FAKE_AWS_EXIT=254 c_run ecs describe-services)"
  printf 'continued %s' "$x"
)" || true
case "$c13b" in
  *ERR-TRAP*continued* | *continued*) t_fail C13b "bare x=\"\$(aws ...)\" with a failing aws continued: '${c13b}'" ;;
  *ERR-TRAP*) t_pass C13b "bare x=\"\$(aws ...)\" with a failing aws: the ERR trap fires and the script stops (fail closed)" ;;
  *) t_fail C13b "bare x=\"\$(aws ...)\": no ERR trap seen: '${c13b}'" ;;
esac
# C14 (R1-N4): the exported variables reach a CHILD process (as terraform's
# provider would be), not only this shell.
t_eq C14 "3 standard" "$(bash -c 'printf "%s %s" "${AWS_MAX_ATTEMPTS:-unset}" "${AWS_RETRY_MODE:-unset}"')" "AWS_MAX_ATTEMPTS and AWS_RETRY_MODE visible in a child process"
# C15 (R1-N2): with aws() defined and NO aws executable on PATH, `command -v`
# still finds the function (the regression), `type -P` does not (the fix).
C_NOAWS="${SC_WORK}/no-aws-bin"
mkdir -p "$C_NOAWS"
c15="$(
  PATH="$C_NOAWS"
  if command -v aws >/dev/null 2>&1; then printf 'command-v:found '; else printf 'command-v:absent '; fi
  if type -P aws >/dev/null 2>&1; then printf 'type-P:found'; else printf 'type-P:absent'; fi
)"
t_eq C15 "command-v:found type-P:absent" "$c15" "PATH without aws: type -P refuses where command -v saw the aws() function"
# C16 (R1-N2): every preflight tool loop that includes aws in the four cloud
# scripts uses type -P (static check of the script text; the scripts are not
# executed here).
for s in deploy.sh rollback.sh run-bounded-pipeline.sh smoke-test.sh; do
  c16="$(awk '
    /^[[:space:]]*for tool in / && ($0 ~ /[[:space:]]aws([[:space:];]|$)/ || $0 ~ /\$SC_TOOLS/) {
      if ((getline nxt) > 0 && nxt ~ /type -P "\$tool"/) ok++; else bad++
    }
    END { printf "%d %d", ok, bad }' "${SC_REPO_ROOT}/scripts/${s}")"
  t_eq "C16.${s}" "1 0" "$c16" "${s}: the aws tool check uses type -P (loops with type -P, loops without)"
done
if grep -q '^SC_TOOLS="git terraform jq aws"' "${SC_REPO_ROOT}/scripts/deploy.sh"; then
  t_pass C16.tools "deploy.sh SC_TOOLS lists aws"
else
  t_fail C16.tools "deploy.sh SC_TOOLS does not start with git terraform jq aws"
fi

# ------------------------------------------- D archive-evidence.sh (R1-N1, N3, N9, N10)
# Synthetic source trees under ${SC_WORK}/archive only, through
# SC_OPS_EVIDENCE_SOURCE_DIR and SC_OPS_EVIDENCE_DIR; nothing real is gathered.
D_DIR="${SC_WORK}/archive"
D_HEAD="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
D_OTHER="$(printf 'a%.0s' 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30 31 32 33 34 35 36 37 38 39 40)"
[ "$D_OTHER" != "$D_HEAD" ] || D_OTHER="$(printf 'b%.0s' 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30 31 32 33 34 35 36 37 38 39 40)"
d_make() {
  # $1 case name, $2 check-summary git_sha, $3 failed_blocking_gates.
  local src="${D_DIR}/$1/src"
  mkdir -p "${src}/check-logs/20261113T000000Z" "${src}/packages/${D_HEAD}" "${src}/packages/${D_OTHER}" "${src}/smoke-runs/local-1"
  printf 'check.sh summary\nutc=2026-11-13T00:00:00Z\ngit_sha=%s\ntree=clean\nfailed_blocking_gates=%s\nPASS gate x\n' "$2" "$3" >"${src}/check-logs/20261113T000000Z/check-summary.txt"
  printf 'synthetic check log\n' >"${src}/check-logs/20261113T000000Z/1-x.log"
  printf 'git_sha=%s\ntree_state=clean\nrevision=%s\n' "$D_HEAD" "$D_HEAD" >"${src}/packages/${D_HEAD}/package-20261113T000001Z.txt"
  printf 'git_sha=%s\ntree_state=dirty\nrevision=%s-dirty\n' "$D_OTHER" "$D_OTHER" >"${src}/packages/${D_OTHER}/package-20261113T000002Z.txt"
  printf 'mode=local\ngit_sha=%s\ntree_state=dirty\n' "$D_HEAD" >"${src}/smoke-runs/local-1/smoke-record.txt"
  printf 'variable_value = "synthetic"\n' >"${src}/smoke-runs/local-1/course.tfvars"
}
d_run() {
  # $1 case name; optional $2 evidence directory. Prints the exit code; the
  # output is in ${D_DIR}/<case>/out.txt and err.txt.
  local ev="${2:-${D_DIR}/$1/evidence}" rc=0
  (
    cd "$SC_REPO_ROOT" || exit 1
    SC_OPS_EVIDENCE_SOURCE_DIR="${D_DIR}/$1/src" SC_OPS_EVIDENCE_DIR="$ev" \
      bash "${SC_REPO_ROOT}/scripts/archive-evidence.sh" </dev/null
  ) >"${D_DIR}/$1/out.txt" 2>"${D_DIR}/$1/err.txt" || rc=$?
  printf '%s' "$rc"
}
d_index() {
  # $1 case name. Prints the path of the one INDEX.txt written for the case.
  find "${D_DIR}/$1/evidence" -mindepth 2 -maxdepth 2 -name INDEX.txt -type f 2>/dev/null | head -n 1
}

# D1: summary of HEAD, 0 failed gates: exit 0; records labelled; tfvars excluded.
d_make d1 "$D_HEAD" 0
d1_rc="$(d_run d1)"
d1_idx="$(d_index d1)"
t_eq D1.rc "0" "$d1_rc" "archive of a passing check of HEAD: exit 0 ($(grep '^SCHOLARCHAIN RESULT' "${D_DIR}/d1/out.txt" "${D_DIR}/d1/err.txt" | head -n 1))"
if [ -n "$d1_idx" ] && grep -q "^CHECK-SUMMARY .*git_sha=${D_HEAD} tree=clean failed_blocking_gates=0" "$d1_idx" &&
  grep -q "^REVISION .*package-20261113T000001Z.txt git_sha=${D_HEAD} (HEAD) tree_state=clean" "$d1_idx" &&
  grep -q "^INFO-REVISION-NOT-HEAD .*package-20261113T000002Z.txt git_sha=${D_OTHER}" "$d1_idx" &&
  grep -q '^records_naming_another_commit=1$' "$d1_idx" && grep -q '^evidence_problems=0$' "$d1_idx" &&
  [ ! -e "$(dirname "$d1_idx")/EVIDENCE-PROBLEM" ]; then
  t_pass D1.index "INDEX.txt: CHECK-SUMMARY of HEAD, REVISION (HEAD) and INFO-REVISION-NOT-HEAD lines, 0 problems, no EVIDENCE-PROBLEM file"
else
  t_fail D1.index "INDEX.txt lines missing (index: '${d1_idx}')"
fi
if [ -n "$d1_idx" ] && grep -q '^SKIPPED-EXCLUDED .*course.tfvars' "$d1_idx" &&
  [ -z "$(find "$(dirname "$d1_idx")" -name '*.tfvars' -print)" ]; then
  t_pass D1.tfvars "a *.tfvars file is listed SKIPPED-EXCLUDED and not copied (R1-N10)"
else
  t_fail D1.tfvars "the *.tfvars file was not excluded"
fi

# D2: the newest summary names ANOTHER commit: exit 8, CHECK-LOG-REVISION-MISMATCH.
d_make d2 "$D_OTHER" 0
d2_rc="$(d_run d2)"
d2_idx="$(d_index d2)"
if [ "$d2_rc" = "8" ] && [ -n "$d2_idx" ] && grep -q "^CHECK-LOG-REVISION-MISMATCH .*git_sha=${D_OTHER}" "$d2_idx" &&
  [ -f "$(dirname "$d2_idx")/EVIDENCE-PROBLEM" ] && grep -q 'EVIDENCE PROBLEM: CHECK-LOG-REVISION-MISMATCH' "${D_DIR}/d2/err.txt"; then
  t_pass D2 "summary of another commit: exit 8, CHECK-LOG-REVISION-MISMATCH indexed and printed, EVIDENCE-PROBLEM written"
else
  t_fail D2 "summary of another commit: exit ${d2_rc} (expected 8 with CHECK-LOG-REVISION-MISMATCH)"
fi

# D3: a summary of HEAD with failed gates: exit 8, CHECK-FAILED.
d_make d3 "$D_HEAD" 2
d3_rc="$(d_run d3)"
d3_idx="$(d_index d3)"
if [ "$d3_rc" = "8" ] && [ -n "$d3_idx" ] && grep -q '^CHECK-FAILED .*failed_blocking_gates=2' "$d3_idx" &&
  ! grep -q '^CHECK-LOG-REVISION-MISMATCH' "$d3_idx"; then
  t_pass D3 "summary with failed_blocking_gates=2: exit 8, CHECK-FAILED (no revision mismatch)"
else
  t_fail D3 "summary with failed gates: exit ${d3_rc} (expected 8 with CHECK-FAILED)"
fi

# D4: an unreadable sub-directory in a gathered source: exit 8, LIST-ERROR.
d_make d4 "$D_HEAD" 0
mkdir -p "${D_DIR}/d4/src/smoke-runs/local-1/http"
printf 'x\n' >"${D_DIR}/d4/src/smoke-runs/local-1/http/r.json"
chmod 000 "${D_DIR}/d4/src/smoke-runs/local-1/http"
if [ "$(id -u)" = "0" ]; then
  t_skip D4 "running as root: an unreadable directory cannot be made"
else
  d4_rc="$(d_run d4)"
  d4_idx="$(d_index d4)"
  if [ "$d4_rc" = "8" ] && [ -n "$d4_idx" ] && grep -q '^LIST-ERROR smoke-runs: find exited' "$d4_idx" &&
    grep -q '^FOUND .*smoke-record.txt' "$d4_idx"; then
    t_pass D4 "unreadable directory: exit 8, LIST-ERROR indexed, the readable files still archived"
  else
    t_fail D4 "unreadable directory: exit ${d4_rc} (expected 8 with LIST-ERROR)"
  fi
fi
chmod 755 "${D_DIR}/d4/src/smoke-runs/local-1/http"

# D5: an evidence directory inside a gathered source is refused (R1-N9).
d_make d5 "$D_HEAD" 0
d5_rc="$(d_run d5 "${D_DIR}/d5/src/smoke-runs/evidence")"
if [ "$d5_rc" = "2" ] && [ ! -e "${D_DIR}/d5/src/smoke-runs/evidence" ] && grep -q 'lies under the gathered source' "${D_DIR}/d5/err.txt"; then
  t_pass D5 "SC_OPS_EVIDENCE_DIR under target smoke-runs source: refused, exit 2, nothing created"
else
  t_fail D5 "overlap: exit ${d5_rc} (expected 2, no directory created)"
fi

printf 'SCRIPT-TESTS RESULT passed=%s failed=%s skipped=%s work=%s\n' "$SC_PASSED" "$SC_FAILED" "$SC_SKIPPED" "$SC_WORK"
[ "$SC_FAILED" -eq 0 ]
