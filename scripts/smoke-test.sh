#!/usr/bin/env bash
# ScholarChain smoke-test.sh: READ-ONLY checks that the deployed resources of
# one environment exist and that the services revision is the expected Git SHA.
#
# Owner: infra-engineer (stage S14). Executed by deploy-engineer after a
# deploy or rollback (stages S16, S17), only after registration
# (docs/agents.md section 8: registry EMPTY, so AUTHORED, NOT APPROVED).
#
# Read-only: AWS describe-* and list-* calls only (plus sts
# get-caller-identity for the account guard), and `terraform output`, which
# reads names already in state. Nothing is created, changed or deleted.
#
# NOT REACHABLE AS BUILT: HttpServer.bind refuses every host except loopback
# (docs/services.md 4.4 and 17.1 item 1), and no load balancer exists. This
# script performs NO HTTP check and never reports one as passed; the
# http-check step always prints SKIP. Phase 13 BLOCKED-ON service-engineer.
#
# Steps: 1 preflight  2 read outputs  3 ecs service and revision  4 ecr image
#        5 dynamodb tables  6 s3 buckets  7 s3 vectors  8 workflow
#        9 optional neptune and emr  10 http check (SKIP)
# Every check runs; the script exits non-zero if any check failed.
#
# Arguments
#   --expect-sha <40-hex>   expected image tag (default: HEAD of this repository)
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   SC_OPS_AWS_REGION       default us-east-2
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable holding the AWS profile
#                           (default AWS_PROFILE); the value is never printed.
#                           A read-only profile is enough.
#   SC_OPS_TF_DIR           default <repo>/infra/terraform/environments/course
#   TF_VAR_allowed_account_ids    if set, the caller account must be in it
#                                 (advisory here: this script changes nothing)
#
# Exit codes: 0 every check passed; 1 unexpected command failure (the
# command's own code is printed); 2 refused; 5 one or more checks failed
# (each printed as CHECK ... FAIL).

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="smoke-test.sh"
readonly SC_TOTAL=10
SC_STEP_NO=0
SC_STEP_NAME="startup"
SC_FAILED_CHECKS=0

sc_step() {
  SC_STEP_NO="$1"
  SC_STEP_NAME="$2"
  printf 'SCHOLARCHAIN STEP %s/%s %s START (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_ok() {
  printf 'SCHOLARCHAIN STEP %s/%s %s OK (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"
}

sc_step_end() {
  # OK if no check failed in this step, FAIL otherwise (the script continues).
  if [ "$1" -eq "$SC_FAILED_CHECKS" ]; then
    sc_ok
  else
    printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): %s check(s) failed in this step\n' \
      "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$((SC_FAILED_CHECKS - $1))" >&2
  fi
}

sc_fail() {
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): %s\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$1" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=%s\n' "$SC_SCRIPT" "$2" >&2
  exit "$2"
}

sc_on_err() {
  # Exit code 1 always (header contract, P8-08); the command's own code is
  # printed. An exit 5 therefore always means "checks failed".
  local rc="$1" line="$2" cmd="$3"
  trap - ERR
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): command at line %s exited %s: %s\n' \
    "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=1 (command exit %s)\n' "$SC_SCRIPT" "$rc" >&2
  exit 1
}
trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

sc_mask_account() {
  # Account-ID contexts only (repair 1, S6-04): ARNs, ECR registry hosts, the
  # word account followed by the number, account_id / owner_id / registry_id
  # attributes (any case), and quoted standalone 12-digit values (repair 2,
  # N-C1). Each rule needs a non-alphanumeric character or a quote right after
  # the 12 digits, so hex SHAs and sha256 values are never touched.
  sed -E \
    -e 's/(arn:aws[a-z-]*:[a-z0-9-]*:[a-z0-9-]*:)[0-9]{12}/\1<account>/g' \
    -e 's/(amazonaws\.com\/)[0-9]{12}(\/)/\1<account>\2/g' \
    -e 's/(^|[^0-9A-Za-z])[0-9]{12}(\.dkr\.ecr\.)/\1<account>\2/g' \
    -e 's/([Aa]ccount[^0-9A-Za-z]{1,12})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\2/g' \
    -e 's/(([Aa]ccount|[Oo]wner|[Rr]egistry)_?[Ii][Dd][^0-9A-Za-z]{1,6})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\3/g' \
    -e "s/([\"'])[0-9]{12}([\"'])/\1<account>\2/g"
}
exec > >(sc_mask_account) 2> >(sc_mask_account >&2)

