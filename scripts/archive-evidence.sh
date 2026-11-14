#!/usr/bin/env bash
# ScholarChain archive-evidence.sh: gather the local evidence of one commit
# into a new, versioned directory with a checksum manifest, then pattern-scan
# it for secret shapes (spec Phase 13, script 8). Local only: no AWS contact,
# no Docker or sbt call; the S3 prefix variant is out of scope offline.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY).
#
# Archive: <repo>/target/evidence/<revision>-<UTC timestamp>/ where revision is
# HEAD, or <HEAD>-dirty for a dirty tree. The directory must not exist yet
# (nothing is ever overwritten). Each source is COPIED (never moved); a source
# that is absent is listed as MISSING in INDEX.txt, never fabricated.
#
#   check-logs/        *.log and check-summary.txt from the newest directory
#                      under target/check-logs/ that holds a check-summary.txt
#                      (scripts/check.sh), or from --check-log-dir <dir>
#                      (must be under <repo>/target/, must hold
#                      check-summary.txt, and must not be or lie under
#                      target/terraform-plans; finding T1-m2)
#   plans/             <plan>.meta files from target/terraform-plans/ (plan file
#                      name, plan sha256, commit, Region). The saved plans and
#                      their .log copies are NOT archived: a saved plan holds
#                      every variable value (scripts/plan.sh header).
#   packages/          package records and checksum files from target/packages/
#                      (scripts/package.sh: jar sha256, image ID, revision label)
#   pipeline-runs/     provenance records from target/pipeline-runs/*.json
#                      (scripts/run-bounded-pipeline.sh)
#   experiment-runs/   EVERY regular file of every target/experiment-runs/<id>-<ts>/
#                      directory, to depth 4: record.json, the manifest copy
#                      and any raw result file (human decision D2, findings
#                      T1-m6, T3-F1; scripts/run-experiment.sh)
#   smoke-runs/        every regular file of every target/smoke-runs/*/
#                      directory (smoke-record.txt, the request and response
#                      JSON files, http/), EXCEPT container.log, which stays
#                      under target/smoke-runs and is listed NOT-GATHERED
#                      (a full container log was 37556714 bytes on
#                      2026-11-13; scripts/smoke-test.sh --local)
#   releases/          release and rollback records from target/releases/
#                      (scripts/deploy.sh, scripts/rollback.sh); their
#                      image_digest= lines (the ECR image digest, finding T1-M2)
#                      are also listed in INDEX.txt as IMAGE-DIGEST lines
#   CloudWatch metric exports: MISSING by design offline (no cloud call).
# Every source directory above is read under <repo>/target/, or under
# SC_OPS_EVIDENCE_SOURCE_DIR when that is set (Configuration).
# Only regular files are copied (no symbolic links), each at most
# SC_OPS_EVIDENCE_MAX_FILE_BYTES; a larger file is listed SKIPPED-TOO-LARGE.
# Never copied, wherever found (listed SKIPPED-EXCLUDED): saved plans and plan
# logs (*.tfplan, *.tfplan.*), Terraform state (*.tfstate*), Terraform
# variable files (*.tfvars, *.tfvars.*; repair round 3, R1-N10), anything under
# a terraform-plans or .terraform directory, and names of the docs/agents.md
# section 12 secret classes (.env*, *.pem, *.key, *.p12, *.pfx, *.jks,
# id_rsa*, id_ed25519*, credentials, .netrc).
#
# Revision checks (repair round 3, findings R1-N1 and R1-N3). The archive is
# named after HEAD, so the script states, item by item, which commit the
# gathered evidence names. WHAT IS CHECKED:
#   - check-summary.txt of the chosen check-log directory: its git_sha=, tree=
#     and failed_blocking_gates= lines (written by scripts/check.sh). A git_sha
#     other than HEAD (or none) is an EVIDENCE PROBLEM, indexed as
#     CHECK-LOG-REVISION-MISMATCH. A failed_blocking_gates value other than 0
#     (or none) is an EVIDENCE PROBLEM, indexed as CHECK-FAILED. The summary's
#     tree= and this archive's tree state are indexed as INFO-CHECK-TREE when
#     either is not clean.
#   - every gathered RECORD (package-*.txt, smoke-record.txt, experiment
#     record.json, pipeline-runs/*.json, releases/release-*.txt and
#     rollback-*.txt): the first git_sha=<40 hex> line (text records) or
#     "gitSha": "<40 hex>" (JSON records), and tree_state= or "treeState".
#     Indexed as REVISION (it names HEAD), INFO-REVISION-NOT-HEAD (it names
#     another commit: kept as history, NOT evidence of this commit; not a
#     failure) or INFO-REVISION-NOT-RECORDED (it names no commit, for example
#     a rollback record, whose SHAs are image tags). The other files of a run
#     directory (checksums-*.sha256, the smoke JSON files, raw experiment
#     files) are not labelled one by one; they belong to the record in the
#     same directory.
#   - every directory listing (find): a failure, for example an unreadable
#     sub-directory, is an EVIDENCE PROBLEM, indexed as LIST-ERROR; the files
#     that could be listed are still archived; find's own message goes to
#     stderr. Nothing is dropped silently.
# WHAT IS NOT CHECKED: whether the CONTENT of a dirty tree at the time of a
# check, package, smoke or experiment run equals the current dirty tree (a
# dirty tree is not identified by its commit); whether a log or record was
# changed after it was written; whether the check-log files other than
# check-summary.txt belong to the same check run; whether an older check run
# of HEAD exists when the newest summary names another commit (the newest by
# name is taken and flagged, never replaced). EVERY evidence problem is
# printed, indexed in INDEX.txt, listed in the file EVIDENCE-PROBLEM of the
# archive, and ends the script with exit 8 (after the secret scan, which
# takes precedence with exit 6 or 7).
#
# Overlap refusal (repair round 3, R1-N9): SC_OPS_EVIDENCE_DIR must not be,
# lie under, or contain any gathered source directory (the check-log
# directory and the sources listed above), checked on the literal path and
# again on the physical path; otherwise an archive would copy its own earlier
# copies (exit 2).
#
# Then: INDEX.txt (what was found, MISSING, SKIPPED, IMAGE-DIGEST),
# MANIFEST.sha256 (sha256 of every archived file, shasum format, paths
# relative to the archive), and a SECRET-SHAPE PATTERN SCAN of the archive
# (scripts/lib/secret-scan.sh, which lists the patterns). The scan is a
# pattern grep, not a proof that no secret is present. Patterns: AWS access
# key IDs, AWS secret access key assignments, PEM private-key headers, GitHub
# tokens, Slack tokens, sk- API key shapes, the Voyage key shape (ASSUMED,
# UNVERIFIED), Authorization: Bearer tokens, JWTs, AWS session token
# assignments and 64-hex values next to a token, bearer, secret, api_key or
# password name (repair round 3, R1-N10; a bare 64-hex value is NOT matched,
# because every sha256 has that shape), and standalone 12-digit
# numbers (the AWS account ID shape; bounded by non-alphanumeric characters,
# so hex hashes are not matched; searched after every canonical UUID is
# masked, so the 12-digit last group of a run ID is not matched, finding
# T1-M1). A hit fails the script (exit 6): it prints the FILE, LINE NUMBER and
# PATTERN NAME, never the matched text, and writes SECRET-SCAN-FAILED in the
# archive. A scan that could not complete (grep exit 2 or more, a sed or cut
# failure, an unlistable directory) also fails it (exit 7) and writes
# SECRET-SCAN-FAILED: an error is never read as 0 hits (finding T1-m1). The
# archive is kept for the human to inspect and remove; it must not be shared.
#
# Arguments
#   --check-log-dir <dir>   check logs to archive (default: newest directory
#                           under target/check-logs/ with a check-summary.txt);
#                           must be under <repo>/target/, must hold
#                           check-summary.txt, not under target/terraform-plans
#
# Configuration (environment variables; names only)
#   SC_OPS_EVIDENCE_DIR             default <repo>/target/evidence; must be under
#                                   <repo>/target/
#   SC_OPS_EVIDENCE_MAX_FILE_BYTES  default 52428800 (50 MiB; a full sbt check
#                                   log was a few MB in Phases 11 and 12, an
#                                   assumption from file sizes, not a limit
#                                   measured here), 1024..1073741824
#   SC_OPS_EVIDENCE_SOURCE_DIR      default <repo>/target (the ONLY value for
#                                   real evidence). Set by the offline harness
#                                   scripts/tests/run-script-tests.sh to a
#                                   synthetic tree; must be under
#                                   <repo>/target/ and exist.
#
# Usage
#   scripts/archive-evidence.sh
#   scripts/archive-evidence.sh --check-log-dir target/phase13-logs/check
#
# Exit codes: 0 archived, no secret-shape hit, no evidence problem; 1
# unexpected command failure (the command's own code is printed); 2 refused
# (arguments, directories, overlap, scripts/lib/secret-scan.sh missing); 6
# secret-shape pattern hit (archive kept, marked SECRET-SCAN-FAILED); 7 the
# secret scan could not complete (archive kept, marked SECRET-SCAN-FAILED); 8
# evidence problem: CHECK-LOG-REVISION-MISMATCH, CHECK-FAILED,
# CHECK-SUMMARY-UNREADABLE or LIST-ERROR (archive kept, marked
# EVIDENCE-PROBLEM; repair round 3: no earlier code meant this, so 8 is new).
# When the scan fails AND an evidence problem exists, the exit is 6 or 7 and
# EVIDENCE-PROBLEM is still written.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="archive-evidence.sh"
readonly SC_TOTAL=5
SC_STEP_NO=0
SC_STEP_NAME="startup"

