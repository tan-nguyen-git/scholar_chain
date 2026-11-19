#!/usr/bin/env bash
# ScholarChain run-bounded-pipeline.sh: start ONE bounded execution of the
# Step Functions pipeline on an already-enabled EMR cluster, wait for it with
# a timeout, and write a provenance record.
#
# Owner: infra-engineer (stage S14, reproduction script, docs/agents.md
# section 4 carve-out 4). Executed by deploy-engineer (stage S15) only after
# registration (section 8: registry EMPTY, so AUTHORED, NOT APPROVED).
#
# Bounds (this script never scales anything)
#   - It does not create, resize or terminate a cluster. EMR clusters exist
#     only when the human set TF_VAR_enable_emr_mapreduce / TF_VAR_enable_emr_spark
#     to true and applied; this script refuses if the cluster for the phase is
#     not enabled and prints that reminder.
#   - It refuses a cluster above the approved baseline: CORE instance count
#     above SC_OPS_EMR_CORE_BASELINE (default 2, hard ceiling 4), any TASK
#     instance group, or a PRIMARY or CORE instance type that differs from the
#     Terraform emr.capacity output (repair 1, S6-09).
#   - --sample-size is required and must be 1..100000. It is DECLARED by the
#     caller and recorded; this script cannot count records before the run and
#     does NOT pass it to the execution, so it is NOT an enforced bound
#     (sampleSizeVerified: false in the record; S6-14).
#   - At most 12 Hadoop stages (the state machine's own bound).
#   - Every URI of any scheme (matched case-insensitively) in the stage
#     arguments must be s3:// or s3a:// inside this environment's four buckets
#     (repair 1, S6-09); s3n://, hdfs://, file:// and others are refused.
#   - --timeout-seconds defaults to 14400 and cannot exceed it (the state
#     machine execution timeout). On timeout the script exits non-zero and
#     does NOT stop the execution (a mutation left to the human); the state
#     machine's own timeout ends it (whether that cancels the running EMR
#     step is UNVERIFIED).
#   - --i-acknowledge-the-usd-25-budget is required: the run spends from the
#     USD 25 project ceiling (EMR about USD 0.75 per cluster-hour, UNVERIFIED).
#
# Cost reminder (repair 1, C5-1): on every exit after the cluster is found
# enabled (success, failure, timeout, script error; not on a signal) the script prints that the EMR enable
# variable must be set back to false and applied: the cluster idles out by
# itself, but the EMR interface endpoint keeps billing until then.
#
# Job jar provenance (repair 1, S6-02, F5): the jar for this commit lives at
# s3://<curated>/artifacts/<HEAD sha>/<jar> with object metadata gitsha and
# sha256. If it is absent, this script BUILDS it here (sbt --batch
# packageJobs on the clean tree, one sbt at a time, docs/agents.md section 16
# rule 2), takes the jar from target/modules/<sbt project id>/ (hadoop or
# sparkAnalytics, build.sbt target setting), and uploads it with that
# metadata. If it is present, its gitsha metadata must equal HEAD. The jar
# sha256 is written to the provenance record. Only a 404 / NotFound answer
# counts as absent; any other head-object error refuses, and an existing key
# is never overwritten (re-checked right before the upload; repair 2, N-C3).
# An existing jar is trusted by its user metadata, not by its content (round 4,
# A3-1): S3 ChecksumSHA256 is not used because a multipart upload (a large jar)
# reports a composite checksum, and CLI behaviour is UNVERIFIED offline. The
# control is the explicit Deny of the EMR instance role on artifacts/*
# (modules/identity/roles_emr.tf), so only the human's role writes that prefix.
# The jar built here must be the only match under target/modules/<id> (B-07).
#
# Pipeline spec file (--pipeline-spec, JSON, written by the human or the
# stage owners; placeholders are substituted by this script):
#   phase hadoop: {"hadoopStages":[{"name":"dblp-extract","args":["job=dblp-extract","in=s3://@RAW@/...","root=s3://@CURATED@/runs","dataset=dblp","version=2026-11-01"]}, ...]}
#   phase spark:  {"spark":{"args":["spark-submit","--deploy-mode","cluster","--class","scholarchain.spark.AnalyticsMain","@SPARK_JAR@", "checkpoint=s3://@CURATED@/scratch/spark-checkpoint/run=@RUN_ID@", "..."]}}
#   Spark checkpoints: pass checkpoint= under s3://@CURATED@/scratch/ (expires
#   after 3 days), or use the output root s3://@CURATED@/runs, whose
#   runs/analytics/v1/_state/ prefix also expires (repair 1, C5-7).
#   Placeholders: @RUN_ID@ @RAW@ @CURATED@ @GRAPH@ @RAG@ @SPARK_JAR@ @HADOOP_JAR@
#   For Hadoop stages, run=<runId> is appended to each stage that has none;
#   a stage with a different run= is refused.
#   NOTE: the real stage arguments belong to the stage owners; the hadoop
#   main class (JobMain) is a local-runner CLI as built (open for
#   hadoop-engineer).
#
# Provenance record (target/pipeline-runs/<runId>-<phase>.json): run id,
# dataset id and version, declared sample size, git SHA, phase, stage names,
# jar key and sha256, cluster ID, execution name, start and end time, final
# status. A first record (status STARTED) is written right after the
# execution starts, and a record is written if the script fails afterwards
# (repair 1, S6-08). No ARN, account ID or secret.
#
# Arguments
#   --phase hadoop|spark                  required
#   --pipeline-spec <file>                required
#   --dataset-id <id>                     required (for example dblp)
#   --dataset-version <version>           required (for example 2026-11-01)
#   --sample-size <n>                     required, 1..100000 (declared only)
#   --run-id <run-uuid4>                  optional; default a new run-<uuid4>.
#                                         Reuse the hadoop run id for the spark phase.
#   --timeout-seconds <n>                 optional, default and maximum 14400
#   --i-acknowledge-the-usd-25-budget     required
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   SC_OPS_AWS_REGION        default us-east-2
#   SC_OPS_AWS_PROFILE_VAR   NAME of the variable holding the AWS profile
#                            (default AWS_PROFILE); the value is never printed
#   SC_OPS_TF_DIR            default <repo>/infra/terraform/environments/course
#   SC_OPS_EMR_CORE_BASELINE approved core node count, default 2, at most 4
#   SC_OPS_POLL_SECONDS      poll interval, default 30, minimum 10
#   SC_OPS_RUN_DIR           default <repo>/target/pipeline-runs
#   TF_VAR_allowed_account_ids     REQUIRED: the caller account must be in it
#
# Exit codes: 0 execution SUCCEEDED; 1 unexpected command failure (the
# command's own code is printed); 2 refused; 6 execution ended in another
# status; 7 wait timed out (execution still running).

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="run-bounded-pipeline.sh"
readonly SC_TOTAL=10
readonly SC_MAX_SAMPLE=100000
readonly SC_MAX_TIMEOUT=14400
readonly SC_MAX_STAGES=12
readonly SC_HARD_MAX_CORE=4
SC_STEP_NO=0
SC_STEP_NAME="startup"
SC_REMIND_DISABLE="false"
SC_EXEC_ARN=""
SC_RECORD=""

