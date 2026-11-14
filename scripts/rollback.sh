#!/usr/bin/env bash
# ScholarChain rollback.sh: point the ECS services service back to the image
# of a recorded previous release SHA, and verify the deployed revision.
#
# Owner: infra-engineer (stage S14). Executed by deploy-engineer (stage S17)
# with the human's approval and a recorded previous release SHA, only after
# registration (docs/agents.md section 8: registry EMPTY, so this script is
# AUTHORED, NOT APPROVED).
#
# Scope: the ECS service only. No Terraform plan or apply, no data operation
# (no S3, DynamoDB, Neptune or vector change), no image push or deletion. The
# image for the previous SHA must still be in ECR (immutable tag; the ECR
# lifecycle keeps the newest 10 images).
#
# What is rolled back: the IMAGE only. The new revision is a copy of the
# revision the service runs now (normally the Terraform-managed one that
# deploy.sh released) with the services image changed to the previous SHA, so
# environment, secrets (ARNs), roles and size stay as they are now. This
# script registers that revision itself; it is not in Terraform state
# (S6-11), stays registered after cleanup, and needs ecs:TagResource if run
# under the optional deployment role (UNVERIFIED; granted since round 4, A3-3,
# only as part of RegisterTaskDefinition).
#
# Steps: 1 preflight  2 clean tree  3 approval  4 read outputs  5 image exists
#        6 register revision  7 update service  8 wait stable  9 verify revision  10 record
#
# Approval guard (non-interactive): the previous SHA is given twice, as
#   --previous-sha <40-hex SHA from the release record>
#   --i-am-the-human-architect-and-approve-rollback <the same SHA>
# (or SC_OPS_APPROVE_ROLLBACK_SHA). They must match exactly. This proves the
# value was typed twice, not who typed it; the human gate is the ask list for
# ./scripts/ and the script registry (S6-10).
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   SC_OPS_AWS_REGION       default us-east-2
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable holding the AWS profile
#                           (default AWS_PROFILE); the value is never printed
#   SC_OPS_TF_DIR           default <repo>/infra/terraform/environments/course
#                           (read with `terraform output` only)
#   SC_OPS_RELEASE_DIR      default <repo>/target/releases; must resolve under
#                           <repo>/target/ (checked in step 1, before anything
#                           changes; Phase 13, F9)
#   TF_VAR_allowed_account_ids    REQUIRED: the caller account must be in it
#
# Rollback record (step 10, target/releases/rollback-<UTC>-<sha>.txt): the
# SHAs rolled back to and from, image (repository:tag), image_digest (the ECR
# digest sha256:<64 hex> of the rollback tag, read in step 5; Phase 13 repair
# round 1, T1-M2; UNOBSERVED, no cloud call has run), revisions, Region,
# counts. No ARN or account ID.
#
# Deployment role (Phase 13, F10): the `--include TAGS` read in step 6 needs
# ecs:ListTagsForResource (UNVERIFIED AWS behaviour); the optional deployment
# role grants it on this environment's services task-definition family only.
#
# Exit codes: 0 rolled back and verified; 1 unexpected command failure (the
# command's own code is printed); 2 refused; 4 deployed revision does not match.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="rollback.sh"
readonly SC_TOTAL=10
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
  # Exit code 1 always (header contract, P8-08); the command's own code is printed.
  local rc="$1" line="$2" cmd="$3"
  trap - ERR
  printf 'SCHOLARCHAIN STEP %s/%s %s FAIL (%s): command at line %s exited %s: %s\n' \
    "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT" "$line" "$rc" "$cmd" >&2
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=1 (command exit %s)\n' "$SC_SCRIPT" "$rc" >&2
  exit 1
}
trap 'sc_on_err "$?" "$LINENO" "$BASH_COMMAND"' ERR

# Phase 13 repair round 1 (T1-M3, human decision D1): the shared AWS CLI and
# Terraform bounds (connect 10 s, read 30 s, reads at most 3 attempts, every
# other call, including register-task-definition and update-service, 1
# attempt; AWS behaviour UNVERIFIED offline). Every `aws` call below goes
# through its aws() function. NOT bounded: the ECS waiter as a whole.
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
  # the 12 digits, so hex SHAs and sha256 values are never touched.
  sed "${SC_SED_OPTS[@]}" \
    -e 's/(arn:aws[a-z-]*:[a-z0-9-]*:[a-z0-9-]*:)[0-9]{12}/\1<account>/g' \
    -e 's/(amazonaws\.com\/)[0-9]{12}(\/)/\1<account>\2/g' \
    -e 's/(^|[^0-9A-Za-z])[0-9]{12}(\.dkr\.ecr\.)/\1<account>\2/g' \
    -e 's/([Aa]ccount[^0-9A-Za-z]{1,12})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\2/g' \
    -e 's/(([Aa]ccount|[Oo]wner|[Rr]egistry)_?[Ii][Dd][^0-9A-Za-z]{1,6})[0-9]{12}([^0-9A-Za-z]|$)/\1<account>\3/g' \
    -e "s/([\"'])[0-9]{12}([\"'])/\1<account>\2/g"
}
# Everything this script prints goes through the mask.
exec > >(sc_mask_account) 2> >(sc_mask_account >&2)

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