sc_step() {
  SC_STEP_NO="$1"
  SC_STEP_NAME="$2"
  printf 'SCHOLARCHAIN STEP %s/%s %s START (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_ok() {
  printf 'SCHOLARCHAIN STEP %s/%s %s OK (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_fail() {
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): %s\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$1" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=%s\n' "$SC_SCRIPT" "$2" >&2
  exit "$2"
}

sc_on_err() {
  local rc="$1" line="$2" cmd="$3"
  trap - ERR
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): command at line %s exited %s: %s\n' \
    "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=1 (command exit %s)\n' "$SC_SCRIPT" "$rc" >&2
  exit 1
}
trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

sc_sha256() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | cut -d ' ' -f 1
  else
    sha256sum "$1" | cut -d ' ' -f 1
  fi
}

sc_under_target() {
  # $1 label, $2 path (absolute or relative). Prints nothing; sets SC_PINNED
  # to the absolute path, refusing anything outside <repo>/target/.
  local p="$2"
  case "$p" in
    /*) ;;
    *) p="$(pwd -P)/${p}" ;;
  esac
  case "/${p}/" in
    */../* | */./*) sc_fail "$1 must not contain . or .. path segments" 2 ;;
  esac
  p="${p%/}"
  case "${p}/" in
    "${SC_REPO_ROOT}/target/"?*) ;;
    *) sc_fail "$1 must be under ${SC_REPO_ROOT}/target/" 2 ;;
  esac
  SC_PINNED="$p"
}

sc_ancestor_under_target() {
  # $1 label, $2 absolute path that may not exist yet. Resolves its nearest
  # EXISTING ancestor physically and refuses unless that is the repository
  # root, <repo>/target or below, so `mkdir -p` cannot create directories
  # through a symbolic link outside the repository (finding T1-i1).
  local a="$2"
  while [ ! -d "$a" ]; do a="$(dirname "$a")"; done
  a="$(cd "$a" && pwd -P)"
  case "${a}/" in
    "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
    *) sc_fail "$1 resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
  esac
}

sc_excluded_name() {
  # $1 path. Returns 0 for what is never archived (header): saved plans and
  # their logs, state, terraform-plans and .terraform directories, and the
  # docs/agents.md section 12 secret file classes.
  local base
  base="$(basename "$1")"
  case "/$1/" in
    */terraform-plans/* | */.terraform/*) return 0 ;;
  esac
  case "$base" in
    *.tfplan | *.tfplan.* | *.tfstate | *.tfstate.* | *.tfvars | *.tfvars.* | .env | .env.* | *.pem | *.key | *.p12 | *.pfx | *.jks | id_rsa* | id_ed25519* | credentials | .netrc) return 0 ;;
  esac
  return 1
}

SC_INDEX_LINES=""
sc_index() {
  # $1 status (FOUND, MISSING, NOT-GATHERED, SKIPPED-*, IMAGE-DIGEST,
  # CHECK-SUMMARY, REVISION, INFO-*, or an evidence-problem kind), $2 item
  SC_INDEX_LINES="${SC_INDEX_LINES}$1 $2"$'\n'
  printf '%s %s\n' "$1" "$2"
}

SC_PROBLEMS=0
SC_PROBLEM_LINES=""
sc_problem() {
  # $1 kind (CHECK-LOG-REVISION-MISMATCH, CHECK-FAILED,
  # CHECK-SUMMARY-UNREADABLE, LIST-ERROR), $2 detail. Indexed, printed to
  # stderr, and counted: the script ends with exit 8 (header).
  sc_index "$1" "$2"
  SC_PROBLEM_LINES="${SC_PROBLEM_LINES}$1 $2"$'\n'
  SC_PROBLEMS=$((SC_PROBLEMS + 1))
  printf 'EVIDENCE PROBLEM: %s %s\n' "$1" "$2" >&2
}

SC_LIST=""
sc_find_list() {
  # $1 label, then the find arguments. Sets SC_LIST to the sorted output. A
  # find failure (exit not 0, for example an unreadable sub-directory) is a
  # LIST-ERROR evidence problem, never silently fewer files (R1-N3); the
  # files find could list are still returned; find's message goes to stderr.
  local label="$1" rc=0
  shift
  SC_LIST="$(trap - ERR; find "$@")" || rc=$?
  if [ "$rc" -ne 0 ]; then
    sc_problem LIST-ERROR "${label}: find exited ${rc} (message above on stderr); files under an unreadable directory may be missing from this archive"
  fi
  SC_LIST="$(printf '%s\n' "$SC_LIST" | sort)"
}

sc_record_value() {
  # $1 file, $2 text key (git_sha or tree_state), $3 JSON key (gitSha or
  # treeState), $4 value ERE. Prints the first value, or nothing.
  sed -n -E "s/^${2}=(${4})\$/\\1/p; s/^[[:space:]]*\"${3}\"[[:space:]]*:[[:space:]]*\"(${4})\",?[[:space:]]*\$/\\1/p" "$1" | sed -n 1p
}

SC_NOT_HEAD=0
sc_label_revision() {
  # $1 source record, $2 its repository-relative path (header, R1-N1).
  local sha tree
  sha="$(sc_record_value "$1" git_sha gitSha '[0-9a-f]{40}')"
  tree="$(sc_record_value "$1" tree_state treeState 'clean|dirty')"
  if [ -z "$sha" ]; then
    sc_index INFO-REVISION-NOT-RECORDED "$2 (the record names no git_sha; not attributed to any commit)"
  elif [ "$sha" = "$SC_GIT_SHA" ]; then
    if [ "$tree" = "clean" ]; then
      sc_index REVISION "$2 git_sha=${sha} (HEAD) tree_state=clean"
    else
      sc_index REVISION "$2 git_sha=${sha} (HEAD) tree_state=${tree:-NONE} (a dirty or unrecorded tree: the content is not identified by the commit; not compared)"
    fi
  else
    sc_index INFO-REVISION-NOT-HEAD "$2 git_sha=${sha} tree_state=${tree:-NONE}, not HEAD ${SC_GIT_SHA}: kept as history, NOT evidence of this commit"
    SC_NOT_HEAD=$((SC_NOT_HEAD + 1))
  fi
}

sc_check_summary() {
  # $1 check-summary.txt of the chosen check-log directory (header, R1-N1).
  local f="$1" rel sha tree failed
  rel="${f#"${SC_REPO_ROOT}/"}"
  if [ -L "$f" ] || [ ! -f "$f" ] || [ ! -r "$f" ]; then
    sc_problem CHECK-SUMMARY-UNREADABLE "${rel}: not a readable regular file; the check result and its commit are unknown"
    return 0
  fi
  sha="$(sed -n 's/^git_sha=//p' "$f" | sed -n 1p)"
  tree="$(sed -n 's/^tree=//p' "$f" | sed -n 1p)"
  failed="$(sed -n 's/^failed_blocking_gates=//p' "$f" | sed -n 1p)"
  sc_index CHECK-SUMMARY "${rel} git_sha=${sha:-NONE} tree=${tree:-NONE} failed_blocking_gates=${failed:-NONE}"
  if [ "$sha" != "$SC_GIT_SHA" ]; then
    sc_problem CHECK-LOG-REVISION-MISMATCH "${rel} records git_sha=${sha:-NONE}, but this archive is named for HEAD ${SC_GIT_SHA}: these check logs are NOT the check of this commit"
  fi
  if [ "$failed" != "0" ]; then
    sc_problem CHECK-FAILED "${rel} records failed_blocking_gates=${failed:-NONE}, not 0: that check did not pass"
  fi
  if [ "$tree" != "clean" ] || [ "$SC_TREE_STATE" != "clean" ]; then
    sc_index INFO-CHECK-TREE "the check ran on a ${tree:-NONE} tree and this archive's tree is ${SC_TREE_STATE}: dirty content is not identified by the commit and is NOT compared"
  fi
}

sc_overlap_refuse() {
  # $1 evidence root (absolute, no trailing slash). Refuses (exit 2) when it
  # is, lies under, or contains a gathered source directory (R1-N9).
  local e="${1%/}" s
  while IFS= read -r s; do
    [ -n "$s" ] || continue
    case "${e}/" in
      "${s}/"*) sc_fail "SC_OPS_EVIDENCE_DIR ${e} is or lies under the gathered source ${s}; an archive would copy its own earlier copies" 2 ;;
    esac
    case "${s}/" in
      "${e}/"*) sc_fail "the gathered source ${s} lies under SC_OPS_EVIDENCE_DIR ${e}; an archive would be gathered as evidence" 2 ;;
    esac
  done <<EOF
$SC_SOURCE_DIRS
EOF
}

sc_copy_file() {
  # $1 source file, $2 destination directory inside the archive.
  local src="$1" dest_dir="$2" size rel
  rel="${src#"${SC_REPO_ROOT}/"}"
  if sc_excluded_name "$rel"; then
    sc_index SKIPPED-EXCLUDED "${rel} (plan, state, tfvars or secret-class name; never archived)"
    return 0
  fi
  if [ -L "$src" ] || [ ! -f "$src" ]; then
    sc_index SKIPPED-NOT-REGULAR "$rel"
    return 0
  fi
  size="$(wc -c <"$src" | tr -d ' ')"
  if [ "$size" -gt "$SC_MAX_BYTES" ]; then
    sc_index SKIPPED-TOO-LARGE "${rel} (${size} bytes > ${SC_MAX_BYTES})"
    return 0
  fi
  mkdir -p "$dest_dir"
  cp -p "$src" "${dest_dir}/"
  sc_index FOUND "$rel"
  SC_COPIED=$((SC_COPIED + 1))
  case "/${rel}" in
    */package-*.txt | */smoke-record.txt | */record.json | */pipeline-runs/*.json | */releases/release-*.txt | */releases/rollback-*.txt)
      sc_label_revision "$src" "$rel"
      ;;
  esac
}