sc_step() {
  SC_STEP_NO="$1"
  SC_STEP_NAME="$2"
  printf 'SCHOLARCHAIN STEP %s/%s %s START (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_ok() {
  printf 'SCHOLARCHAIN STEP %s/%s %s OK (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_remind_disable() {
  # Repair 1 (C5-1): printed on every exit once a cluster was found enabled.
  if [ "$SC_REMIND_DISABLE" = "true" ]; then
    printf 'REMINDER (cost): when this phase is done, the HUMAN sets TF_VAR_enable_emr_%s=false, plans and applies.\n' "${SC_CLUSTER_KEY:-<runtime>}" >&2
    printf '  The cluster terminates itself after its idle timeout, but the EMR interface endpoint keeps billing\n' >&2
    printf '  (about USD 0.02 per hour, UNVERIFIED) until both EMR enable variables are false and applied.\n' >&2
  fi
}

sc_fail() {
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): %s\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$1" >&2
  sc_remind_disable
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=%s\n' "$SC_SCRIPT" "$2" >&2
  exit "$2"
}

sc_on_err() {
  # Exit code 1 always (header contract, P8-08); the command's own code is printed.
  local rc="$1" line="$2" cmd="$3"
  trap - ERR
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): command at line %s exited %s: %s\n' \
    "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  if [ -n "$SC_EXEC_ARN" ]; then
    # Repair 1 (S6-08): the execution may still be running and spending.
    sc_write_record "UNKNOWN-SCRIPT-ERROR" || printf 'could not write the provenance record\n' >&2
    printf 'The execution %s was started and may still be running; check it before re-running.\n' "${SC_EXEC_NAME:-?}" >&2
  fi
  sc_remind_disable
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=1 (command exit %s)\n' "$SC_SCRIPT" "$rc" >&2
  exit 1
}
trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

# Phase 13 repair round 1 (T1-M3, human decision D1): the shared AWS CLI and
# Terraform bounds (connect 10 s, read 30 s per attempt; reads such as
# describe-execution, describe-cluster, list-instances and head-object
# at most 3 attempts; s3 cp and stepfunctions start-execution 1 attempt; AWS
# behaviour UNVERIFIED offline). Every `aws` call below goes through its
# aws() function. The wait for the execution stays bounded by
# --timeout-seconds (exit 7); the total transfer time of s3 cp is NOT bounded.
SC_LIB_BOUNDS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/aws-bounds.sh"
[ -f "$SC_LIB_BOUNDS" ] || sc_fail "scripts/lib/aws-bounds.sh not found" 2
# shellcheck source=/dev/null
. "$SC_LIB_BOUNDS"

# Phase 13 (B-13): sed block-buffers into a pipe. `-u` (unbuffered) is
# accepted by the macOS sed (observed 2026-11-13,
# target/phase13-logs/r1-infra/probes.log) and by GNU sed (documented); it is
# used only when this probe shows the local sed accepts it.
SC_SED_OPTS=(-E)
if printf 'x\n' | sed -u -E -e 's/x/y/' >/dev/null 2>&1; then
  SC_SED_OPTS=(-u -E)
fi

sc_mask_account() {
  # Account-ID contexts only (repair 1, S6-04): ARNs, ECR registry hosts, the
  # word account followed by the number, account_id / owner_id / registry_id
  # attributes (any case), and quoted standalone 12-digit values (repair 2,
  # N-C1). Each rule needs a non-alphanumeric character or a quote right after
  # the 12 digits, so hex SHAs, sha256 values and run IDs are never touched.
  sed "${SC_SED_OPTS[@]}" \
    -e 's/(arn:aws[a-z-]*:[a-z0-9-]*:[a-z0-9-]*:)[0-9]{12}/\1<account>/g' \
    -e 's/(amazonaws\.com\/)[0-9]{12}(\/)/\1<account>\2/g' \
    -e 's/(^|[^0-9A-Za-z])[0-9]{12}(\.dkr\.ecr\.)/\1<account>\2/g' \
    -e 's/([Aa]ccount[^0-9A-Za-z]{1,12})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\2/g' \
    -e 's/(([Aa]ccount|[Oo]wner|[Rr]egistry)_?[Ii][Dd][^0-9A-Za-z]{1,6})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\3/g' \
    -e "s/([\"'])[0-9]{12}([\"'])/\1<account>\2/g"
}
exec > >(sc_mask_account) 2> >(sc_mask_account >&2)