sc_is_sha() {
  case "$1" in
    *[!0-9a-f]*) return 1 ;;
  esac
  [ "${#1}" -eq 40 ]
}

# --------------------------------------------------------------- arguments
SC_PREVIOUS_SHA=""
SC_APPROVAL="${SC_OPS_APPROVE_ROLLBACK_SHA:-}"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --previous-sha) [ "$#" -ge 2 ] || sc_fail "--previous-sha needs a value" 2; SC_PREVIOUS_SHA="$2"; shift 2 ;;
    --i-am-the-human-architect-and-approve-rollback)
      [ "$#" -ge 2 ] || sc_fail "the approval flag needs the previous SHA" 2
      SC_APPROVAL="$2"
      shift 2
      ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
[ -n "$SC_PREVIOUS_SHA" ] || sc_fail "--previous-sha <recorded previous release SHA> is required" 2
sc_is_sha "$SC_PREVIOUS_SHA" || sc_fail "--previous-sha must be a full 40-character lowercase Git SHA (never latest)" 2
[ "$SC_APPROVAL" = "$SC_PREVIOUS_SHA" ] || sc_fail "no matching approval: pass --i-am-the-human-architect-and-approve-rollback ${SC_PREVIOUS_SHA}" 2

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
# Repair round 3 (R1-N2): `type -P` finds an executable FILE on PATH only.
# `command -v aws` always succeeds once scripts/lib/aws-bounds.sh has defined
# the aws() function, so it could never refuse a missing AWS CLI.
for tool in git terraform jq aws; do
  type -P "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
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
# Phase 13 (F9): the record directory is pinned under target/ and checked
# here, before any change.
SC_RELEASE_DIR="${SC_OPS_RELEASE_DIR:-${SC_REPO_ROOT}/target/releases}"
case "$SC_RELEASE_DIR" in
  /*) ;;
  *) SC_RELEASE_DIR="$(pwd -P)/${SC_RELEASE_DIR}" ;;
esac
case "/${SC_RELEASE_DIR}/" in
  */../* | */./*) sc_fail "SC_OPS_RELEASE_DIR must not contain . or .. path segments" 2 ;;
esac
case "${SC_RELEASE_DIR}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_RELEASE_DIR must be under ${SC_REPO_ROOT}/target/" 2 ;;
esac
# Finding T1-i1: the nearest existing ancestor is resolved and checked before
# mkdir -p, so no directory is created through a symbolic link outside target/.
SC_ANCESTOR="$SC_RELEASE_DIR"
while [ ! -d "$SC_ANCESTOR" ]; do SC_ANCESTOR="$(dirname "$SC_ANCESTOR")"; done
SC_ANCESTOR="$(cd "$SC_ANCESTOR" && pwd -P)"
case "${SC_ANCESTOR}/" in
  "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_RELEASE_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
mkdir -p "$SC_RELEASE_DIR"
SC_RELEASE_DIR="$(cd "$SC_RELEASE_DIR" && pwd -P)"
case "${SC_RELEASE_DIR}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_RELEASE_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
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
sc_aws_bounds_print
sc_check_account
printf 'region: %s\nrollback target sha: %s\n' "$SC_REGION" "$SC_PREVIOUS_SHA"
sc_ok

# -------------------------------------------------------------- 2 clean tree
sc_step 2 clean-tree
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  printf '%s\n' "$SC_DIRTY" >&2
  sc_fail "source tree is dirty (git status --porcelain above); refusing to roll back" 2
fi
sc_ok

# ----------------------------------------------------------------- 3 approval
sc_step 3 approval
if git -C "$SC_REPO_ROOT" cat-file -e "${SC_PREVIOUS_SHA}^{commit}" 2>/dev/null; then
  printf 'previous sha is a commit in this repository\n'
else
  sc_fail "previous sha ${SC_PREVIOUS_SHA} is not a commit in this repository" 2
fi
printf 'approval: the rollback SHA was given twice and matches\n'
sc_ok

# ------------------------------------------------------------- 4 read outputs
sc_step 4 read-outputs
SC_COMPUTE="$(terraform -chdir="$SC_TF_DIR" output -json compute)"
SC_ECR_URL="$(printf '%s' "$SC_COMPUTE" | jq -r '.ecr_repository_url // empty')"
SC_CLUSTER="$(printf '%s' "$SC_COMPUTE" | jq -r '.ecs_cluster // empty')"
SC_SERVICE="$(printf '%s' "$SC_COMPUTE" | jq -r '.service // empty')"
for v in SC_ECR_URL SC_CLUSTER SC_SERVICE; do
  [ -n "${!v}" ] || sc_fail "Terraform output compute is missing a value for ${v}" 2
done
SC_REPO_NAME="${SC_ECR_URL#*/}"
printf 'repository: %s\ncluster: %s\nservice: %s\n' "$SC_REPO_NAME" "$SC_CLUSTER" "$SC_SERVICE"
sc_ok