sc_copy_matches() {
  # $1 label, $2 source directory, $3 find -name pattern, $4 max depth,
  # $5 archive sub-directory, $6 optional base name that is listed
  # NOT-GATHERED instead of copied.
  local label="$1" src_dir="$2" pattern="$3" depth="$4" sub="$5" skip_name="${6:-}" list f count=0
  if [ ! -d "$src_dir" ]; then
    sc_index MISSING "${label}: ${src_dir#"${SC_REPO_ROOT}/"}/ does not exist"
    return 0
  fi
  sc_find_list "$label" "$src_dir" -mindepth 1 -maxdepth "$depth" -name "$pattern" \( -type f -o -type l \)
  list="$SC_LIST"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    if [ -n "$skip_name" ] && [ "$(basename "$f")" = "$skip_name" ]; then
      sc_index NOT-GATHERED "${f#"${SC_REPO_ROOT}/"} (kept in place; see the header)"
      continue
    fi
    local rel_dir
    rel_dir="$(dirname "${f#"${src_dir}/"}")"
    if [ "$rel_dir" = "." ]; then
      sc_copy_file "$f" "${SC_ARCHIVE}/${sub}"
    else
      sc_copy_file "$f" "${SC_ARCHIVE}/${sub}/${rel_dir}"
    fi
    count=$((count + 1))
  done <<EOF
$list
EOF
  [ "$count" -gt 0 ] || sc_index MISSING "${label}: no ${pattern} under ${src_dir#"${SC_REPO_ROOT}/"}/"
}

# --------------------------------------------------------------- arguments
SC_CHECK_LOG_ARG=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --check-log-dir) [ "$#" -ge 2 ] || sc_fail "--check-log-dir needs a value" 2; SC_CHECK_LOG_ARG="$2"; shift 2 ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git find cp grep awk wc sort; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
command -v shasum >/dev/null 2>&1 || command -v sha256sum >/dev/null 2>&1 || sc_fail "neither shasum nor sha256sum found" 2
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_TOPLEVEL="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
[ -n "$SC_TOPLEVEL" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
SC_REPO_ROOT="$(cd "$SC_TOPLEVEL" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
SC_MAX_BYTES="${SC_OPS_EVIDENCE_MAX_FILE_BYTES:-52428800}"
case "$SC_MAX_BYTES" in
  '' | *[!0-9]* | 0[0-9]*) sc_fail "SC_OPS_EVIDENCE_MAX_FILE_BYTES must be a positive integer without a leading zero" 2 ;;
