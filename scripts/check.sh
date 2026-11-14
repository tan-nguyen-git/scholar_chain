#!/usr/bin/env bash
# ScholarChain check.sh: every non-cloud validation gate of the repository in
# one documented command (spec Phase 13, script 1). No AWS contact.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY). Run by test-engineer as the one
# full check of a phase (docs/agents.md section 16 rule 1; Phase 13 human
# decision 7), from a clean clone.
#
# Gates (each is one step; EVERY gate runs, and the script exits 5 if any
# BLOCKING gate failed):
#   1 preflight              tools, repository, log directory, no other sbt JVM
#   2 constitution-json      .claude/hooks/validate-agent-files.sh --all (read-only:
#                            agent frontmatter, hooks executable and bash -n clean,
#                            commands, settings.json and .mcp.json parse), plus
#                            `jq empty` on .claude/settings.json, .mcp.json and every
#                            tracked JSON file under prompts/                   BLOCKING
#   3 shell-syntax           bash -n on .claude/hooks/*.sh, scripts/*.sh,
#                            scripts/lib/*.sh and scripts/tests/*.sh, and a
#                            jq compile of scripts/lib/plan-classify.jq         BLOCKING
#   4 shellcheck             lint of scripts/*.sh, scripts/lib/*.sh and
#                            scripts/tests/*.sh                                 BLOCKING
#                            the same lint of .claude/hooks/*.sh: ADVISORY (counts
#                            only; the hooks are factory-engineer's, and on
#                            2026-11-13 version 0.11.0 reported 13 findings in
#                            them, 2 of them warnings)
#   5 terraform-fmt          terraform fmt -check -recursive infra/terraform   BLOCKING
#   6 terraform-validate     terraform init -backend=false -lockfile=readonly,
#                            then validate, in
#                            infra/terraform/environments/course               BLOCKING
#                            (init downloads the providers named in the
#                            committed lock file from the Terraform registry on a
#                            clean clone; no backend, no state, no AWS call).
#                            -lockfile=readonly (Phase 13 repair round 1,
#                            T1-m5): init never rewrites the tracked
#                            .terraform.lock.hcl, so a clean clone stays clean;
#                            on a platform whose package matches none of the
#                            recorded hashes init FAILS instead (the lock has
#                            one h1: and 16 zh: hashes; that zh: hashes cover
#                            other platforms is UNVERIFIED). The tree state is
#                            also printed after this gate.
#   7 tfsec                  tfsec per module under infra/terraform/modules:
#                            ADVISORY. It reports counts per module and never
#                            fails this script; it makes no triage claim. A
#                            missing tfsec is reported as SKIP.
#   8 sbt-check              ONE `sbt --batch check` (build.sbt alias: scalafmt
#                            check of sources and build files, verifyLedger,
#                            compile, Test/compile, then markTestRun, which runs
#                            every project's tests, including the module contract
#                            tests and the cross-module contract tests, and only
#                            then writes the test marker). This script does not
#                            repeat those gates and never writes the marker.  BLOCKING
#   9 script-tests           bash scripts/tests/run-script-tests.sh: offline
#                            tests of the secret scan, the experiment-manifest
#                            reader, gate G3 and the aws() bounds wrapper
#                            (against a fake aws; no cloud, no sbt, no
#                            Docker; it writes only under target/script-tests/) BLOCKING
#
# Each gate writes its full output to <log dir>/<n>-<gate>.log; the summary
# is <log dir>/check-summary.txt. On a failure the last 40 lines of that
# gate's log are printed.
#
# Prerequisites (documented; a clean clone needs only these): git, bash, jq,
# the ShellCheck linter, Terraform 1.17.x (lock file, versions.tf), sbt with a
# JDK 17, network access to the sbt dependency repositories and the Terraform
# registry. Optional: tfsec. Nothing in target/ needs to exist beforehand.
#
# Arguments
#   --log-dir <dir>   default <repo>/target/check-logs/<UTC timestamp>; must be
#                     under <repo>/target/ (ignored by .gitignore) and must not
#                     exist yet, so a log is never overwritten
#
# Configuration: none. No SC_OPS_* variable is read, no secret is read, and no
# cloud credential or profile is used.
#
# Usage
#   scripts/check.sh
#   scripts/check.sh --log-dir target/phase13-logs/check
#
# Exit codes: 0 every blocking gate passed; 1 unexpected command failure in
# the script itself (the command's own code is printed); 2 refused (missing
# tool, another sbt JVM running, bad log directory, not this repository);
# 5 one or more blocking gates failed (each printed as GATE ... FAIL).

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="check.sh"
readonly SC_TOTAL=9
readonly SC_TAIL_LINES=40
SC_STEP_NO=0
SC_STEP_NAME="startup"
SC_FAILED_GATES=0
SC_SUMMARY=""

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
  # Exit code 1 always; the command's own code is printed. An exit 5 therefore
  # always means "a gate failed".
  local rc="$1" line="$2" cmd="$3"
  trap - ERR
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): command at line %s exited %s: %s\n' \
    "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=1 (command exit %s)\n' "$SC_SCRIPT" "$rc" >&2
  exit 1
}
trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