sc_check_pass() { printf 'CHECK %s PASS %s\n' "$1" "$2"; }
sc_check_fail() {
  printf 'CHECK %s FAIL %s\n' "$1" "$2" >&2
  SC_FAILED_CHECKS=$((SC_FAILED_CHECKS + 1))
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
  [ -n "${TF_VAR_allowed_account_ids:-}" ] || {
    printf 'WARNING: TF_VAR_allowed_account_ids is not set; the caller account is not checked\n' >&2
    return 0
  }
  local caller
  caller="$(aws sts get-caller-identity --query Account --output text)"
  if printf '%s' "$TF_VAR_allowed_account_ids" | jq -e --arg a "$caller" 'index($a) != null' >/dev/null; then
    printf 'account check: caller account is in TF_VAR_allowed_account_ids (value not printed)\n'
  else
    sc_fail "the caller account is not in TF_VAR_allowed_account_ids" 2
  fi
}

# --------------------------------------------------------------- arguments
SC_EXPECT_SHA=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --expect-sha) [ "$#" -ge 2 ] || sc_fail "--expect-sha needs a value" 2; SC_EXPECT_SHA="$2"; shift 2 ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git terraform jq aws; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
# Round 4 (B-10): the repository is the one this script lives in; a different
# current directory (another clone) is refused, so the checks, the build and
# the classifier always belong to the same tree.
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_REPO_ROOT="$(cd "$(git rev-parse --show-toplevel)" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
export AWS_PAGER=""
[ -n "$SC_EXPECT_SHA" ] || SC_EXPECT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
case "$SC_EXPECT_SHA" in
  *[!0-9a-f]*) sc_fail "expected SHA must be lowercase hex" 2 ;;
esac
[ "${#SC_EXPECT_SHA}" -eq 40 ] || sc_fail "expected SHA must be 40 characters" 2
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
sc_resolve_profile
sc_check_account
printf 'region: %s\nexpected image tag: %s\n' "$SC_REGION" "$SC_EXPECT_SHA"
sc_ok

# ------------------------------------------------------------- 2 read outputs
sc_step 2 read-outputs
# Outputs hold ARNs with the account ID: kept in variables, never printed whole.
SC_OUT="$(terraform -chdir="$SC_TF_DIR" output -json)"
SC_CLUSTER="$(printf '%s' "$SC_OUT" | jq -r '.compute.value.ecs_cluster // empty')"
SC_SERVICE="$(printf '%s' "$SC_OUT" | jq -r '.compute.value.service // empty')"
SC_ECR_URL="$(printf '%s' "$SC_OUT" | jq -r '.compute.value.ecr_repository_url // empty')"
SC_SFN_ARN="$(printf '%s' "$SC_OUT" | jq -r '.workflow.value.state_machine_arn // empty')"
SC_QUEUE_URL="$(printf '%s' "$SC_OUT" | jq -r '.workflow.value.run_events_queue // empty')"
SC_VECTOR_BUCKET="$(printf '%s' "$SC_OUT" | jq -r '.data.value.vectors.bucket // empty')"
for v in SC_CLUSTER SC_SERVICE SC_ECR_URL SC_SFN_ARN SC_QUEUE_URL SC_VECTOR_BUCKET; do
  [ -n "${!v}" ] || sc_fail "Terraform output is missing ${v}; is the environment applied?" 2
done
SC_REPO_NAME="${SC_ECR_URL#*/}"
SC_QUEUE_NAME="${SC_QUEUE_URL##*/}"
SC_TABLES="$(printf '%s' "$SC_OUT" | jq -r '.data.value.tables[]')"
SC_BUCKETS="$(printf '%s' "$SC_OUT" | jq -r '.data.value.buckets[]')"
SC_INDEXES="$(printf '%s' "$SC_OUT" | jq -r '.data.value.vectors.indexes[]')"
SC_NEPTUNE_ENABLED="$(printf '%s' "$SC_OUT" | jq -r '.data.value.neptune.enabled')"
SC_NEPTUNE_ID="$(printf '%s' "$SC_OUT" | jq -r '.data.value.neptune.cluster // empty')"
SC_EMR_IDS="$(printf '%s' "$SC_OUT" | jq -r '.emr.value | to_entries[] | select(.value.enabled) | "\(.key)=\(.value.cluster_id)"')"
sc_ok