esac
if [ "$SC_MAX_BYTES" -lt 1024 ] || [ "$SC_MAX_BYTES" -gt 1073741824 ]; then
  sc_fail "SC_OPS_EVIDENCE_MAX_FILE_BYTES is outside 1024..1073741824" 2
fi
SC_LIB_SCAN="${SC_SCRIPT_ROOT}/scripts/lib/secret-scan.sh"
[ -f "$SC_LIB_SCAN" ] || sc_fail "scripts/lib/secret-scan.sh not found; the secret scan cannot run" 2
# shellcheck source=/dev/null
. "$SC_LIB_SCAN"
sc_under_target SC_OPS_EVIDENCE_DIR "${SC_OPS_EVIDENCE_DIR:-${SC_REPO_ROOT}/target/evidence}"
SC_EVIDENCE_ROOT="$SC_PINNED"
if [ -n "${SC_OPS_EVIDENCE_SOURCE_DIR:-}" ]; then
  sc_under_target SC_OPS_EVIDENCE_SOURCE_DIR "$SC_OPS_EVIDENCE_SOURCE_DIR"
  [ -d "$SC_PINNED" ] || sc_fail "SC_OPS_EVIDENCE_SOURCE_DIR ${SC_PINNED} does not exist" 2
  SC_T="$(cd "$SC_PINNED" && pwd -P)"
  case "${SC_T}/" in
    "${SC_REPO_ROOT}/target/"?*) ;;
    *) sc_fail "SC_OPS_EVIDENCE_SOURCE_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
  esac
  printf 'NOTE: SC_OPS_EVIDENCE_SOURCE_DIR is set: sources are read under %s, not %s/target (harness use; not real evidence)\n' "$SC_T" "$SC_REPO_ROOT" >&2