sc_sha256() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | cut -d ' ' -f 1
  else
    sha256sum "$1" | cut -d ' ' -f 1
  fi
}

sc_resolve_profile() {
  local var_name="${SC_OPS_AWS_PROFILE_VAR:-AWS_PROFILE}"
  case "$var_name" in
    '' | [0-9]* | *[!A-Za-z0-9_]*) sc_fail "SC_OPS_AWS_PROFILE_VAR must be a variable name" 2 ;;
  esac
  local value="${!var_name:-}"
  if [ -z "$value" ]; then
    sc_fail "the variable ${var_name} (named by SC_OPS_AWS_PROFILE_VAR) is empty; set it to the AWS profile to use" 2
  fi
  export AWS_PROFILE="$value"
  printf 'profile: taken from %s (value not printed)\n' "$var_name"
}

sc_check_account() {
  # Mandatory for this mutating script (repair 1, S6-05).
  [ -n "${TF_VAR_allowed_account_ids:-}" ] || sc_fail "TF_VAR_allowed_account_ids is not set; it is required, so the caller account can be checked" 2
  local caller
  caller="$(aws sts get-caller-identity --query Account --output text)"
  if printf '%s' "$TF_VAR_allowed_account_ids" | jq -e --arg a "$caller" 'index($a) != null' >/dev/null; then
    printf 'account check: caller account is in TF_VAR_allowed_account_ids (value not printed)\n'
  else
    sc_fail "the caller account is not in TF_VAR_allowed_account_ids" 2
  fi
}

sc_is_uint() {
  case "$1" in
    '' | *[!0-9]* | 0[0-9]*) return 1 ;; # round 4 (B-09): no leading zero (octal in $(( )), UNVERIFIED jq reading)
  esac
  return 0
}

sc_has_newline() {
  # Round 3 (R2-6): grep matches line by line, so a value with a newline
  # could pass on its first line; such values are refused before any grep.
  case "$1" in
    *$'\n'*) return 0 ;;
  esac
  return 1
}

sc_is_run_id() {
  ! sc_has_newline "$1" || return 1
  printf '%s' "$1" | grep -Eq '^run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
}

sc_write_record() {
  # $1 status. Writes (or overwrites) the provenance record of this execution.
  local status="$1"
  [ -n "${SC_RUN_DIR:-}" ] && [ -n "${SC_EXEC_NAME:-}" ] || return 1
  mkdir -p "$SC_RUN_DIR"
  SC_RECORD="${SC_RUN_DIR}/${SC_EXEC_NAME}.json"
  jq -n \
    --arg runId "$SC_RUN_ID" --arg phase "$SC_PHASE" --arg datasetId "$SC_DATASET_ID" \
    --arg datasetVersion "$SC_DATASET_VERSION" --argjson sampleSizeDeclared "$SC_SAMPLE" \
    --arg gitSha "$SC_GIT_SHA" --arg region "$SC_REGION" --arg stateMachine "${SC_SFN_NAME:-}" \
    --arg execution "$SC_EXEC_NAME" --arg clusterId "${SC_CLUSTER_ID:-}" --arg clusterRuntime "$SC_CLUSTER_KEY" \
    --arg jar "${SC_JAR_URI:-}" --arg jarSha256 "${SC_JAR_SHA256:-}" --arg jarSource "${SC_JAR_SOURCE:-}" \
    --argjson stages "${SC_STAGE_NAMES:-[]}" --arg started "${SC_STARTED:-}" \
    --arg ended "${SC_ENDED:-}" --arg status "$status" --argjson waitedSeconds "${SC_ELAPSED:-0}" \
    '{runId: $runId, phase: $phase, datasetId: $datasetId, datasetVersion: $datasetVersion,
      sampleSizeDeclared: $sampleSizeDeclared, sampleSizeVerified: false, gitSha: $gitSha, region: $region,
      stateMachine: $stateMachine, execution: $execution, clusterId: $clusterId,
      clusterRuntime: $clusterRuntime, jar: $jar, jarSha256: $jarSha256, jarSource: $jarSource,
      stages: $stages, startedUtc: $started, endedUtc: $ended, status: $status,
      waitedSeconds: $waitedSeconds}' >"$SC_RECORD"
  printf 'provenance record (%s): %s\n' "$status" "$SC_RECORD"
}