# ------------------------------------------------------ 3 ecs service revision
sc_step 3 ecs-service-revision
SC_BEFORE=$SC_FAILED_CHECKS
# Round 3 (R2-2): every `if X="$(...)"` below starts its substitution with
# `trap - ERR;`, so an expected failing check does not run sc_on_err in the
# subshell under errtrace (bash 3.2) and print a false RESULT FAIL line.
if SC_SVC="$(trap - ERR; aws ecs describe-services --cluster "$SC_CLUSTER" --services "$SC_SERVICE" --query 'services[0]' --output json)" &&
  [ "$(printf '%s' "$SC_SVC" | jq -r '.status // "MISSING"')" = "ACTIVE" ]; then
  sc_check_pass ecs-service "${SC_SERVICE} ACTIVE"
  SC_TD="$(printf '%s' "$SC_SVC" | jq -r '.taskDefinition')"
  SC_DESIRED="$(printf '%s' "$SC_SVC" | jq -r '.desiredCount')"
  SC_RUNNING="$(printf '%s' "$SC_SVC" | jq -r '.runningCount')"
  SC_DEPLOYMENTS="$(printf '%s' "$SC_SVC" | jq -r '.deployments | length')"
  if SC_IMAGE="$(trap - ERR; aws ecs describe-task-definition --task-definition "$SC_TD" \
    --query "taskDefinition.containerDefinitions[?name=='services'].image | [0]" --output text)"; then
    SC_TAG="${SC_IMAGE##*:}"
    if [ "$SC_TAG" = "$SC_EXPECT_SHA" ]; then
      sc_check_pass ecs-revision "${SC_TD##*/} image tag ${SC_TAG}"
    else
      sc_check_fail ecs-revision "${SC_TD##*/} image tag ${SC_TAG}, expected ${SC_EXPECT_SHA}"
    fi
  else
    sc_check_fail ecs-revision "could not describe task definition ${SC_TD##*/}"
  fi
  if [ "$SC_RUNNING" = "$SC_DESIRED" ] && [ "$SC_DEPLOYMENTS" = "1" ]; then
    sc_check_pass ecs-steady "desired ${SC_DESIRED}, running ${SC_RUNNING}, one deployment"
  else
    sc_check_fail ecs-steady "desired ${SC_DESIRED}, running ${SC_RUNNING}, deployments ${SC_DEPLOYMENTS}"
  fi
  if [ "$SC_DESIRED" = "0" ]; then
    printf 'NOTE: desired count 0: no task runs; only the revision is checked.\n'
  fi
else
  sc_check_fail ecs-service "${SC_SERVICE} not found or not ACTIVE in ${SC_CLUSTER}"
fi
sc_step_end "$SC_BEFORE"

# ------------------------------------------------------------------ 4 ecr image
sc_step 4 ecr-image
SC_BEFORE=$SC_FAILED_CHECKS
if SC_SCAN="$(trap - ERR; aws ecr describe-images --repository-name "$SC_REPO_NAME" --image-ids "imageTag=${SC_EXPECT_SHA}" \
  --query 'imageDetails[0].imageScanStatus.status' --output text)"; then
  sc_check_pass ecr-image "${SC_REPO_NAME}:${SC_EXPECT_SHA} present (scan status ${SC_SCAN})"
else
  sc_check_fail ecr-image "${SC_REPO_NAME}:${SC_EXPECT_SHA} not found"
fi
sc_step_end "$SC_BEFORE"

# ---------------------------------------------------------- 5 dynamodb tables
sc_step 5 dynamodb-tables
SC_BEFORE=$SC_FAILED_CHECKS
for t in $SC_TABLES; do
  if SC_STATUS="$(trap - ERR; aws dynamodb describe-table --table-name "$t" --query 'Table.TableStatus' --output text)" &&
    [ "$SC_STATUS" = "ACTIVE" ]; then
    sc_check_pass dynamodb "${t} ACTIVE"
  else
    sc_check_fail dynamodb "${t} missing or not ACTIVE"
  fi
done
sc_step_end "$SC_BEFORE"

# ---------------------------------------------------------------- 6 s3 buckets
sc_step 6 s3-buckets
SC_BEFORE=$SC_FAILED_CHECKS
for b in $SC_BUCKETS; do
  # A list call with at most one key: proves the bucket exists and is
  # readable by this profile; no object content is read.
  if aws s3api list-objects-v2 --bucket "$b" --max-keys 1 --query 'KeyCount' --output text >/dev/null; then
    sc_check_pass s3-bucket "${b} listable"
  else
    sc_check_fail s3-bucket "${b} missing or not listable"
  fi
done
sc_step_end "$SC_BEFORE"