# ------------------------------------------------------------- 5 image exists
sc_step 5 image-exists
# Finding T1-M2: the ECR digest of the rollback image is captured and written
# to the rollback record (image_digest=). UNOBSERVED: no cloud call has run.
SC_IMAGE_DIGEST=""
if SC_IMAGE_DIGEST="$(trap - ERR; aws ecr describe-images --repository-name "$SC_REPO_NAME" --image-ids "imageTag=${SC_PREVIOUS_SHA}" \
  --query 'imageDetails[0].imageDigest' --output text)"; then
  printf 'image %s:%s is in ECR\n' "$SC_REPO_NAME" "$SC_PREVIOUS_SHA"
else
  sc_fail "image ${SC_REPO_NAME}:${SC_PREVIOUS_SHA} is not in ECR (expired by the lifecycle policy?); no rollback target" 2
fi
case "$SC_IMAGE_DIGEST" in
  sha256:*) ;;
  *) sc_fail "ECR returned no image digest for ${SC_REPO_NAME}:${SC_PREVIOUS_SHA} (got '${SC_IMAGE_DIGEST}')" 2 ;;
esac
SC_DIGEST_HEX="${SC_IMAGE_DIGEST#sha256:}"
case "$SC_DIGEST_HEX" in
  *[!0-9a-f]*) sc_fail "the image digest is not sha256:<lowercase hex>" 2 ;;
esac
[ "${#SC_DIGEST_HEX}" -eq 64 ] || sc_fail "the image digest is not sha256:<64 hex characters>" 2
printf 'image digest: %s\n' "$SC_IMAGE_DIGEST"
sc_ok

# -------------------------------------------------------- 6 register revision
sc_step 6 register-revision
SC_CURRENT_TD_ARN="$(aws ecs describe-services --cluster "$SC_CLUSTER" --services "$SC_SERVICE" \
  --query 'services[0].taskDefinition' --output text)"
if [ -z "$SC_CURRENT_TD_ARN" ] || [ "$SC_CURRENT_TD_ARN" = "None" ]; then
  sc_fail "service ${SC_SERVICE} not found in cluster ${SC_CLUSTER}" 2
fi
SC_CURRENT_TD="$(aws ecs describe-task-definition --task-definition "$SC_CURRENT_TD_ARN" --include TAGS --output json)"
SC_CURRENT_IMAGE="$(printf '%s' "$SC_CURRENT_TD" | jq -r '.taskDefinition.containerDefinitions[] | select(.name == "services") | .image')"
SC_CURRENT_SHA="${SC_CURRENT_IMAGE##*:}"
printf 'current revision: %s (image tag %s)\n' "${SC_CURRENT_TD_ARN##*/}" "$SC_CURRENT_SHA"
if [ "$SC_CURRENT_SHA" = "$SC_PREVIOUS_SHA" ]; then
  sc_fail "the service already runs ${SC_PREVIOUS_SHA}; nothing to roll back" 2
fi
# The current definition with only the image changed: environment, secrets
# (ARNs only), roles and size stay as they are now.
SC_NEW_INPUT="$(printf '%s' "$SC_CURRENT_TD" | jq -c --arg img "${SC_ECR_URL}:${SC_PREVIOUS_SHA}" '
  .tags as $tags
  | .taskDefinition
  | {family, taskRoleArn, executionRoleArn, networkMode, requiresCompatibilities, cpu, memory, runtimePlatform,
     volumes, placementConstraints, ephemeralStorage, tags: $tags,
     containerDefinitions: [.containerDefinitions[] | if .name == "services" then .image = $img else . end]}
  | with_entries(select(.value != null and .value != []))')"