sc_record() {
  # $1 gate, $2 PASS|FAIL|ADVISORY|SKIP, $3 detail
  SC_SUMMARY="${SC_SUMMARY}$1 $2 $3"$'\n'
}

sc_gate_result() {
  # $1 gate name, $2 exit code of the gate, $3 log file, $4 BLOCKING|ADVISORY
  if [ "$2" -eq 0 ]; then
    printf 'GATE %s PASS (log %s)\n' "$1" "$3"
    sc_record "$1" PASS "log=$(basename "$3")"
    sc_ok
  elif [ "$4" = "ADVISORY" ]; then
    printf 'GATE %s ADVISORY exit=%s (not blocking; log %s)\n' "$1" "$2" "$3"
    sc_record "$1" ADVISORY "exit=$2 log=$(basename "$3")"
    sc_ok
  else
    printf 'GATE %s FAIL exit=%s (log %s); last %s lines:\n' "$1" "$2" "$3" "$SC_TAIL_LINES" >&2
    tail -n "$SC_TAIL_LINES" "$3" | sed 's/^/  | /' >&2 || true
    SC_FAILED_GATES=$((SC_FAILED_GATES + 1))
    sc_record "$1" FAIL "exit=$2 log=$(basename "$3")"
    printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): gate failed, continuing with the next gate\n' \
      "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" >&2
  fi
}

sc_sbt_running() {
  # docs/agents.md section 16 rule 2 prescribes this ps|grep check, not pgrep -f.
  # No grep -q (repair 2, N-C2): under pipefail an early grep exit can SIGPIPE ps.
  # shellcheck disable=SC2009
  ps -axo pid,command | grep '[j]ava.*sbt' >/dev/null
}