# --------------------------------------------------------------- arguments
SC_PHASE=""
SC_SPEC=""
SC_DATASET_ID=""
SC_DATASET_VERSION=""
SC_SAMPLE=""
SC_RUN_ID=""
SC_TIMEOUT="$SC_MAX_TIMEOUT"
SC_BUDGET_ACK="false"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --phase) [ "$#" -ge 2 ] || sc_fail "--phase needs a value" 2; SC_PHASE="$2"; shift 2 ;;
    --pipeline-spec) [ "$#" -ge 2 ] || sc_fail "--pipeline-spec needs a value" 2; SC_SPEC="$2"; shift 2 ;;
    --dataset-id) [ "$#" -ge 2 ] || sc_fail "--dataset-id needs a value" 2; SC_DATASET_ID="$2"; shift 2 ;;
    --dataset-version) [ "$#" -ge 2 ] || sc_fail "--dataset-version needs a value" 2; SC_DATASET_VERSION="$2"; shift 2 ;;
    --sample-size) [ "$#" -ge 2 ] || sc_fail "--sample-size needs a value" 2; SC_SAMPLE="$2"; shift 2 ;;
    --run-id) [ "$#" -ge 2 ] || sc_fail "--run-id needs a value" 2; SC_RUN_ID="$2"; shift 2 ;;
    --timeout-seconds) [ "$#" -ge 2 ] || sc_fail "--timeout-seconds needs a value" 2; SC_TIMEOUT="$2"; shift 2 ;;
    --i-acknowledge-the-usd-25-budget) SC_BUDGET_ACK="true"; shift ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
[ "$SC_BUDGET_ACK" = "true" ] || sc_fail "refused: pass --i-acknowledge-the-usd-25-budget (the run spends from the USD 25 project ceiling)" 2
case "$SC_PHASE" in
  hadoop) SC_CLUSTER_KEY="mapreduce" ;;
  spark) SC_CLUSTER_KEY="spark" ;;
  *) sc_fail "--phase hadoop|spark is required" 2 ;;
esac
if [ -z "$SC_SPEC" ] || [ ! -f "$SC_SPEC" ]; then
  sc_fail "--pipeline-spec must name an existing JSON file" 2
fi
! sc_has_newline "$SC_DATASET_ID" || sc_fail "--dataset-id must not contain a newline" 2
! sc_has_newline "$SC_DATASET_VERSION" || sc_fail "--dataset-version must not contain a newline" 2
printf '%s' "$SC_DATASET_ID" | grep -Eq '^[a-z0-9][a-z0-9-]{0,62}$' || sc_fail "--dataset-id must be lowercase letters, digits and dashes" 2
printf '%s' "$SC_DATASET_VERSION" | grep -Eq '^[A-Za-z0-9][A-Za-z0-9._-]{0,62}$' || sc_fail "--dataset-version has unexpected characters" 2
sc_is_uint "$SC_SAMPLE" || sc_fail "--sample-size must be a positive integer" 2
if [ "$SC_SAMPLE" -lt 1 ] || [ "$SC_SAMPLE" -gt "$SC_MAX_SAMPLE" ]; then
  sc_fail "--sample-size ${SC_SAMPLE} is outside 1..${SC_MAX_SAMPLE} (hard maximum; raising it needs the human and a cost estimate)" 2
fi
sc_is_uint "$SC_TIMEOUT" || sc_fail "--timeout-seconds must be a positive integer" 2
if [ "$SC_TIMEOUT" -lt 60 ] || [ "$SC_TIMEOUT" -gt "$SC_MAX_TIMEOUT" ]; then
  sc_fail "--timeout-seconds ${SC_TIMEOUT} is outside 60..${SC_MAX_TIMEOUT}" 2
fi

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
# Repair round 3 (R1-N2): `type -P` finds an executable FILE on PATH only.
# `command -v aws` always succeeds once scripts/lib/aws-bounds.sh has defined
# the aws() function, so it could never refuse a missing AWS CLI.
for tool in git terraform jq aws uuidgen; do
  type -P "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
command -v shasum >/dev/null 2>&1 || command -v sha256sum >/dev/null 2>&1 || sc_fail "neither shasum nor sha256sum found" 2
# Run id after the tool check (repair 2, N-C7), so a missing uuidgen is the
# documented exit 2 refusal, not an ERR-trap exit 1.
if [ -z "$SC_RUN_ID" ]; then
  SC_RUN_ID="run-$(uuidgen | tr 'A-F' 'a-f')"
fi
sc_is_run_id "$SC_RUN_ID" || sc_fail "--run-id must be run-<lowercase version 4 UUID> (core RunIds grammar)" 2
# Round 4 (B-10): the repository is the one this script lives in; a different
# current directory (another clone) is refused, so the checks, the build and
# the classifier always belong to the same tree.
# Phase 13 (F5): outside any git work tree `git rev-parse` fails; that is
# refused (exit 2) instead of running `cd ""`.
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_TOPLEVEL="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
[ -n "$SC_TOPLEVEL" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
SC_REPO_ROOT="$(cd "$SC_TOPLEVEL" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
export AWS_PAGER=""
SC_REGION="${SC_OPS_AWS_REGION:-us-east-2}"
case "$SC_REGION" in
  [a-z][a-z]-*-[0-9]) ;;
  *) sc_fail "SC_OPS_AWS_REGION does not look like a Region (example us-east-2)" 2 ;;
esac
export AWS_REGION="$SC_REGION" AWS_DEFAULT_REGION="$SC_REGION"
SC_TF_DIR="${SC_OPS_TF_DIR:-${SC_REPO_ROOT}/infra/terraform/environments/course}"
[ -d "$SC_TF_DIR" ] || sc_fail "Terraform root not found: $SC_TF_DIR" 2
# Round 4 (B-03): only this repository's course root is used, as in cleanup.sh.
SC_COURSE_DIR_REAL="$(cd "${SC_REPO_ROOT}/infra/terraform/environments/course" && pwd -P)"
SC_TF_DIR_REAL="$(cd "$SC_TF_DIR" && pwd -P)"
[ "$SC_TF_DIR_REAL" = "$SC_COURSE_DIR_REAL" ] ||
  sc_fail "SC_OPS_TF_DIR must be this repository's infra/terraform/environments/course; another Terraform root is refused" 2