SC_NEW_TD_ARN="$(aws ecs register-task-definition --cli-input-json "$SC_NEW_INPUT" \
  --query 'taskDefinition.taskDefinitionArn' --output text)"
printf 'registered revision: %s\n' "${SC_NEW_TD_ARN##*/}"
sc_ok

# ---------------------------------------------------------- 7 update service
sc_step 7 update-service
aws ecs update-service --cluster "$SC_CLUSTER" --service "$SC_SERVICE" \
  --task-definition "$SC_NEW_TD_ARN" --query 'service.serviceName' --output text
sc_ok

# ------------------------------------------------------------- 8 wait stable
sc_step 8 wait-stable
aws ecs wait services-stable --cluster "$SC_CLUSTER" --services "$SC_SERVICE"
sc_ok

# ---------------------------------------------------------- 9 verify revision
sc_step 9 verify-revision
SC_LIVE="$(aws ecs describe-services --cluster "$SC_CLUSTER" --services "$SC_SERVICE" --query 'services[0]' --output json)"
SC_LIVE_TD="$(printf '%s' "$SC_LIVE" | jq -r '.taskDefinition')"
SC_PRIMARY_TD="$(printf '%s' "$SC_LIVE" | jq -r '[.deployments[] | select(.status == "PRIMARY")][0].taskDefinition')"
SC_DESIRED="$(printf '%s' "$SC_LIVE" | jq -r '.desiredCount')"
SC_RUNNING="$(printf '%s' "$SC_LIVE" | jq -r '.runningCount')"
SC_LIVE_IMAGE="$(aws ecs describe-task-definition --task-definition "$SC_LIVE_TD" --query "taskDefinition.containerDefinitions[?name=='services'].image | [0]" --output text)"
SC_LIVE_TAG="${SC_LIVE_IMAGE##*:}"
printf 'service revision: %s; primary deployment: %s; image tag: %s; desired %s, running %s\n' \
  "${SC_LIVE_TD##*/}" "${SC_PRIMARY_TD##*/}" "$SC_LIVE_TAG" "$SC_DESIRED" "$SC_RUNNING"
[ "$SC_LIVE_TD" = "$SC_NEW_TD_ARN" ] || sc_fail "service runs revision ${SC_LIVE_TD##*/}, expected ${SC_NEW_TD_ARN##*/}" 4
[ "$SC_PRIMARY_TD" = "$SC_NEW_TD_ARN" ] || sc_fail "primary deployment is ${SC_PRIMARY_TD##*/}, expected ${SC_NEW_TD_ARN##*/}" 4
[ "$SC_LIVE_TAG" = "$SC_PREVIOUS_SHA" ] || sc_fail "deployed image tag ${SC_LIVE_TAG} is not the rollback SHA ${SC_PREVIOUS_SHA}" 4
[ "$SC_RUNNING" = "$SC_DESIRED" ] || sc_fail "running count ${SC_RUNNING} differs from desired ${SC_DESIRED}" 4
printf 'NOTE: no load balancer or ingress exists and the task has no export or configuration file; no HTTP check is possible or claimed.\n'
sc_ok

# ----------------------------------------------------------------- 10 record
sc_step 10 rollback-record
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_RECORD="${SC_RELEASE_DIR}/rollback-${SC_STAMP}-${SC_PREVIOUS_SHA}.txt"
{
  printf 'rolled_back_utc=%s\n' "$SC_STAMP"
  printf 'rolled_back_to_sha=%s\n' "$SC_PREVIOUS_SHA"
  printf 'rolled_back_from_sha=%s\n' "$SC_CURRENT_SHA"
  printf 'image=%s:%s\n' "$SC_REPO_NAME" "$SC_PREVIOUS_SHA"
  printf 'image_digest=%s\n' "$SC_IMAGE_DIGEST"
  printf 'image_digest_source=ecr describe-images for the tag, step 5\n'
  printf 'revision=%s\n' "${SC_NEW_TD_ARN##*/}"
  printf 'previous_revision=%s\n' "${SC_CURRENT_TD_ARN##*/}"
  printf 'region=%s\n' "$SC_REGION"
  printf 'desired_count=%s\nrunning_count=%s\n' "$SC_DESIRED" "$SC_RUNNING"
  printf 'data_operations=none\n'
  printf 'http_check=NOT RUN (no ingress; see smoke-test.sh)\n'
} >"$SC_RECORD"
printf 'rollback record: %s\n' "$SC_RECORD"
sc_ok
printf 'SCHOLARCHAIN RESULT %s OK exit=0 sha=%s\n' "$SC_SCRIPT" "$SC_PREVIOUS_SHA"
