#!/usr/bin/env bash
# ScholarChain run-experiment.sh: the manifest-driven experiment command (spec
# Phase 13, script 7). It executes only approved manifests under
# experiments/manifests/ and records commit SHA, resource limits, start and end
# times, Region and metric locations.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY). Manifests are experiment-engineer's
# (experiments/**); this script never edits one.
#
# THIS REVISION NEVER STARTS ANYTHING THAT COSTS MONEY.
#   dry mode (default): validates the manifest and writes the record. No cloud
#     call, no AWS profile, no sbt, no Docker.
#   --execute: checks the cloud gates below and is then REFUSED in every case
#     (exit 2), because no paid execution path exists in this revision. The
#     refusal is recorded. A paid run needs a later revision of this script,
#     registered by a ratified constitutional diff.
#
# Manifest checks (both modes)
#   M1 location: a regular file (not a symbolic link) whose real path is under
#      <repo>/experiments/manifests/ and ends in .yaml or .yml
#   M2 required top-level keys: manifest_version (integer), experiment_id
#      (lowercase letters, digits, dashes, at most 63), hypothesis, metrics,
#      stopping_rule, cost_limit_usd (a non-negative number)
#   M3 inputs (scripts/lib/experiment-manifest.sh; Phase 13 repair round 1,
#      findings T1-m3 and T1-i4): every `path:` key is read, and paired with
#      a `sha256:` key at the same key column in the same mapping, after it
#      (not with a sha256 of a later mapping). Matching outer quotes are
#      removed. A path must be repository-relative, without whitespace or .
#      or .. segments, must not be a symbolic link, and must not match a
#      docs/agents.md section 12 secret pattern (.env files, keys, credential
#      stores, Terraform state and saved plans, secret directories), which is
#      refused before any read. With a sha256: the file must EXIST and match.
#      An absent file is MISSING and FAILS the check (the manifest declares
#      its sha256; changed from Phase 12, where MISSING passed). `path:`
#      without `sha256:` is listed, not checked. Status of scale-v1.yaml
#      (repair round 3, R1-N5; observed in target/phase13-logs/
#      r2-dryrun-scale-v1.log, the round 2 dry run): its cohort paths now name
#      datasets/scale-cohorts/dblp-2026-11-01/dblp-1000, dblp-10000 and
#      dblp-50000.jsonl.gz and each sha256 matches; its dry validation passes
#      M1 to M7 (result DRY_RUN_VALIDATED, exit 0). Gate G3 FAILS for it by
#      design (cost_limit_usd 0 with execution_scope cloud authorizes no cloud
#      spend), as do G1, G2, G4 and G5; the gates matter only for --execute.
#      Inputs that traverse a symbolic-link directory are refused as
#      SYMLINK-REFUSED (repair round 3, R1-N8).
#   M4 git state of the manifest file: tracked-clean, modified or untracked
#      (recorded; required to be tracked-clean only for --execute)
#   M5 human_approval_required: must be true (finding T3-F12)
#   M6 production_commit: the top-level key must exist; its `sha:` value is
#      recorded, not checked (it may be not_recorded before approval)
#   M7 execution_scope: absent, cloud or local_only (see G3)
#   DRY_RUN_VALIDATED means only that M1 to M7 passed. It is not a statement
#   that the manifest is complete, approved or runnable.
#   The YAML reading is a line-based awk reader for two-space-indented block
#   YAML with scalar values and `- ` list items; it is not a general YAML
#   parser (scripts/lib/experiment-manifest.sh lists its limits).
#
# Cloud gates (--execute; every gate is evaluated and printed, then refused)
#   G1 approval: --i-am-the-human-architect-and-approve-experiment <sha256 of
#      the manifest file> (or SC_OPS_APPROVE_EXPERIMENT_SHA256) equals the file
#      (the same pattern as deploy.sh: the token proves the file, not the person)
#   G2 the manifest is tracked and unmodified, and the tree is clean
#   G3 cost bound (human decision D5, finding T3-F7). A manifest declares its
#      scope with the top-level key
#          execution_scope: local_only
#      (exact key and value; any other value than local_only or cloud fails
#      M7; absent means cloud).
#        cloud:      cost_limit_usd must be above 0.
#        local_only: cost_limit_usd must be exactly 0 AND the manifest must not
#                    name run-bounded-pipeline.sh, deploy.sh, rollback.sh,
#                    cleanup.sh, plan.sh or an s3:// URI; then G3 PASSES.
#      A cost-0 manifest without execution_scope: local_only still FAILS G3.
#   G4 the script registry is not EMPTY (docs/agents.md section 8)
#   G5 an execution path exists in this script: NO (always refused)
#
# Record: target/experiment-runs/<experiment_id>-<UTC timestamp>/record.json
# and a copy of the manifest (manifest.yaml). Fields: experimentId, mode,
# status, gitSha, treeState, manifest path, sha256 and git state,
# executionScope, productionCommitSha (as written in the manifest),
# resourceLimits (cost_limit_usd, metrics.runs_per_size, stopping_rule items),
# region (recorded, never contacted), startedUtc, endedUtc, cloudCalls 0,
# metricLocations (the record directory; declared metric names; no metric
# file exists because nothing ran), inputs, cloudGates.
#
# Arguments
#   --manifest <path>   required; a file under experiments/manifests/
#   --execute           evaluate the cloud gates (then refused, see above)
#   --i-am-the-human-architect-and-approve-experiment <manifest sha256>
#
# Configuration (environment variables; names only)
#   SC_OPS_AWS_REGION                  recorded only, default us-east-2
#   SC_OPS_APPROVE_EXPERIMENT_SHA256   same as the approval flag
#   SC_OPS_EXPERIMENT_RUN_DIR          default <repo>/target/experiment-runs;
#                                      must be under <repo>/target/
#
# Usage
#   scripts/run-experiment.sh --manifest experiments/manifests/scale-v1.yaml
#
# Exit codes: 0 dry run: manifest valid, record written; 1 unexpected command
# failure (the command's own code is printed); 2 refused (arguments, manifest
# location, scripts/lib/experiment-manifest.sh missing, and every --execute);
# 5 manifest validation failed (record written with status VALIDATION_FAILED).

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="run-experiment.sh"
readonly SC_TOTAL=5
SC_STEP_NO=0
SC_STEP_NAME="startup"
SC_FAILED=0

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