SC_TF_DIR="$SC_TF_DIR_REAL"
[ -d "$SC_TF_DIR" ] || sc_fail "Terraform root not found: $SC_TF_DIR" 2
SC_CORE_BASELINE="${SC_OPS_EMR_CORE_BASELINE:-2}"
sc_is_uint "$SC_CORE_BASELINE" || sc_fail "SC_OPS_EMR_CORE_BASELINE must be an integer" 2
[ "$SC_CORE_BASELINE" -le "$SC_HARD_MAX_CORE" ] || sc_fail "SC_OPS_EMR_CORE_BASELINE above the hard maximum ${SC_HARD_MAX_CORE}" 2
SC_POLL="${SC_OPS_POLL_SECONDS:-30}"
sc_is_uint "$SC_POLL" || sc_fail "SC_OPS_POLL_SECONDS must be an integer" 2
[ "$SC_POLL" -ge 10 ] || SC_POLL=10
SC_RUN_DIR="${SC_OPS_RUN_DIR:-${SC_REPO_ROOT}/target/pipeline-runs}"
sc_resolve_profile
sc_aws_bounds_print
sc_check_account
printf 'region: %s\nphase: %s\nrun id: %s\ndataset: %s %s\ndeclared sample size: %s (maximum %s; not enforced at run time)\ntimeout: %s s\n' \
  "$SC_REGION" "$SC_PHASE" "$SC_RUN_ID" "$SC_DATASET_ID" "$SC_DATASET_VERSION" "$SC_SAMPLE" "$SC_MAX_SAMPLE" "$SC_TIMEOUT"
sc_ok

# -------------------------------------------------------------- 2 clean tree
sc_step 2 clean-tree
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  printf '%s\n' "$SC_DIRTY" >&2
  sc_fail "source tree is dirty (git status --porcelain above); a run must be reproducible from one commit" 2
fi
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
printf 'git sha: %s\n' "$SC_GIT_SHA"
sc_ok

# ------------------------------------------------------------ 3 read outputs
sc_step 3 read-outputs
SC_OUT="$(terraform -chdir="$SC_TF_DIR" output -json)"
SC_SFN_ARN="$(printf '%s' "$SC_OUT" | jq -r '.workflow.value.state_machine_arn // empty')"
SC_KMS_ARN="$(printf '%s' "$SC_OUT" | jq -r '.identity.value.kms_key_arn // empty')"
SC_RAW="$(printf '%s' "$SC_OUT" | jq -r '.data.value.buckets.raw // empty')"
SC_CURATED="$(printf '%s' "$SC_OUT" | jq -r '.data.value.buckets.curated // empty')"
SC_GRAPH="$(printf '%s' "$SC_OUT" | jq -r '.data.value.buckets.graph // empty')"
SC_RAG="$(printf '%s' "$SC_OUT" | jq -r '.data.value.buckets.rag // empty')"
SC_EMR_ENABLED="$(printf '%s' "$SC_OUT" | jq -r --arg k "$SC_CLUSTER_KEY" '.emr.value[$k].enabled // false')"
SC_CLUSTER_ID="$(printf '%s' "$SC_OUT" | jq -r --arg k "$SC_CLUSTER_KEY" '.emr.value[$k].cluster_id // empty')"
SC_TF_PRIMARY_TYPE="$(printf '%s' "$SC_OUT" | jq -r --arg k "$SC_CLUSTER_KEY" '.emr.value[$k].capacity.primary.type // empty')"
SC_TF_CORE_TYPE="$(printf '%s' "$SC_OUT" | jq -r --arg k "$SC_CLUSTER_KEY" '.emr.value[$k].capacity.core.type // empty')"
for v in SC_SFN_ARN SC_KMS_ARN SC_RAW SC_CURATED SC_GRAPH SC_RAG SC_TF_PRIMARY_TYPE SC_TF_CORE_TYPE; do
  [ -n "${!v}" ] || sc_fail "Terraform output is missing ${v}; is the environment applied?" 2
done
SC_SFN_NAME="${SC_SFN_ARN##*:}"
printf 'state machine: %s\nbuckets: raw %s, curated %s, graph %s, rag %s\n' "$SC_SFN_NAME" "$SC_RAW" "$SC_CURATED" "$SC_GRAPH" "$SC_RAG"
sc_ok

# ------------------------------------------------------------ 4 emr enabled
sc_step 4 emr-enabled
if [ "$SC_EMR_ENABLED" != "true" ] || [ -z "$SC_CLUSTER_ID" ]; then
  printf 'REMINDER: the %s EMR cluster is not enabled. EMR is off by default and bills per hour.\n' "$SC_CLUSTER_KEY" >&2
  printf '  The HUMAN sets TF_VAR_enable_emr_%s=true, runs scripts/plan.sh, reviews the cost, applies outside\n' "$SC_CLUSTER_KEY" >&2
  printf '  any agent session, reruns this script, and afterwards sets it back to false and applies again.\n' >&2
  sc_fail "EMR cluster ${SC_CLUSTER_KEY} not enabled; this script never creates a cluster" 2
fi
# From here on every exit prints the disable reminder (C5-1).
SC_REMIND_DISABLE="true"
SC_EMR_STATE="$(aws emr describe-cluster --cluster-id "$SC_CLUSTER_ID" --query 'Cluster.Status.State' --output text)"
case "$SC_EMR_STATE" in
  WAITING | RUNNING) printf 'cluster %s (%s) is %s\n' "$SC_CLUSTER_ID" "$SC_CLUSTER_KEY" "$SC_EMR_STATE" ;;
  *) sc_fail "cluster ${SC_CLUSTER_ID} is ${SC_EMR_STATE}, not WAITING or RUNNING (auto-terminated after idling? the enable variable is still true)" 2 ;;