# --------------------------------------------------------------- arguments
SC_LOG_DIR=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --log-dir) [ "$#" -ge 2 ] || sc_fail "--log-dir needs a value" 2; SC_LOG_DIR="$2"; shift 2 ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git bash jq shellcheck terraform sbt; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool (see the prerequisites in this header)" 2
done
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_TOPLEVEL="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
[ -n "$SC_TOPLEVEL" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
SC_REPO_ROOT="$(cd "$SC_TOPLEVEL" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
if sc_sbt_running; then
  sc_fail "another sbt JVM is running; one sbt at a time (docs/agents.md section 16 rule 2); wait for it to finish" 2
fi
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
[ -n "$SC_LOG_DIR" ] || SC_LOG_DIR="${SC_REPO_ROOT}/target/check-logs/${SC_STAMP}"
case "$SC_LOG_DIR" in
  /*) ;;
  *) SC_LOG_DIR="$(pwd -P)/${SC_LOG_DIR}" ;;
esac
case "/${SC_LOG_DIR}/" in
  */../* | */./*) sc_fail "--log-dir must not contain . or .. path segments" 2 ;;
esac
SC_LOG_DIR="${SC_LOG_DIR%/}"
case "${SC_LOG_DIR}/" in
  "${SC_REPO_ROOT}/target/"?*) ;;
  *) sc_fail "--log-dir must be a directory under ${SC_REPO_ROOT}/target/" 2 ;;
esac
[ ! -e "$SC_LOG_DIR" ] || sc_fail "--log-dir ${SC_LOG_DIR} already exists; logs are never overwritten, choose a new directory" 2
# Finding T1-i1: the nearest existing ancestor is resolved and checked before
# mkdir -p, so no directory is created through a symbolic link outside target/.
SC_ANCESTOR="$(dirname "$SC_LOG_DIR")"
while [ ! -d "$SC_ANCESTOR" ]; do SC_ANCESTOR="$(dirname "$SC_ANCESTOR")"; done
SC_ANCESTOR="$(cd "$SC_ANCESTOR" && pwd -P)"
case "${SC_ANCESTOR}/" in
  "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "--log-dir resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
mkdir -p "$(dirname "$SC_LOG_DIR")"
mkdir "$SC_LOG_DIR"
SC_LOG_PARENT="$(cd "$(dirname "$SC_LOG_DIR")" && pwd -P)"
case "${SC_LOG_PARENT}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "--log-dir resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
if [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain)" ]; then SC_TREE_STATE="dirty"; else SC_TREE_STATE="clean"; fi
printf 'repository: %s\ngit sha: %s (tree %s)\nlog directory: %s\n' "$SC_REPO_ROOT" "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_LOG_DIR"
{
  printf 'git version: %s\n' "$(git --version)"
  printf 'bash: %s\n' "$BASH_VERSION"
  printf 'jq: %s\n' "$(jq --version)"
  printf 'shellcheck: %s\n' "$(shellcheck --version | sed -n 's/^version: //p')"
  printf 'terraform: %s\n' "$(terraform version | head -n 1)"
  if command -v tfsec >/dev/null 2>&1; then printf 'tfsec: %s\n' "$(tfsec --version 2>&1 | head -n 1)"; else printf 'tfsec: not installed\n'; fi
} >"${SC_LOG_DIR}/1-tool-versions.log" 2>&1 || printf 'NOTE: a tool version could not be read (see 1-tool-versions.log)\n'
sc_record preflight PASS "git_sha=${SC_GIT_SHA} tree=${SC_TREE_STATE}"
sc_ok

# ------------------------------------------------------- 2 constitution, JSON
sc_step 2 constitution-json
SC_LOG="${SC_LOG_DIR}/2-constitution-json.log"
SC_RC=0
(
  trap - ERR
  set +e
  cd "$SC_REPO_ROOT" || exit 1
  rc=0
  CLAUDE_PROJECT_DIR="$SC_REPO_ROOT" bash .claude/hooks/validate-agent-files.sh --all || rc=1
  for f in CLAUDE.md docs/agents.md; do
    if [ -f "$f" ]; then printf 'present: %s\n' "$f"; else printf 'MISSING: %s\n' "$f"; rc=1; fi
  done
  # A git pathspec `*` also matches across `/`, so this lists nested files too.
  json_files="$(printf '%s\n' .claude/settings.json .mcp.json; git ls-files -- 'prompts/*.json')"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    if jq empty "$f" >/dev/null 2>&1; then printf 'json ok: %s\n' "$f"; else printf 'JSON INVALID: %s\n' "$f"; rc=1; fi
  done <<EOF
$json_files
EOF
  exit "$rc"
) >"$SC_LOG" 2>&1 || SC_RC=$?
sc_gate_result constitution-json "$SC_RC" "$SC_LOG" BLOCKING

# -------------------------------------------------------------- 3 shell syntax
sc_step 3 shell-syntax
SC_LOG="${SC_LOG_DIR}/3-shell-syntax.log"
SC_RC=0
(
  trap - ERR
  set +e
  cd "$SC_REPO_ROOT" || exit 1
  rc=0
  for f in .claude/hooks/*.sh scripts/*.sh scripts/lib/*.sh scripts/tests/*.sh; do
    [ -f "$f" ] || continue
    if bash -n "$f"; then printf 'bash -n ok: %s\n' "$f"; else printf 'BASH -N FAILED: %s\n' "$f"; rc=1; fi
  done
  if jq -n -r -f scripts/lib/plan-classify.jq --arg mode regex --arg neptune_token "" --arg vector_token "" >/dev/null; then
    printf 'jq compile ok: scripts/lib/plan-classify.jq\n'
  else
    printf 'JQ COMPILE FAILED: scripts/lib/plan-classify.jq\n'
    rc=1
  fi
  exit "$rc"
) >"$SC_LOG" 2>&1 || SC_RC=$?
sc_gate_result shell-syntax "$SC_RC" "$SC_LOG" BLOCKING

# ---------------------------------------------------------------- 4 shellcheck
sc_step 4 shellcheck
SC_LOG="${SC_LOG_DIR}/4-shellcheck.log"
SC_HOOK_LOG="${SC_LOG_DIR}/4-shellcheck-hooks-advisory.log"
SC_RC=0
(
  trap - ERR
  set +e
  cd "$SC_REPO_ROOT" || exit 1
  shellcheck scripts/*.sh scripts/lib/*.sh scripts/tests/*.sh
) >"$SC_LOG" 2>&1 || SC_RC=$?
SC_HOOK_RC=0
(
  trap - ERR
  set +e
  cd "$SC_REPO_ROOT" || exit 1
  shellcheck -f gcc .claude/hooks/*.sh
) >"$SC_HOOK_LOG" 2>&1 || SC_HOOK_RC=$?
SC_HOOK_FINDINGS="$(grep -cE ': (error|warning|note|info|style):' "$SC_HOOK_LOG" || true)"
SC_HOOK_WARN="$(grep -cE ': (error|warning):' "$SC_HOOK_LOG" || true)"
printf 'ADVISORY shellcheck of .claude/hooks/*.sh: exit %s, %s finding(s), %s of them error or warning (owner factory-engineer; log %s)\n' \
  "$SC_HOOK_RC" "$SC_HOOK_FINDINGS" "$SC_HOOK_WARN" "$SC_HOOK_LOG"
sc_record shellcheck-hooks ADVISORY "exit=${SC_HOOK_RC} findings=${SC_HOOK_FINDINGS} error_or_warning=${SC_HOOK_WARN}"
sc_gate_result shellcheck-scripts "$SC_RC" "$SC_LOG" BLOCKING

# ------------------------------------------------------------- 5 terraform fmt
sc_step 5 terraform-fmt
SC_LOG="${SC_LOG_DIR}/5-terraform-fmt.log"
SC_RC=0
(
  trap - ERR
  set +e
  terraform -chdir="${SC_REPO_ROOT}/infra/terraform" fmt -check -recursive -diff -no-color
) >"$SC_LOG" 2>&1 || SC_RC=$?
sc_gate_result terraform-fmt "$SC_RC" "$SC_LOG" BLOCKING

# -------------------------------------------------------- 6 terraform validate
sc_step 6 terraform-validate
SC_LOG="${SC_LOG_DIR}/6-terraform-validate.log"
SC_RC=0
(
  trap - ERR
  set +e
  # A named workspace or extra CLI arguments from the caller's environment
  # must not change what is validated.
  unset TF_WORKSPACE TF_CLI_ARGS TF_CLI_ARGS_init TF_CLI_ARGS_validate
  export TF_IN_AUTOMATION=1 TF_INPUT=0
  tf_dir="${SC_REPO_ROOT}/infra/terraform/environments/course"
  # -lockfile=readonly (T1-m5): init must not rewrite the tracked lock file.
  terraform -chdir="$tf_dir" init -backend=false -input=false -no-color -lockfile=readonly || exit $?
  terraform -chdir="$tf_dir" validate -no-color
) >"$SC_LOG" 2>&1 || SC_RC=$?
sc_gate_result terraform-validate "$SC_RC" "$SC_LOG" BLOCKING
if [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain)" ]; then SC_TREE_AFTER_TF="dirty"; else SC_TREE_AFTER_TF="clean"; fi
printf 'tree after terraform-validate: %s (before the gates: %s)\n' "$SC_TREE_AFTER_TF" "$SC_TREE_STATE"
sc_record tree-after-terraform-validate INFO "${SC_TREE_AFTER_TF} (before: ${SC_TREE_STATE})"

# -------------------------------------------------------------------- 7 tfsec
sc_step 7 tfsec
if command -v tfsec >/dev/null 2>&1; then
  SC_TFSEC_TOTAL=0
  SC_TFSEC_ERRORS=0
  for mod in "${SC_REPO_ROOT}"/infra/terraform/modules/*/; do
    [ -d "$mod" ] || continue
    name="$(basename "$mod")"
    SC_LOG="${SC_LOG_DIR}/7-tfsec-${name}.json"
    SC_RC=0
    (
      trap - ERR
      set +e
      # UNVERIFIED offline: the flags below are from tfsec 1.28 usage text as
      # remembered; a flag error only makes this advisory gate report "error".
      tfsec "$mod" --no-colour --no-module-downloads --format json --soft-fail
    ) >"$SC_LOG" 2>"${SC_LOG_DIR}/7-tfsec-${name}.stderr.log" || SC_RC=$?
    if [ "$SC_RC" -eq 0 ] && SC_COUNTS="$(trap - ERR; jq -r '(.results // []) as $r
        | "results=\($r | length) critical=\([$r[] | select(.severity == "CRITICAL")] | length) high=\([$r[] | select(.severity == "HIGH")] | length) medium=\([$r[] | select(.severity == "MEDIUM")] | length) low=\([$r[] | select(.severity == "LOW")] | length)"' "$SC_LOG" 2>/dev/null)"; then
      printf 'ADVISORY tfsec %s: %s\n' "$name" "$SC_COUNTS"
      sc_record "tfsec-${name}" ADVISORY "$SC_COUNTS"
      SC_TFSEC_TOTAL=$((SC_TFSEC_TOTAL + $(printf '%s' "$SC_COUNTS" | sed -n 's/^results=\([0-9]*\).*/\1/p')))
    else
      printf 'ADVISORY tfsec %s: tfsec or its JSON output failed (exit %s); see %s and its .stderr.log\n' "$name" "$SC_RC" "$SC_LOG"
      sc_record "tfsec-${name}" ADVISORY "error exit=${SC_RC}"
      SC_TFSEC_ERRORS=$((SC_TFSEC_ERRORS + 1))
    fi
  done
  printf 'ADVISORY tfsec total: %s result(s) over the modules, %s module run(s) with an error. Not triaged here; never blocking.\n' \
    "$SC_TFSEC_TOTAL" "$SC_TFSEC_ERRORS"
else
  printf 'ADVISORY tfsec SKIP: tfsec is not installed (optional)\n'
  sc_record tfsec SKIP "not installed"
fi
sc_ok

# ---------------------------------------------------------------- 8 sbt check
sc_step 8 sbt-check
SC_LOG="${SC_LOG_DIR}/8-sbt-check.log"
SC_RC=0
if sc_sbt_running; then
  printf 'another sbt JVM started while the other gates ran; sbt check is NOT run (one sbt at a time)\n' >"$SC_LOG"
  SC_RC=2
else
  printf 'running: sbt --batch check (full output in %s)\n' "$SC_LOG"
  (
    trap - ERR
    set +e
    cd "$SC_REPO_ROOT" || exit 1
    sbt --batch check
  ) >"$SC_LOG" 2>&1 </dev/null || SC_RC=$?
fi
grep -E '^\[info\] (Passed: Total|Tests: succeeded)|^\[error\] (Failed: Total|Error: Total)' "$SC_LOG" | sed 's/^/  /' || true
sc_gate_result sbt-check "$SC_RC" "$SC_LOG" BLOCKING

# -------------------------------------------------------------- 9 script tests
sc_step 9 script-tests
SC_LOG="${SC_LOG_DIR}/9-script-tests.log"
SC_RC=0
(
  trap - ERR
  set +e
  cd "$SC_REPO_ROOT" || exit 1
  bash scripts/tests/run-script-tests.sh
) >"$SC_LOG" 2>&1 </dev/null || SC_RC=$?
grep -E '^SCRIPT-TESTS RESULT|^TEST [^ ]+ FAIL' "$SC_LOG" | sed 's/^/  /' || true
sc_gate_result script-tests "$SC_RC" "$SC_LOG" BLOCKING

# -------------------------------------------------------------------- summary
{
  printf 'check.sh summary\n'
  printf 'utc=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  printf 'git_sha=%s\ntree=%s\n' "$SC_GIT_SHA" "$SC_TREE_STATE"
  printf 'failed_blocking_gates=%s\n' "$SC_FAILED_GATES"
  printf '%s' "$SC_SUMMARY"
} >"${SC_LOG_DIR}/check-summary.txt"
printf 'summary: %s/check-summary.txt\n' "$SC_LOG_DIR"
if [ "$SC_FAILED_GATES" -ne 0 ]; then
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=5 failed_gates=%s sha=%s tree=%s\n' "$SC_SCRIPT" "$SC_FAILED_GATES" "$SC_GIT_SHA" "$SC_TREE_STATE" >&2
  exit 5
fi
printf 'SCHOLARCHAIN RESULT %s OK exit=0 sha=%s tree=%s\n' "$SC_SCRIPT" "$SC_GIT_SHA" "$SC_TREE_STATE"