sc_check_pass() { printf 'CHECK %s PASS %s\n' "$1" "$2"; }
sc_check_fail() {
  printf 'CHECK %s FAIL %s\n' "$1" "$2" >&2
  SC_FAILED=$((SC_FAILED + 1))
}

sc_yaml_top() {
  # $1 top-level key. Prints its scalar value (outer quotes removed), or nothing.
  awk -v k="$1" -v q="'" '
    index($0, k ":") == 1 {
      v = substr($0, length(k) + 2); sub(/^[ \t]+/, "", v); sub(/[ \t]+$/, "", v)
      f = substr(v, 1, 1); l = substr(v, length(v), 1)
      if (length(v) >= 2 && f == l && (f == "\"" || f == q)) v = substr(v, 2, length(v) - 2)
      print v; exit
    }' "$SC_MANIFEST"
}

sc_yaml_nested() {
  # $1 top-level section, $2 key indented by two spaces inside it.
  awk -v s="$1" -v k="$2" '
    /^[^ \t#]/ { insec = (index($0, s ":") == 1); next }
    insec && index($0, "  " k ":") == 1 {
      v = substr($0, length(k) + 4); sub(/^[ \t]+/, "", v); sub(/[ \t]+$/, "", v)
      print v; exit
    }' "$SC_MANIFEST"
}

sc_yaml_list() {
  # $1 top-level section; $2 optional sub-key (two spaces). Prints the `- `
  # items directly under it, one per line.
  awk -v s="$1" -v k="${2:-}" '
    /^[^ \t#]/ { insec = (index($0, s ":") == 1); insub = 0; next }
    !insec { next }
    k == "" && /^  - / { v = $0; sub(/^  - /, "", v); print v; next }
    k != "" && /^  [^ -]/ { insub = (index($0, "  " k ":") == 1); next }
    k != "" && insub && /^    - / { v = $0; sub(/^    - /, "", v); print v }
  ' "$SC_MANIFEST"
}

sc_lines_json() {
  # stdin lines to a JSON array of strings (empty lines dropped).
  jq -R -s 'split("\n") | map(select(length > 0))'
}

# --------------------------------------------------------------- arguments
SC_MANIFEST_ARG=""
SC_EXECUTE="false"
SC_APPROVAL="${SC_OPS_APPROVE_EXPERIMENT_SHA256:-}"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --manifest) [ "$#" -ge 2 ] || sc_fail "--manifest needs a value" 2; SC_MANIFEST_ARG="$2"; shift 2 ;;
    --execute) SC_EXECUTE="true"; shift ;;
    --i-am-the-human-architect-and-approve-experiment)
      [ "$#" -ge 2 ] || sc_fail "the approval flag needs the manifest sha256" 2
      SC_APPROVAL="$2"
      shift 2
      ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