esac
sc_ok

# --------------------------------------------------------- 5 baseline capacity
sc_step 5 baseline-capacity
# `aws emr list-instance-groups` is not in this AWS CLI (observed live:
# "Found invalid choice"), so the same facts come from list-instances, one
# call per group type. One line per active instance: "<TYPE> 1 <instance type>".
# Active = AWAITING_FULFILLMENT, PROVISIONING, BOOTSTRAPPING, RUNNING (the CLI
# default), so this counts live instances, not the requested count.
SC_GROUPS=""
for SC_GT in MASTER CORE TASK; do
  SC_GROUPS_PART="$(aws emr list-instances --cluster-id "$SC_CLUSTER_ID" --instance-group-types "$SC_GT" --output json |
    jq -r --arg t "$SC_GT" '.Instances[]? | "\($t) 1 \(.InstanceType)"')"
  if [ -n "$SC_GROUPS_PART" ]; then
    SC_GROUPS="${SC_GROUPS:+${SC_GROUPS}$'\n'}${SC_GROUPS_PART}"
  fi
done
printf '%s\n' "$SC_GROUPS"
SC_CORE_COUNT="$(printf '%s\n' "$SC_GROUPS" | awk '$1 == "CORE" { n += $2 } END { print n + 0 }')"
SC_TASK_GROUPS="$(printf '%s\n' "$SC_GROUPS" | awk '$1 == "TASK" { n += 1 } END { print n + 0 }')"
SC_BAD_TYPES="$(printf '%s\n' "$SC_GROUPS" | awk -v p="$SC_TF_PRIMARY_TYPE" -v c="$SC_TF_CORE_TYPE" \
  '($1 == "MASTER" && $3 != p) || ($1 == "CORE" && $3 != c) { print $1 " " $3 }')"
[ "$SC_TASK_GROUPS" -eq 0 ] || sc_fail "cluster has ${SC_TASK_GROUPS} TASK group(s); the approved baseline has none" 2
[ "$SC_CORE_COUNT" -le "$SC_CORE_BASELINE" ] || sc_fail "cluster has ${SC_CORE_COUNT} core nodes, above the approved baseline ${SC_CORE_BASELINE}; refused" 2
[ -z "$SC_BAD_TYPES" ] || sc_fail "instance types differ from the Terraform capacity (primary ${SC_TF_PRIMARY_TYPE}, core ${SC_TF_CORE_TYPE}): ${SC_BAD_TYPES}; refused" 2
printf 'capacity within baseline: core %s <= %s, no task group, types as in Terraform\n' "$SC_CORE_COUNT" "$SC_CORE_BASELINE"
sc_ok

# ------------------------------------------------------------ 6 job artifacts
sc_step 6 job-artifacts
SC_ARTIFACT_PREFIX="artifacts/${SC_GIT_SHA}"
SC_HADOOP_JAR="s3://${SC_CURATED}/${SC_ARTIFACT_PREFIX}/scholarchain-hadoop-jobs.jar"
SC_SPARK_JAR="s3://${SC_CURATED}/${SC_ARTIFACT_PREFIX}/scholarchain-spark-jobs.jar"
if [ "$SC_PHASE" = "hadoop" ]; then
  SC_JAR_NAME="scholarchain-hadoop-jobs.jar"
  SC_JAR_PROJECT="hadoop"
else
  SC_JAR_NAME="scholarchain-spark-jobs.jar"
  SC_JAR_PROJECT="sparkAnalytics"
fi
SC_JAR_KEY="${SC_ARTIFACT_PREFIX}/${SC_JAR_NAME}"
SC_JAR_URI="s3://${SC_CURATED}/${SC_JAR_KEY}"

sc_jar_head() {
  # Repair 2 (N-C3): sets SC_JAR_STATE to present, absent or error, and
  # SC_JAR_HEAD_OUT to the CLI output. Only a 404 / NotFound answer counts as
  # absent; any other error (403, throttling, network) is "error" and the
  # caller refuses. The ERR trap is cleared inside the substitution so the
  # expected not-found exit does not run sc_on_err there (errtrace).
  local rc=0
  SC_JAR_HEAD_OUT="$(
    trap - ERR
    aws s3api head-object --bucket "$SC_CURATED" --key "$SC_JAR_KEY" --query 'Metadata' --output json 2>&1
  )" || rc=$?
  if [ "$rc" -eq 0 ]; then
    SC_JAR_STATE="present"
  elif printf '%s\n' "$SC_JAR_HEAD_OUT" | grep -E 'An error occurred \((404|NotFound)\)' >/dev/null; then
    # CLI error text form "An error occurred (404) when calling the HeadObject
    # operation: Not Found" is UNVERIFIED offline; any other text refuses.
    SC_JAR_STATE="absent"
  else
    SC_JAR_STATE="error"
    SC_JAR_HEAD_RC="$rc"
  fi
}

sc_jar_head
if [ "$SC_JAR_STATE" = "error" ]; then
  printf '%s\n' "$SC_JAR_HEAD_OUT" >&2
  sc_fail "head-object on ${SC_JAR_URI} failed (exit ${SC_JAR_HEAD_RC}) with an error other than not found (output above); refused, nothing is built or uploaded (an existing jar must never be overwritten)" 2