# --------------------------------------------------------------- 7 s3 vectors
sc_step 7 s3-vectors
SC_BEFORE=$SC_FAILED_CHECKS
# UNVERIFIED offline: the `aws s3vectors list-indexes` subcommand and its
# output shape (.indexes[].indexName) were not checked against an installed CLI.
if SC_FOUND="$(trap - ERR; aws s3vectors list-indexes --vector-bucket-name "$SC_VECTOR_BUCKET" --output json | jq -r '.indexes[]?.indexName')"; then
  for i in $SC_INDEXES; do
    if printf '%s\n' "$SC_FOUND" | grep -x "$i" >/dev/null; then # no -q (repair 2, N-C2)
      sc_check_pass s3-vectors-index "${SC_VECTOR_BUCKET}/${i} present"
    else
      sc_check_fail s3-vectors-index "${SC_VECTOR_BUCKET}/${i} missing"
    fi
  done
else
  sc_check_fail s3-vectors "could not list indexes of ${SC_VECTOR_BUCKET}"
fi
sc_step_end "$SC_BEFORE"

# ----------------------------------------------------------------- 8 workflow
sc_step 8 workflow
SC_BEFORE=$SC_FAILED_CHECKS
if SC_SFN_STATUS="$(trap - ERR; aws stepfunctions describe-state-machine --state-machine-arn "$SC_SFN_ARN" --query 'status' --output text)" &&
  [ "$SC_SFN_STATUS" = "ACTIVE" ]; then
  sc_check_pass state-machine "${SC_SFN_ARN##*:} ACTIVE"
else
  sc_check_fail state-machine "${SC_SFN_ARN##*:} missing or not ACTIVE"
fi
if aws sqs list-queues --queue-name-prefix "$SC_QUEUE_NAME" --output json |
  jq -e --arg n "$SC_QUEUE_NAME" '[.QueueUrls[]? | split("/") | last] | index($n) != null' >/dev/null; then
  sc_check_pass sqs "${SC_QUEUE_NAME} present"
else
  sc_check_fail sqs "${SC_QUEUE_NAME} missing"
fi
sc_step_end "$SC_BEFORE"

# ---------------------------------------------------- 9 optional neptune, emr
sc_step 9 optional-neptune-emr
SC_BEFORE=$SC_FAILED_CHECKS
if [ "$SC_NEPTUNE_ENABLED" = "true" ]; then
  if SC_NEP="$(trap - ERR; aws neptune describe-db-clusters --db-cluster-identifier "$SC_NEPTUNE_ID" --query 'DBClusters[0].Status' --output text)" &&
    [ "$SC_NEP" = "available" ]; then
    sc_check_pass neptune "${SC_NEPTUNE_ID} available (it bills every hour it exists)"
  else
    sc_check_fail neptune "${SC_NEPTUNE_ID} missing or not available"
  fi
else
  printf 'CHECK neptune SKIP enable_neptune=false\n'
fi
if [ -n "$SC_EMR_IDS" ]; then
  for pair in $SC_EMR_IDS; do
    SC_RT="${pair%%=*}"
    SC_ID="${pair#*=}"
    if SC_EMR_STATE="$(trap - ERR; aws emr describe-cluster --cluster-id "$SC_ID" --query 'Cluster.Status.State' --output text)"; then
      case "$SC_EMR_STATE" in
        STARTING | BOOTSTRAPPING | RUNNING | WAITING) sc_check_pass "emr-${SC_RT}" "${SC_ID} ${SC_EMR_STATE} (bills while it runs)" ;;
        *) sc_check_fail "emr-${SC_RT}" "${SC_ID} ${SC_EMR_STATE}" ;;
      esac
    else
      sc_check_fail "emr-${SC_RT}" "${SC_ID} could not be described"
    fi
  done
else
  printf 'CHECK emr SKIP no EMR cluster enabled\n'
fi
sc_step_end "$SC_BEFORE"

# --------------------------------------------------------------- 10 http check
sc_step 10 http-check
printf 'CHECK http SKIP NOT RUN: the services bind loopback only (docs/services.md 4.4, 17.1 item 1);\n'
printf '  no load balancer or ingress exists, so the service is not reachable as built.\n'
printf '  This script does not claim any HTTP check passed. Phase 13 BLOCKED-ON service-engineer.\n'
printf 'SCHOLARCHAIN STEP %s/%s %s SKIP (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"

if [ "$SC_FAILED_CHECKS" -ne 0 ]; then
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=5 failed_checks=%s http_check=NOT_RUN\n' "$SC_SCRIPT" "$SC_FAILED_CHECKS" >&2
  exit 5
fi
printf 'SCHOLARCHAIN RESULT %s OK exit=0 failed_checks=0 http_check=NOT_RUN\n' "$SC_SCRIPT"