else
  SC_T="${SC_REPO_ROOT}/target"
fi
SC_CHECK_LOG_DIR=""
if [ -n "$SC_CHECK_LOG_ARG" ]; then
  sc_under_target --check-log-dir "$SC_CHECK_LOG_ARG"
  SC_CHECK_LOG_DIR="$SC_PINNED"
  [ -d "$SC_CHECK_LOG_DIR" ] || sc_fail "--check-log-dir ${SC_CHECK_LOG_DIR} does not exist" 2
  # Finding T1-m2: physical path, never the plan directory, and only a
  # directory that scripts/check.sh wrote (it holds check-summary.txt).
  SC_CHECK_LOG_DIR="$(cd "$SC_CHECK_LOG_DIR" && pwd -P)"
  case "${SC_CHECK_LOG_DIR}/" in
    "${SC_REPO_ROOT}/target/"?*) ;;
    *) sc_fail "--check-log-dir resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
  esac
  case "${SC_CHECK_LOG_DIR}/" in
    */terraform-plans/*) sc_fail "--check-log-dir must not be or lie under target/terraform-plans (plan logs hold every variable value; they are never archived)" 2 ;;
  esac
  if [ ! -f "${SC_CHECK_LOG_DIR}/check-summary.txt" ] || [ -L "${SC_CHECK_LOG_DIR}/check-summary.txt" ]; then
    sc_fail "--check-log-dir ${SC_CHECK_LOG_DIR} holds no check-summary.txt; only a log directory written by scripts/check.sh is archived" 2
  fi
elif [ -d "${SC_T}/check-logs" ]; then
  # Newest by name among the directories that hold a check-summary.txt:
  # scripts/check.sh names its directories by UTC timestamp and writes the
  # summary last, so an interrupted run is not taken. An older run may then
  # be the newest summary: its commit and result are checked in step 2
  # (R1-N1), never assumed.
  sc_find_list check-log-search "${SC_T}/check-logs" -mindepth 2 -maxdepth 2 -type f -name check-summary.txt
  SC_CHECK_LOG_DIR="$(printf '%s\n' "$SC_LIST" | sed '/^$/d' | tail -n 1)"
  [ -z "$SC_CHECK_LOG_DIR" ] || SC_CHECK_LOG_DIR="$(dirname "$SC_CHECK_LOG_DIR")"
fi
# R1-N9: the sources this run gathers from (physical paths for SC_T and the
# check-log directory; the others are SC_T children).
SC_SOURCE_DIRS="${SC_T}/check-logs
${SC_T}/terraform-plans
${SC_T}/packages
${SC_T}/pipeline-runs
${SC_T}/experiment-runs
${SC_T}/smoke-runs
${SC_T}/releases
${SC_CHECK_LOG_DIR}"
sc_overlap_refuse "$SC_EVIDENCE_ROOT"
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
if [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain)" ]; then
  SC_TREE_STATE="dirty"
  SC_REVISION="${SC_GIT_SHA}-dirty"
else
  SC_TREE_STATE="clean"
  SC_REVISION="$SC_GIT_SHA"
fi
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
sc_ancestor_under_target SC_OPS_EVIDENCE_DIR "$SC_EVIDENCE_ROOT"
mkdir -p "$SC_EVIDENCE_ROOT"
SC_EVIDENCE_ROOT="$(cd "$SC_EVIDENCE_ROOT" && pwd -P)"
case "${SC_EVIDENCE_ROOT}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_EVIDENCE_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
sc_overlap_refuse "$SC_EVIDENCE_ROOT"
SC_ARCHIVE="${SC_EVIDENCE_ROOT}/${SC_REVISION}-${SC_STAMP}"
[ ! -e "$SC_ARCHIVE" ] || sc_fail "archive ${SC_ARCHIVE} already exists; nothing is overwritten" 2
mkdir "$SC_ARCHIVE"
printf 'git sha: %s (tree %s)\narchive: %s\n' "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_ARCHIVE"
[ "$SC_TREE_STATE" = "clean" ] || printf 'WARNING: dirty tree: the archive is named %s-... and is not the evidence of a commit\n' "$SC_REVISION" >&2
sc_ok

# ------------------------------------------------------------------ 2 gather
sc_step 2 gather
SC_COPIED=0
if [ -n "$SC_CHECK_LOG_DIR" ]; then
  sc_copy_matches check-logs "$SC_CHECK_LOG_DIR" '*.log' 1 check-logs
  sc_copy_matches check-summary "$SC_CHECK_LOG_DIR" 'check-summary.txt' 1 check-logs
  # R1-N1: which commit the check logs name, and whether that check passed.
  sc_check_summary "${SC_CHECK_LOG_DIR}/check-summary.txt"
else
  sc_index MISSING "check-logs: no check-log directory with a check-summary.txt under ${SC_T#"${SC_REPO_ROOT}/"}/check-logs/ and no --check-log-dir (scripts/check.sh has not completed here)"
fi
# Plan metadata is the ONE file kind taken from target/terraform-plans: only
# regular files named *.tfplan.meta at depth 1 (find -type f does not follow
# or list symbolic links). This loop does not use sc_copy_file, whose
# exclusions refuse every path under terraform-plans; saved plans and their
# .log copies are never matched here.
SC_PLAN_DIR_T="${SC_T}/terraform-plans"
if [ -d "$SC_PLAN_DIR_T" ]; then
  sc_find_list plan-metadata "$SC_PLAN_DIR_T" -mindepth 1 -maxdepth 1 -name '*.tfplan.meta' -type f
  SC_META_LIST="$(printf '%s\n' "$SC_LIST" | sed '/^$/d')"
  if [ -n "$SC_META_LIST" ]; then
    while IFS= read -r f; do
      [ -n "$f" ] || continue
      size="$(wc -c <"$f" | tr -d ' ')"
      if [ "$size" -gt "$SC_MAX_BYTES" ]; then
        sc_index SKIPPED-TOO-LARGE "${f#"${SC_REPO_ROOT}/"} (${size} bytes > ${SC_MAX_BYTES})"
        continue
      fi
      mkdir -p "${SC_ARCHIVE}/plans"
      cp -p "$f" "${SC_ARCHIVE}/plans/"
      sc_index FOUND "${f#"${SC_REPO_ROOT}/"}"
      SC_COPIED=$((SC_COPIED + 1))
    done <<EOF
$SC_META_LIST
EOF
  else
    sc_index MISSING "plan-metadata: no *.tfplan.meta under target/terraform-plans/"
  fi
else
  sc_index MISSING "plan-metadata: target/terraform-plans/ does not exist"
fi
sc_copy_matches package-records "${SC_T}/packages" 'package-*.txt' 2 packages
sc_copy_matches package-checksums "${SC_T}/packages" 'checksums-*.sha256' 2 packages
sc_copy_matches pipeline-runs "${SC_T}/pipeline-runs" '*.json' 1 pipeline-runs
# Human decision D2 (T1-m6, T3-F1): every raw file of every experiment run.
sc_copy_matches experiment-runs "${SC_T}/experiment-runs" '*' 4 experiment-runs
# Every smoke-run file except the container log (header).
sc_copy_matches smoke-runs "${SC_T}/smoke-runs" '*' 3 smoke-runs container.log
sc_copy_matches release-records "${SC_T}/releases" 'release-*.txt' 1 releases
sc_copy_matches rollback-records "${SC_T}/releases" 'rollback-*.txt' 1 releases
sc_index MISSING "cloudwatch-metric-exports: not gathered offline (no cloud call in this script)"
# Finding T1-M2: the image digests recorded by deploy.sh and rollback.sh.
SC_DIGESTS=0
if [ -d "${SC_ARCHIVE}/releases" ]; then
  for f in "${SC_ARCHIVE}"/releases/*.txt; do
    [ -f "$f" ] || continue
    d="$(sed -n 's/^image_digest=//p' "$f" | head -n 1)"
    if [ -n "$d" ]; then
      sc_index IMAGE-DIGEST "releases/$(basename "$f") ${d}"
      SC_DIGESTS=$((SC_DIGESTS + 1))
    else
      sc_index IMAGE-DIGEST "releases/$(basename "$f") NONE-RECORDED (a record written before image_digest= existed)"
    fi
  done
fi
[ "$SC_DIGESTS" -gt 0 ] || sc_index MISSING "image-digests: no release or rollback record with image_digest= (no deploy has run here)"
printf 'files copied: %s; image digests: %s; records naming another commit: %s; evidence problems: %s\n' \
  "$SC_COPIED" "$SC_DIGESTS" "$SC_NOT_HEAD" "$SC_PROBLEMS"
sc_ok

# ------------------------------------------------------------------- 3 index
sc_step 3 index
{
  printf 'ScholarChain evidence archive\n'
  printf 'created_utc=%s\n' "$SC_STAMP"
  printf 'git_sha=%s\ntree_state=%s\nrevision=%s\n' "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_REVISION"
  printf 'files_copied=%s\n' "$SC_COPIED"
  printf 'max_file_bytes=%s\n' "$SC_MAX_BYTES"
  printf 'records_naming_another_commit=%s\n' "$SC_NOT_HEAD"
  printf 'evidence_problems=%s\n' "$SC_PROBLEMS"
  printf 'secret_scan=pattern grep, not a proof (scripts/lib/secret-scan.sh patterns: %s)\n' "$(sc_secret_pattern_names)"
  printf '%s' "$SC_INDEX_LINES"
} >"${SC_ARCHIVE}/INDEX.txt"
if [ "$SC_PROBLEMS" -gt 0 ]; then
  {
    printf 'This archive has %s evidence problem(s); it is NOT clean evidence of %s. See INDEX.txt.\n' "$SC_PROBLEMS" "$SC_REVISION"
    printf '%s' "$SC_PROBLEM_LINES"
  } >"${SC_ARCHIVE}/EVIDENCE-PROBLEM"
fi
sc_ok

# ---------------------------------------------------------------- 4 manifest
sc_step 4 manifest
(
  cd "$SC_ARCHIVE"
  find . -type f ! -name MANIFEST.sha256 -print | sed 's#^\./##' | LC_ALL=C sort | while IFS= read -r f; do
    printf '%s  %s\n' "$(sc_sha256 "$f")" "$f"
  done
) >"${SC_ARCHIVE}/MANIFEST.sha256"
printf 'manifest: %s/MANIFEST.sha256 (%s entries)\n' "$SC_ARCHIVE" "$(grep -c . "${SC_ARCHIVE}/MANIFEST.sha256" || true)"
sc_ok

# ------------------------------------------------------------- 5 secret scan
sc_step 5 secret-scan
# scripts/lib/secret-scan.sh: hit lines and error lines go to stderr with the
# file and line only; the matched text is never printed. A grep error is a
# scan error (exit 7), never "0 hits" (finding T1-m1).
if sc_secret_scan_tree "$SC_ARCHIVE"; then
  printf 'secret-shape pattern scan: 0 hits, 0 errors over %s file(s) (a pattern grep, not a proof)\n' "$SC_SECRET_FILES"
  sc_ok
else
  printf 'secret-shape pattern scan: %s hit(s), %s scan error(s) over %s file(s). Do not share this archive; the human inspects and removes it.\n' \
    "$SC_SECRET_HITS" "$SC_SECRET_ERRORS" "$SC_SECRET_FILES" >"${SC_ARCHIVE}/SECRET-SCAN-FAILED"
  if [ "$SC_SECRET_HITS" -ne 0 ]; then
    sc_fail "secret-shape pattern scan found ${SC_SECRET_HITS} hit(s) and ${SC_SECRET_ERRORS} scan error(s) (listed above by file and line); archive kept at ${SC_ARCHIVE} and marked SECRET-SCAN-FAILED" 6
  fi
  sc_fail "the secret-shape pattern scan could not complete: ${SC_SECRET_ERRORS} scan error(s) (listed above); archive kept at ${SC_ARCHIVE} and marked SECRET-SCAN-FAILED" 7
fi
if [ "$SC_PROBLEMS" -gt 0 ]; then
  SC_STEP_NAME="evidence-problems"
  printf '%s' "$SC_PROBLEM_LINES" >&2
  sc_fail "${SC_PROBLEMS} evidence problem(s) (listed above and in INDEX.txt); archive kept at ${SC_ARCHIVE} and marked EVIDENCE-PROBLEM; it is not clean evidence of ${SC_REVISION}" 8
fi
printf 'SCHOLARCHAIN RESULT %s OK exit=0 archive=%s files=%s records_naming_another_commit=%s\n' "$SC_SCRIPT" "$SC_ARCHIVE" "$SC_COPIED" "$SC_NOT_HEAD"