fi
if [ "$SC_JAR_STATE" = "present" ]; then
  SC_JAR_META="$SC_JAR_HEAD_OUT"
  SC_JAR_META_SHA="$(printf '%s' "$SC_JAR_META" | jq -r '.gitsha // ""')"
  SC_JAR_SHA256="$(printf '%s' "$SC_JAR_META" | jq -r '.sha256 // ""')"
  [ "$SC_JAR_META_SHA" = "$SC_GIT_SHA" ] ||
    sc_fail "${SC_JAR_URI} exists but its gitsha metadata is '${SC_JAR_META_SHA}', not ${SC_GIT_SHA}; it cannot be proven to be this commit's jar (the human decides; deleting it is data destruction)" 2
  [ -n "$SC_JAR_SHA256" ] || sc_fail "${SC_JAR_URI} has no sha256 metadata; refused" 2
  SC_JAR_SOURCE="s3-existing"
  printf 'jar present: %s (gitsha matches, sha256 %s)\n' "$SC_JAR_URI" "$SC_JAR_SHA256"
else
  command -v sbt >/dev/null 2>&1 || sc_fail "the jar is not in S3 and sbt is not on PATH to build it" 2
  # shellcheck disable=SC2009 # docs/agents.md section 16 rule 2 prescribes this ps|grep check, not pgrep -f
  # No grep -q (repair 2, N-C2): under pipefail an early grep exit can SIGPIPE ps.
  if ps -axo pid,command | grep '[j]ava.*sbt' >/dev/null; then
    sc_fail "another sbt JVM is running; one sbt at a time (docs/agents.md section 16 rule 2)" 2
  fi
  printf 'jar not in S3: building it at %s with sbt --batch packageJobs\n' "$SC_GIT_SHA"
  (cd "$SC_REPO_ROOT" && sbt --batch packageJobs)
  [ -z "$(git -C "$SC_REPO_ROOT" status --porcelain)" ] || sc_fail "the build changed tracked or unignored files; refused" 2
  [ "$(git -C "$SC_REPO_ROOT" rev-parse HEAD)" = "$SC_GIT_SHA" ] || sc_fail "HEAD moved during the build; refused" 2
  # Round 4 (B-07): exactly one match, so a stale jar of the same name in an
  # old scala-3.x directory cannot be picked by directory order; a missing
  # directory is the documented exit 2, not an ERR exit 1. A modification-time
  # test is not used: sbt-assembly may leave an up-to-date jar untouched.
  SC_JAR_DIR="${SC_REPO_ROOT}/target/modules/${SC_JAR_PROJECT}"
  [ -d "$SC_JAR_DIR" ] || sc_fail "target/modules/${SC_JAR_PROJECT} does not exist after sbt packageJobs" 2
  SC_LOCAL_JARS="$(find "$SC_JAR_DIR" -name "$SC_JAR_NAME" -type f 2>/dev/null || true)"
  SC_LOCAL_JAR_COUNT="$(printf '%s\n' "$SC_LOCAL_JARS" | grep -c . || true)"
  [ "$SC_LOCAL_JAR_COUNT" = "1" ] ||
    sc_fail "expected exactly one ${SC_JAR_NAME} under target/modules/${SC_JAR_PROJECT}, found ${SC_LOCAL_JAR_COUNT} (a stale jar from an older build directory? the human removes the stale directory)" 2
  SC_LOCAL_JAR="$SC_LOCAL_JARS"
  SC_JAR_SHA256="$(sc_sha256 "$SC_LOCAL_JAR")"
  # Repair 2 (N-C3): never overwrite artifacts/<sha>/<jar>. Re-check right
  # before the upload (the build takes minutes); anything but "absent" refuses.
  # A second run of the same commit in the seconds between this check and the
  # upload is not excluded (no conditional-write flag is used: CLI support for
  # put-object --if-none-match is UNVERIFIED offline).
  sc_jar_head
  if [ "$SC_JAR_STATE" != "absent" ]; then
    printf '%s\n' "$SC_JAR_HEAD_OUT" >&2
    sc_fail "${SC_JAR_URI} is no longer reported absent (state ${SC_JAR_STATE}) after the build; refused, the existing object is not overwritten; rerun to reuse it" 2
  fi
  aws s3 cp "$SC_LOCAL_JAR" "$SC_JAR_URI" --sse aws:kms --sse-kms-key-id "$SC_KMS_ARN" \
    --metadata "gitsha=${SC_GIT_SHA},sha256=${SC_JAR_SHA256}" --only-show-errors
  SC_JAR_SOURCE="built-here"
  printf 'jar built and uploaded: %s (sha256 %s)\n' "$SC_JAR_URI" "$SC_JAR_SHA256"
fi
sc_ok

# --------------------------------------------------------------- 7 build input
sc_step 7 build-input
SC_INPUT="$(jq -c \
  --arg phase "$SC_PHASE" --arg run "$SC_RUN_ID" --arg cid "$SC_CLUSTER_ID" --arg ckey "$SC_CLUSTER_KEY" \
  --arg raw "$SC_RAW" --arg cur "$SC_CURATED" --arg gra "$SC_GRAPH" --arg rag "$SC_RAG" \
  --arg hjar "$SC_HADOOP_JAR" --arg sjar "$SC_SPARK_JAR" '
  def subst: gsub("@RUN_ID@"; $run) | gsub("@RAW@"; $raw) | gsub("@CURATED@"; $cur) | gsub("@GRAPH@"; $gra)
             | gsub("@RAG@"; $rag) | gsub("@SPARK_JAR@"; $sjar) | gsub("@HADOOP_JAR@"; $hjar);
  if $phase == "hadoop" then
    {runId: $run, clusterIds: {($ckey): $cid}, artifacts: {hadoopJar: $hjar},
     hadoopStages: [.hadoopStages[] | {name: .name, args: ([.args[] | subst]
       | if any(.[]; startswith("run=")) then . else . + ["run=" + $run] end)}]}
  else
    {runId: $run, clusterIds: {($ckey): $cid}, spark: {args: [.spark.args[] | subst]}}
  end' "$SC_SPEC")"