[ -n "$SC_MANIFEST_ARG" ] || sc_fail "--manifest <file under experiments/manifests/> is required" 2

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git jq awk cp; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
command -v shasum >/dev/null 2>&1 || command -v sha256sum >/dev/null 2>&1 || sc_fail "neither shasum nor sha256sum found" 2
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_TOPLEVEL="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
[ -n "$SC_TOPLEVEL" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
SC_REPO_ROOT="$(cd "$SC_TOPLEVEL" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
SC_LIB_MANIFEST="${SC_SCRIPT_ROOT}/scripts/lib/experiment-manifest.sh"
[ -f "$SC_LIB_MANIFEST" ] || sc_fail "scripts/lib/experiment-manifest.sh not found" 2
# shellcheck source=/dev/null
. "$SC_LIB_MANIFEST"
SC_STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
SC_REGION="${SC_OPS_AWS_REGION:-us-east-2}"
case "$SC_REGION" in
  [a-z][a-z]-*-[0-9]) ;;
  *) sc_fail "SC_OPS_AWS_REGION does not look like a Region (example us-east-2)" 2 ;;
esac
SC_RUN_ROOT="${SC_OPS_EXPERIMENT_RUN_DIR:-${SC_REPO_ROOT}/target/experiment-runs}"
case "$SC_RUN_ROOT" in
  /*) ;;
  *) SC_RUN_ROOT="$(pwd -P)/${SC_RUN_ROOT}" ;;
esac
case "/${SC_RUN_ROOT}/" in
  */../* | */./*) sc_fail "SC_OPS_EXPERIMENT_RUN_DIR must not contain . or .. path segments" 2 ;;
esac
case "${SC_RUN_ROOT}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_EXPERIMENT_RUN_DIR must be under ${SC_REPO_ROOT}/target/" 2 ;;
esac
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
if [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain)" ]; then SC_TREE_STATE="dirty"; else SC_TREE_STATE="clean"; fi
if [ "$SC_EXECUTE" = "true" ]; then SC_MODE="execute"; else SC_MODE="dry"; fi
printf 'mode: %s (no cloud call in either mode)\ngit sha: %s (tree %s)\nregion (recorded, not contacted): %s\n' \
  "$SC_MODE" "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_REGION"
sc_ok

# ------------------------------------------------------ 2 manifest location
sc_step 2 manifest-location
case "$SC_MANIFEST_ARG" in
  /*) SC_MANIFEST_ABS="$SC_MANIFEST_ARG" ;;
  *) SC_MANIFEST_ABS="$(pwd -P)/${SC_MANIFEST_ARG}" ;;
esac
[ ! -L "$SC_MANIFEST_ABS" ] || sc_fail "the manifest must not be a symbolic link" 2
[ -f "$SC_MANIFEST_ABS" ] || sc_fail "manifest not found or not a regular file: ${SC_MANIFEST_ARG}" 2
SC_MANIFEST_DIR="$(cd "$(dirname "$SC_MANIFEST_ABS")" && pwd -P)"
[ -d "${SC_REPO_ROOT}/experiments/manifests" ] || sc_fail "experiments/manifests does not exist in this repository" 2
SC_MANIFESTS_ROOT="$(cd "${SC_REPO_ROOT}/experiments/manifests" && pwd -P)"
case "${SC_MANIFEST_DIR}/" in
  "${SC_MANIFESTS_ROOT}/"*) ;;
  *) sc_fail "the manifest must be under experiments/manifests/ of this repository; refused" 2 ;;
esac
SC_MANIFEST="${SC_MANIFEST_DIR}/$(basename "$SC_MANIFEST_ABS")"
case "$SC_MANIFEST" in
  *.yaml | *.yml) ;;
  *) sc_fail "the manifest must end in .yaml or .yml" 2 ;;
esac
SC_MANIFEST_REL="${SC_MANIFEST#"${SC_REPO_ROOT}/"}"
SC_MANIFEST_SHA256="$(sc_sha256 "$SC_MANIFEST")"
if ! git -C "$SC_REPO_ROOT" ls-files --error-unmatch -- "$SC_MANIFEST_REL" >/dev/null 2>&1; then
  SC_MANIFEST_GIT="untracked"
elif [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain -- "$SC_MANIFEST_REL")" ]; then
  SC_MANIFEST_GIT="modified"
else
  SC_MANIFEST_GIT="tracked-clean"
fi
printf 'manifest: %s\nmanifest sha256: %s\nmanifest git state: %s\n' "$SC_MANIFEST_REL" "$SC_MANIFEST_SHA256" "$SC_MANIFEST_GIT"
sc_ok

# ------------------------------------------------------- 3 manifest content
sc_step 3 manifest-content
SC_VERSION="$(sc_yaml_top manifest_version)"
SC_EXPERIMENT_ID="$(sc_yaml_top experiment_id)"
SC_COST_LIMIT="$(sc_yaml_top cost_limit_usd)"
SC_RUNS_PER_SIZE="$(sc_yaml_nested metrics runs_per_size)"
case "$SC_VERSION" in
  '' | *[!0-9]*) sc_check_fail manifest_version "missing or not an integer" ;;
  *) sc_check_pass manifest_version "$SC_VERSION" ;;
esac
if printf '%s' "$SC_EXPERIMENT_ID" | grep -Eq '^[a-z0-9][a-z0-9-]{0,62}$'; then
  sc_check_pass experiment_id "$SC_EXPERIMENT_ID"
else
  sc_check_fail experiment_id "missing or not lowercase letters, digits and dashes (at most 63)"
  SC_EXPERIMENT_ID="invalid-manifest"
fi
if printf '%s' "$SC_COST_LIMIT" | grep -Eq '^[0-9]+([.][0-9]+)?$'; then
  sc_check_pass cost_limit_usd "$SC_COST_LIMIT"
else
  sc_check_fail cost_limit_usd "missing or not a non-negative number"
  SC_COST_LIMIT=""
fi
for key in hypothesis metrics stopping_rule; do
  if grep -E "^${key}:" "$SC_MANIFEST" >/dev/null; then
    sc_check_pass "$key" "present"
  else
    sc_check_fail "$key" "missing top-level key"
  fi
done
# M5, M6, M7 (Phase 13 repair round 1, T3-F12 and T3-F7).
SC_HUMAN_APPROVAL="$(sc_yaml_top human_approval_required)"
if [ "$SC_HUMAN_APPROVAL" = "true" ]; then
  sc_check_pass human_approval_required "true"
else
  sc_check_fail human_approval_required "missing or not true (every experiment needs the human's approval)"
fi
SC_PRODUCTION_SHA=""
if grep -E '^production_commit:' "$SC_MANIFEST" >/dev/null; then
  SC_PRODUCTION_SHA="$(sc_yaml_nested production_commit sha)"
  sc_check_pass production_commit "present (sha: ${SC_PRODUCTION_SHA:-<none>}; recorded, not checked)"
else
  sc_check_fail production_commit "missing top-level key"
fi
SC_SCOPE="$(sc_yaml_top execution_scope)"
case "$SC_SCOPE" in
  '') SC_SCOPE="cloud"; sc_check_pass execution_scope "absent: cloud" ;;
  cloud | local_only) sc_check_pass execution_scope "$SC_SCOPE" ;;
  *) sc_check_fail execution_scope "'${SC_SCOPE}' is not local_only or cloud" ;;
esac
SC_STOPPING_JSON="$(sc_yaml_list stopping_rule | sc_lines_json)"
SC_METRICS_JSON="$( { sc_yaml_list metrics required_counts; sc_yaml_list metrics performance; } | sc_lines_json)"
[ "$(printf '%s' "$SC_STOPPING_JSON" | jq 'length')" -gt 0 ] ||
  sc_check_fail stopping_rule "no list items under stopping_rule"
printf 'stopping rules: %s item(s); declared metrics: %s; runs per size: %s\n' \
  "$(printf '%s' "$SC_STOPPING_JSON" | jq 'length')" "$(printf '%s' "$SC_METRICS_JSON" | jq 'length')" "${SC_RUNS_PER_SIZE:-<none>}"

# Inputs (M3).
SC_INPUTS_JSON="[]"
SC_INPUT_LINES="$(sc_mi_inputs "$SC_MANIFEST")"
while IFS=$'\t' read -r in_path in_sha; do
  [ -n "$in_path" ] || continue
  status="$(sc_mi_status "$SC_REPO_ROOT" "$in_path" "$in_sha")"
  # sc_mi_is_failure is the one rule for pass and fail (tested by
  # scripts/tests/run-script-tests.sh B4).
  if ! sc_mi_is_failure "$status"; then
    case "$status" in
      MATCH) sc_check_pass input "${in_path} sha256 matches" ;;
      *) printf 'CHECK input LISTED %s (no sha256 key)\n' "$in_path" ;;
    esac
  else
    case "$status" in
      MISSING) sc_check_fail input "${in_path}: MISSING (absent here, but the manifest declares its sha256)" ;;
      SECRET-PATH-REFUSED) sc_check_fail input "${in_path}: SECRET-PATH-REFUSED (a docs/agents.md section 12 secret pattern; never read)" ;;
      *) sc_check_fail input "${in_path}: ${status}" ;;
    esac
  fi
  SC_INPUTS_JSON="$(printf '%s' "$SC_INPUTS_JSON" | jq -c --arg p "$in_path" --arg h "$in_sha" --arg s "$status" \
    '. + [{path: $p, sha256Expected: (if $h == "-" then null else $h end), status: $s}]')"
done <<EOF
$SC_INPUT_LINES
EOF
if [ "$SC_FAILED" -eq 0 ]; then
  sc_ok
else
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): %s manifest check(s) failed\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$SC_FAILED" >&2
fi

# ----------------------------------------------------------- 4 cloud gates
sc_step 4 cloud-gates
SC_GATES_JSON="[]"
sc_gate() {
  # $1 id, $2 PASS|FAIL, $3 detail
  printf 'GATE %s %s %s\n' "$1" "$2" "$3"
  SC_GATES_JSON="$(printf '%s' "$SC_GATES_JSON" | jq -c --arg g "$1" --arg s "$2" --arg d "$3" '. + [{gate: $g, status: $s, detail: $d}]')"
}
if [ -n "$SC_APPROVAL" ] && [ "$SC_APPROVAL" = "$SC_MANIFEST_SHA256" ]; then
  sc_gate G1-approval PASS "approval sha256 equals the manifest file"
else
  sc_gate G1-approval FAIL "no approval equal to the manifest sha256 ${SC_MANIFEST_SHA256}"
fi
if [ "$SC_MANIFEST_GIT" = "tracked-clean" ] && [ "$SC_TREE_STATE" = "clean" ]; then
  sc_gate G2-committed PASS "manifest tracked and unmodified, tree clean"
else
  sc_gate G2-committed FAIL "manifest ${SC_MANIFEST_GIT}, tree ${SC_TREE_STATE}"
fi
# G3 (human decision D5): scripts/lib/experiment-manifest.sh sc_mi_g3.
SC_G3="$(sc_mi_g3 "$SC_COST_LIMIT" "$SC_SCOPE" "$SC_MANIFEST")"
sc_gate G3-cost-bound "${SC_G3%% *}" "${SC_G3#* }"
SC_AGENTS_MD="${SC_REPO_ROOT}/docs/agents.md"
if [ -f "$SC_AGENTS_MD" ] && grep -E '^Registry status: EMPTY' "$SC_AGENTS_MD" >/dev/null; then
  sc_gate G4-registry FAIL "docs/agents.md section 8 says the registry is EMPTY"
elif [ -f "$SC_AGENTS_MD" ]; then
  sc_gate G4-registry PASS "docs/agents.md section 8 does not say EMPTY (the registered entries are not parsed here)"
else
  sc_gate G4-registry FAIL "docs/agents.md not found"
fi
sc_gate G5-execution-path FAIL "this revision has no paid execution path; nothing that costs money can start from it"
sc_ok

# ----------------------------------------------------------------- 5 record
sc_step 5 record
# Finding T1-i1: the nearest existing ancestor is resolved and checked before
# mkdir -p, so no directory is created through a symbolic link outside target/.
SC_ANCESTOR="$SC_RUN_ROOT"
while [ ! -d "$SC_ANCESTOR" ]; do SC_ANCESTOR="$(dirname "$SC_ANCESTOR")"; done
SC_ANCESTOR="$(cd "$SC_ANCESTOR" && pwd -P)"
case "${SC_ANCESTOR}/" in
  "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_EXPERIMENT_RUN_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
mkdir -p "$SC_RUN_ROOT"
SC_RUN_ROOT="$(cd "$SC_RUN_ROOT" && pwd -P)"
case "${SC_RUN_ROOT}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_EXPERIMENT_RUN_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_RECORD_DIR="${SC_RUN_ROOT}/${SC_EXPERIMENT_ID}-${SC_STAMP}"
mkdir "$SC_RECORD_DIR"
cp "$SC_MANIFEST" "${SC_RECORD_DIR}/manifest.yaml"
if [ "$SC_EXECUTE" = "true" ]; then
  SC_STATUS="REFUSED"
elif [ "$SC_FAILED" -ne 0 ]; then
  SC_STATUS="VALIDATION_FAILED"
else
  SC_STATUS="DRY_RUN_VALIDATED"
fi
SC_RECORD_REL="${SC_RECORD_DIR#"${SC_REPO_ROOT}/"}"
jq -n \
  --arg experimentId "$SC_EXPERIMENT_ID" --arg mode "$SC_MODE" --arg status "$SC_STATUS" \
  --arg gitSha "$SC_GIT_SHA" --arg treeState "$SC_TREE_STATE" \
  --arg manifestPath "$SC_MANIFEST_REL" --arg manifestSha256 "$SC_MANIFEST_SHA256" \
  --arg manifestGitState "$SC_MANIFEST_GIT" --arg manifestVersion "$SC_VERSION" \
  --arg costLimitUsd "$SC_COST_LIMIT" --arg runsPerSize "$SC_RUNS_PER_SIZE" \
  --argjson stoppingRule "$SC_STOPPING_JSON" --argjson metrics "$SC_METRICS_JSON" \
  --arg region "$SC_REGION" --arg started "$SC_STARTED" --arg ended "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  --arg recordDir "$SC_RECORD_REL" --argjson inputs "$SC_INPUTS_JSON" --argjson gates "$SC_GATES_JSON" \
  --argjson failedChecks "$SC_FAILED" \
  --arg executionScope "$SC_SCOPE" --arg productionCommitSha "$SC_PRODUCTION_SHA" \
  '{recordVersion: 1, experimentId: $experimentId, mode: $mode, status: $status,
    statusMeaning: "DRY_RUN_VALIDATED means only that manifest checks M1 to M7 passed; not that the manifest is complete, approved or runnable",
    gitSha: $gitSha, treeState: $treeState,
    executionScope: $executionScope, productionCommitSha: $productionCommitSha,
    manifest: {path: $manifestPath, sha256: $manifestSha256, gitState: $manifestGitState, manifestVersion: $manifestVersion},
    resourceLimits: {costLimitUsd: $costLimitUsd, runsPerSize: $runsPerSize, stoppingRule: $stoppingRule,
                     executedHere: "nothing (dry mode or refused execute)"},
    region: $region, regionContacted: false, cloudCalls: 0,
    startedUtc: $started, endedUtc: $ended,
    metricLocations: {recordDir: $recordDir, metricFiles: [], declaredMetrics: $metrics,
                      note: "no metric file exists: nothing was executed"},
    inputs: $inputs, cloudGates: $gates, failedManifestChecks: $failedChecks}' >"${SC_RECORD_DIR}/record.json"
printf 'experiment record: %s/record.json\n' "$SC_RECORD_DIR"
sc_ok

if [ "$SC_EXECUTE" = "true" ]; then
  sc_fail "--execute refused: no paid execution path exists in this revision (gate G5), whatever gates G1 to G4 say; the refusal is recorded in ${SC_RECORD_DIR}/record.json" 2
fi
if [ "$SC_FAILED" -ne 0 ]; then
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=5 mode=dry status=VALIDATION_FAILED failed_checks=%s\n' "$SC_SCRIPT" "$SC_FAILED" >&2
  exit 5
fi
printf 'SCHOLARCHAIN RESULT %s OK exit=0 mode=dry status=DRY_RUN_VALIDATED experiment=%s (manifest checks M1 to M7 only; not approval or completeness)\n' "$SC_SCRIPT" "$SC_EXPERIMENT_ID"