if [ "$SC_PHASE" = "hadoop" ]; then
  SC_STAGE_COUNT="$(printf '%s' "$SC_INPUT" | jq '.hadoopStages | length')"
  if [ "$SC_STAGE_COUNT" -lt 1 ] || [ "$SC_STAGE_COUNT" -gt "$SC_MAX_STAGES" ]; then
    sc_fail "the spec has ${SC_STAGE_COUNT} Hadoop stages; allowed 1..${SC_MAX_STAGES}" 2
  fi
  SC_BAD_RUN="$(printf '%s' "$SC_INPUT" | jq -r --arg r "run=${SC_RUN_ID}" '[.hadoopStages[].args[] | select(startswith("run=") and . != $r)] | length')"
  [ "$SC_BAD_RUN" = "0" ] || sc_fail "a stage names a different run= than ${SC_RUN_ID}" 2
  SC_STAGE_NAMES="$(printf '%s' "$SC_INPUT" | jq -c '[.hadoopStages[].name]')"
else
  [ "$(printf '%s' "$SC_INPUT" | jq -r '.spark.args[0] // ""')" = "spark-submit" ] || sc_fail "spark args must start with spark-submit" 2
  SC_STAGE_NAMES='["spark-analytics"]'
fi
# Repair 1 (S6-09): every URI of ANY scheme, matched case-insensitively, must
# be lowercase s3:// or s3a:// inside one of this environment's four buckets.
SC_FOREIGN="$(printf '%s' "$SC_INPUT" | jq -r --arg raw "$SC_RAW" --arg cur "$SC_CURATED" --arg gra "$SC_GRAPH" --arg rag "$SC_RAG" '
  [.. | strings | scan("[a-z][a-z0-9+.-]*://[^,;= \"]+"; "i")]
  | map(select(test("^s3a?://(" + ([$raw, $cur, $gra, $rag] | map(gsub("[.]"; "[.]")) | join("|")) + ")/") | not))
  | .[]')"
[ -z "$SC_FOREIGN" ] || sc_fail "the spec references locations outside this environment's buckets (or a scheme other than s3:// and s3a://): ${SC_FOREIGN}" 2
if printf '%s' "$SC_INPUT" | grep '@[A-Z_]*@' >/dev/null; then
  sc_fail "the spec has an unknown @PLACEHOLDER@ left after substitution" 2
fi
printf 'stages: %s\n' "$SC_STAGE_NAMES"
sc_ok

# ------------------------------------------------------------ 8 start execution
sc_step 8 start-execution
SC_EXEC_NAME="${SC_RUN_ID}-${SC_PHASE}"
SC_STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
SC_ELAPSED=0
SC_EXEC_ARN="$(aws stepfunctions start-execution --state-machine-arn "$SC_SFN_ARN" --name "$SC_EXEC_NAME" \
  --input "$SC_INPUT" --query 'executionArn' --output text)"
printf 'execution started: %s (state machine %s) at %s\n' "$SC_EXEC_NAME" "$SC_SFN_NAME" "$SC_STARTED"
# Repair 1 (S6-08): a record exists as soon as the run spends money.
sc_write_record "STARTED"
sc_ok

# ------------------------------------------------------------------- 9 wait
sc_step 9 wait
SC_STATUS="RUNNING"
while [ "$SC_STATUS" = "RUNNING" ] && [ "$SC_ELAPSED" -lt "$SC_TIMEOUT" ]; do
  sleep "$SC_POLL"
  SC_ELAPSED=$((SC_ELAPSED + SC_POLL))
  SC_STATUS="$(aws stepfunctions describe-execution --execution-arn "$SC_EXEC_ARN" --query 'status' --output text)"
  printf 'execution %s status %s after %s s\n' "$SC_EXEC_NAME" "$SC_STATUS" "$SC_ELAPSED"
done
SC_ENDED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sc_ok

# ------------------------------------------------------------ 10 provenance
sc_step 10 provenance-record
sc_write_record "$SC_STATUS"
sc_ok

case "$SC_STATUS" in
  SUCCEEDED)
    sc_remind_disable
    printf 'SCHOLARCHAIN RESULT %s OK exit=0 run=%s status=SUCCEEDED\n' "$SC_SCRIPT" "$SC_RUN_ID"
    ;;
  RUNNING)
    printf 'Wait timed out after %s s. The execution is NOT stopped by this script; it ends at the state machine timeout.\n' "$SC_ELAPSED" >&2
    sc_remind_disable
    printf 'SCHOLARCHAIN RESULT %s FAIL exit=7 run=%s status=RUNNING (timeout)\n' "$SC_SCRIPT" "$SC_RUN_ID" >&2
    exit 7
    ;;
  *)
    printf 'Execution ended %s. See the run-events queue record (none for TIMED_OUT or ABORTED) and the EMR step logs under s3://%s/logs/emr/%s/.\n' "$SC_STATUS" "$SC_CURATED" "$SC_CLUSTER_KEY" >&2
    sc_remind_disable
    printf 'SCHOLARCHAIN RESULT %s FAIL exit=6 run=%s status=%s\n' "$SC_SCRIPT" "$SC_RUN_ID" "$SC_STATUS" >&2
    exit 6
    ;;
esac
