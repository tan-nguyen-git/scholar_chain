#!/usr/bin/env bash
# ScholarChain deploy.sh: hand a human-approved saved plan to the human, then
# release the services image tagged by the full Git SHA and verify the
# deployed revision.
#
# Owner: infra-engineer (stage S14). Executed by deploy-engineer (stage S16)
# only after it is registered (docs/agents.md section 8: registry EMPTY, so
# this script is AUTHORED, NOT APPROVED).
#
# THIS SCRIPT NEVER RUNS terraform apply OR terraform destroy. They are denied
# to every agent (docs/agents.md sections 7 and 13; section 14: "Scripts must
# not contain apply"), and deploy-engineer, an agent, executes this script.
# The infra stage verifies the human's approval of one saved plan file and
# PRINTS the exact command for the human architect to run outside any agent
# session (human decision D7: the printed command text stays; it is never
# executed). The release stage touches only ECR and the ECS service.
#
# Stages
#   --stage infra    1 preflight  2 clean tree  3 plan approval  4 plan safety
#                    5 handoff (prints the human's apply command; exits 0)
#   --stage release  1 preflight  2 clean tree  3 plan approval  4 plan safety
#                    5 read outputs  6 build image  7 push image  8 resolve revision
#                    9 update service  10 wait stable  11 verify revision  12 record
#
# Release source (repair 1, S6-01): the service is pointed at the task
# definition revision TERRAFORM registered from the approved plan (output
# compute.task_definition_arn, an ARN only, never printed). Its image tag must
# equal HEAD, so every Terraform-side change (environment, secrets, cpu,
# memory, roles, runtime platform) reaches the service. This script registers
# no revision of its own.
#
# Approval guard (both stages, non-interactive): the human names the saved
# plan file AND passes its sha256 as the value of
#   --i-am-the-human-architect-and-approve-plan <sha256 of the plan file>
# or in the variable SC_OPS_APPROVE_PLAN_SHA256. Without an exact match the
# script refuses. The plan must have been made by scripts/plan.sh for the
# current HEAD (the <plan>.meta git_sha and the plan's services_image_tag
# must both equal HEAD). The token proves the file, not the person; the
# human gate is the ask list for ./scripts/ and the script registry.
#
# Plan safety: the same classifier as plan.sh (scripts/lib/plan-classify.jq).
# A stateful delete or replacement is refused unless plan.sh recorded the
# matching approval in <plan>.meta (approved_neptune_teardown,
# approved_vector_rebuild). The .meta file is a local file and is not itself
# signed (accepted residual: the plan sha256 is still checked).
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   SC_OPS_AWS_REGION       default us-east-2
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable holding the AWS profile
#                           (default AWS_PROFILE); the value is never printed
#   SC_OPS_TF_DIR           default <repo>/infra/terraform/environments/course
#   SC_OPS_LOCAL_IMAGE      local image; with a build only scholarchain-services:local
#                           (the name `sbt dockerLocal` writes) is accepted;
#                           with --skip-build any name whose revision label is HEAD
#   SC_OPS_RELEASE_DIR      release records, default <repo>/target/releases; must
#                           resolve under <repo>/target/ (checked in step 1,
#                           before anything changes; Phase 13, F9)
#
# Release record (step 12, target/releases/release-<UTC>-<sha>.txt): git_sha,
# image (repository:tag), image_digest (the ECR digest sha256:<64 hex> of that
# tag, read with ecr describe-images in step 7 on both the push and the
# already-in-ECR branch; Phase 13 repair round 1, T1-M2; UNOBSERVED, no cloud
# call has run), revision, previous revision and release SHA, plan file and
# sha256, Region, counts. No ARN or account ID.
#
# Bounds (scripts/lib/aws-bounds.sh, T1-M3): every aws call has a 10 s
# connect and 30 s read timeout per attempt; reads (describe, list, get,
# wait) at most 3 attempts, update-service 1 attempt. NOT bounded: the ECS
# waiter as a whole (its own limit), docker login and push, the sbt build.
# AWS behaviour UNVERIFIED offline.
#   TF_VAR_allowed_account_ids    REQUIRED: the caller account must be in it
#
# Usage
#   scripts/deploy.sh --stage infra   --plan-file <path> --i-am-the-human-architect-and-approve-plan <sha256>
#   scripts/deploy.sh --stage release --plan-file <path> --i-am-the-human-architect-and-approve-plan <sha256> [--skip-build]
# --skip-build is refused unless the local image carries the label
# org.opencontainers.image.revision equal to HEAD (repair 1, S6-03).
# packaging/Dockerfile sets that label from the build argument
# SOURCE_REVISION, which `sbt dockerLocal` fills with HEAD for a clean tree,
# `<sha>-dirty` for a tree with uncommitted or untracked changes, and
# `unknown` without git (Phase 13 step a2), so an image built from a dirty
# tree, or of unknown origin, is refused here. Without --skip-build the script builds with
# `sbt dockerLocal`, which always writes scholarchain-services:local (build.sbt),
# so any other SC_OPS_LOCAL_IMAGE is refused on that path (round 4, B-01):
# the image that is pushed is the one this run built.
# Relative --plan-file paths are made absolute right after argument parsing
# (round 4, B-08). SC_OPS_TF_DIR must resolve to this repository's course root
# (round 4, B-03).
#
# Order for a running task (P4-F8): the human stores the three secret values
# first, then raises services_desired_count; a task started before that is
# expected to fail at start (UNVERIFIED ECS behaviour).
#
# Account IDs: ARNs and the ECR registry host contain the account ID, so they
# are never printed; revisions are shown as family:revision and the image as
# repository-name:sha. All output passes through a filter that masks account
# IDs in account contexts only (ARNs, ECR hosts, account / owner / registry
# ID attributes, quoted 12-digit values), never Git SHAs or sha256.
#
# Exit codes: 0 done; 1 unexpected command failure (the command's own code is
# printed); 2 refused (arguments, approval, repository state, plan content);
# 4 deployed revision does not match.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="deploy.sh"
SC_TOTAL=12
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
# other call 1 attempt; AWS behaviour UNVERIFIED offline). Every `aws` call
# below goes through its aws() function.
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

# --------------------------------------------------------------- arguments
SC_STAGE=""
SC_PLAN_FILE=""
SC_APPROVAL="${SC_OPS_APPROVE_PLAN_SHA256:-}"
SC_SKIP_BUILD="false"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --stage) [ "$#" -ge 2 ] || sc_fail "--stage needs a value" 2; SC_STAGE="$2"; shift 2 ;;
    --plan-file) [ "$#" -ge 2 ] || sc_fail "--plan-file needs a value" 2; SC_PLAN_FILE="$2"; shift 2 ;;
    --i-am-the-human-architect-and-approve-plan)
      [ "$#" -ge 2 ] || sc_fail "the approval flag needs the plan sha256" 2
      SC_APPROVAL="$2"
      shift 2
      ;;
    --skip-build) SC_SKIP_BUILD="true"; shift ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
case "$SC_STAGE" in
  infra) SC_TOTAL=5 ;;
  release) SC_TOTAL=12 ;;
  *) sc_fail "--stage infra|release is required" 2 ;;
esac
[ -n "$SC_PLAN_FILE" ] || sc_fail "--plan-file is required (a saved plan written by scripts/plan.sh)" 2
# Absolute path (round 4, B-08): terraform -chdir resolves relative paths against the root.
case "$SC_PLAN_FILE" in
  /*) ;;
  *) SC_PLAN_FILE="$(pwd -P)/${SC_PLAN_FILE}" ;;
esac
[ -n "$SC_APPROVAL" ] || sc_fail "no approval: pass --i-am-the-human-architect-and-approve-plan <sha256 of the plan file>" 2

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
SC_TOOLS="git terraform jq aws"
if [ "$SC_STAGE" = "release" ]; then
  SC_TOOLS="$SC_TOOLS docker"
  [ "$SC_SKIP_BUILD" = "true" ] || SC_TOOLS="$SC_TOOLS sbt"
fi
# Repair round 3 (R1-N2): `type -P` finds an executable FILE on PATH only.
# `command -v aws` always succeeds once scripts/lib/aws-bounds.sh has defined
# the aws() function, so it could never refuse a missing AWS CLI.
for tool in $SC_TOOLS; do
  type -P "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
command -v shasum >/dev/null 2>&1 || command -v sha256sum >/dev/null 2>&1 || sc_fail "neither shasum nor sha256sum found" 2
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
# Phase 13 (F9): the release record directory is pinned under target/ and
# checked here, before any change (round 4 left it unpinned).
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
SC_CLASSIFY="${SC_REPO_ROOT}/scripts/lib/plan-classify.jq"
[ -f "$SC_CLASSIFY" ] || sc_fail "plan classifier not found: scripts/lib/plan-classify.jq" 2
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
printf 'stage: %s\nregion: %s\n' "$SC_STAGE" "$SC_REGION"
sc_ok

# -------------------------------------------------------------- 2 clean tree
sc_step 2 clean-tree
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  printf '%s\n' "$SC_DIRTY" >&2
  sc_fail "source tree is dirty (git status --porcelain above); refusing to deploy" 2
fi
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
case "$SC_GIT_SHA" in
  *[!0-9a-f]*) sc_fail "HEAD is not a lowercase hex SHA" 2 ;;
esac
[ "${#SC_GIT_SHA}" -eq 40 ] || sc_fail "HEAD SHA is not 40 characters" 2
printf 'git sha: %s\n' "$SC_GIT_SHA"
sc_ok

# ------------------------------------------------------------ 3 plan approval
sc_step 3 plan-approval
[ -f "$SC_PLAN_FILE" ] || sc_fail "plan file not found: $SC_PLAN_FILE" 2
[ -f "${SC_PLAN_FILE}.meta" ] || sc_fail "plan metadata not found: ${SC_PLAN_FILE}.meta (plan.sh writes it only for a plan it did not refuse)" 2
SC_PLAN_SHA256="$(sc_sha256 "$SC_PLAN_FILE")"
if [ "$SC_APPROVAL" != "$SC_PLAN_SHA256" ]; then
  sc_fail "approval sha256 does not match the plan file (actual ${SC_PLAN_SHA256}); the human must approve this exact file" 2
fi
sc_meta() { grep "^$1=" "${SC_PLAN_FILE}.meta" | cut -d '=' -f 2- || true; }
SC_META_SHA256="$(sc_meta plan_sha256)"
SC_META_GIT="$(sc_meta git_sha)"
SC_META_REGION="$(sc_meta region)"
SC_META_NEPTUNE="$(sc_meta approved_neptune_teardown)"
SC_META_VECTOR="$(sc_meta approved_vector_rebuild)"
[ "$SC_META_SHA256" = "$SC_PLAN_SHA256" ] || sc_fail "plan file changed after plan.sh wrote it (metadata sha256 differs)" 2
[ "$SC_META_GIT" = "$SC_GIT_SHA" ] || sc_fail "plan was made for commit ${SC_META_GIT}, HEAD is ${SC_GIT_SHA}; make a new plan" 2
[ "$SC_META_REGION" = "$SC_REGION" ] || sc_fail "plan Region ${SC_META_REGION} differs from SC_OPS_AWS_REGION ${SC_REGION}" 2
printf 'approved plan: %s (sha256 %s, commit %s)\n' "$SC_PLAN_FILE" "$SC_PLAN_SHA256" "$SC_META_GIT"
[ -z "$SC_META_NEPTUNE" ] || printf 'plan.sh recorded approval: Neptune teardown of %s\n' "$SC_META_NEPTUNE"
[ -z "$SC_META_VECTOR" ] || printf 'plan.sh recorded approval: vector rebuild in %s\n' "$SC_META_VECTOR"
sc_ok

# -------------------------------------------------------------- 4 plan safety
sc_step 4 plan-safety
# Plan JSON is kept in memory only; never written to disk or printed.
SC_PLAN_JSON="$(terraform -chdir="$SC_TF_DIR" show -json "$SC_PLAN_FILE")"
SC_PLAN_IMAGE_TAG="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.services_image_tag.value // ""')"
SC_PLAN_CLEANUP="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.cleanup_mode.value // false')"
SC_SAFETY="$(printf '%s' "$SC_PLAN_JSON" | jq -r -f "$SC_CLASSIFY" \
  --arg mode summary --arg neptune_token "$SC_META_NEPTUNE" --arg vector_token "$SC_META_VECTOR")"
printf '%s\n' "$SC_SAFETY" | grep -E '^(COUNTS|STATEFUL-|NEPTUNE-DELETION-PROTECTED|PROTECTION-REMOVED|REFUSE-COUNT)' || true
SC_REFUSE_COUNT="$(printf '%s\n' "$SC_SAFETY" | sed -n 's/^REFUSE-COUNT //p')"
[ "$SC_PLAN_IMAGE_TAG" = "$SC_GIT_SHA" ] || sc_fail "plan services_image_tag is '${SC_PLAN_IMAGE_TAG}', not HEAD ${SC_GIT_SHA}" 2
[ "$SC_PLAN_CLEANUP" = "false" ] || sc_fail "plan has cleanup_mode=true; cleanup goes through scripts/cleanup.sh, not deploy" 2
[ "${SC_REFUSE_COUNT:-1}" = "0" ] || sc_fail "plan destroys or replaces ${SC_REFUSE_COUNT} stateful resource(s) without an approval recorded by plan.sh; refused (data destruction is a human decision)" 2
printf 'plan image tag equals HEAD; cleanup_mode=false; no unapproved stateful delete\n'
sc_ok

if [ "$SC_STAGE" = "infra" ]; then
  # ------------------------------------------------------------ 5 handoff
  sc_step 5 human-apply-handoff
  printf 'This script does not apply. The HUMAN ARCHITECT runs, outside any agent session:\n'
  printf '  terraform -chdir=%s apply -input=false %s\n' "$SC_TF_DIR" "$SC_PLAN_FILE"
  printf 'After every apply, back up the local state (infra/terraform/README.md, section "State: local, backup after every apply, sticky names"; human decision D5).\n'
  printf 'Then run: scripts/deploy.sh --stage release --plan-file %s --i-am-the-human-architect-and-approve-plan %s\n' "$SC_PLAN_FILE" "$SC_PLAN_SHA256"
  sc_ok
  printf 'SCHOLARCHAIN RESULT %s OK exit=0 stage=infra (handoff only, nothing applied)\n' "$SC_SCRIPT"
  exit 0
fi

# ------------------------------------------------------------ 5 read outputs
sc_step 5 read-outputs
# Outputs hold ARNs and URLs with the account ID: kept in variables, never printed.
SC_COMPUTE="$(terraform -chdir="$SC_TF_DIR" output -json compute)"
SC_ECR_URL="$(printf '%s' "$SC_COMPUTE" | jq -r '.ecr_repository_url // empty')"
SC_CLUSTER="$(printf '%s' "$SC_COMPUTE" | jq -r '.ecs_cluster // empty')"
SC_SERVICE="$(printf '%s' "$SC_COMPUTE" | jq -r '.service // empty')"
SC_FAMILY="$(printf '%s' "$SC_COMPUTE" | jq -r '.task_definition_family // empty')"
SC_TF_TD_ARN="$(printf '%s' "$SC_COMPUTE" | jq -r '.task_definition_arn // empty')"
SC_ARCH="$(printf '%s' "$SC_COMPUTE" | jq -r '.sizing.cpu_architecture // empty')"
for v in SC_ECR_URL SC_CLUSTER SC_SERVICE SC_FAMILY SC_TF_TD_ARN SC_ARCH; do
  [ -n "${!v}" ] || sc_fail "Terraform output compute is missing a value for ${v}; has the human applied the plan?" 2
done
SC_REPO_NAME="${SC_ECR_URL#*/}"
SC_REGISTRY="${SC_ECR_URL%%/*}"
printf 'repository: %s\ncluster: %s\nservice: %s\nfamily: %s\nterraform revision: %s\narchitecture: %s\n' \
  "$SC_REPO_NAME" "$SC_CLUSTER" "$SC_SERVICE" "$SC_FAMILY" "${SC_TF_TD_ARN##*/}" "$SC_ARCH"
sc_ok

# ------------------------------------------------------------- 6 build image
sc_step 6 build-image
SC_BUILT_IMAGE="scholarchain-services:local"
SC_LOCAL_IMAGE="${SC_OPS_LOCAL_IMAGE:-$SC_BUILT_IMAGE}"
if [ "$SC_SKIP_BUILD" = "true" ]; then
  # Repair 1 (S6-03): an IMMUTABLE tag cannot be replaced, so an image of
  # unknown origin is refused rather than pushed under HEAD.
  SC_LABEL="$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$SC_LOCAL_IMAGE" 2>/dev/null || true)"
  [ "$SC_LABEL" = "$SC_GIT_SHA" ] ||
    sc_fail "--skip-build refused: image ${SC_LOCAL_IMAGE} has revision label '${SC_LABEL}', not HEAD ${SC_GIT_SHA} (a build from a dirty tree is labelled <sha>-dirty, one without git unknown; rebuild from the clean committed tree, or drop --skip-build)" 2
  printf 'local image revision label equals HEAD\n'
else
  # Round 4 (B-01): the build writes only $SC_BUILT_IMAGE; pushing any other
  # local image would push something this run did not build, under the
  # IMMUTABLE HEAD tag, with no revision check.
  [ "$SC_LOCAL_IMAGE" = "$SC_BUILT_IMAGE" ] ||
    sc_fail "SC_OPS_LOCAL_IMAGE is ${SC_LOCAL_IMAGE}; a build run pushes only the image it builds (${SC_BUILT_IMAGE}). Unset it, or use --skip-build with an image whose revision label is HEAD" 2
  # shellcheck disable=SC2009 # docs/agents.md section 16 rule 2 prescribes this ps|grep check, not pgrep -f
  # No grep -q (repair 2, N-C2): under pipefail an early grep exit can SIGPIPE ps.
  if ps -axo pid,command | grep '[j]ava.*sbt' >/dev/null; then
    sc_fail "another sbt JVM is running; one sbt at a time (docs/agents.md section 16 rule 2)" 2
  fi
  (cd "$SC_REPO_ROOT" && sbt --batch dockerLocal)
fi
docker image inspect "$SC_LOCAL_IMAGE" >/dev/null
SC_IMAGE_ARCH="$(docker image inspect --format '{{.Architecture}}' "$SC_LOCAL_IMAGE")"
case "${SC_ARCH}:${SC_IMAGE_ARCH}" in
  ARM64:arm64 | X86_64:amd64) printf 'image architecture %s matches the task (%s)\n' "$SC_IMAGE_ARCH" "$SC_ARCH" ;;
  *) sc_fail "local image architecture ${SC_IMAGE_ARCH} does not match the task architecture ${SC_ARCH}" 2 ;;
esac
sc_ok

# -------------------------------------------------------------- 7 push image
sc_step 7 push-image
SC_TAG="$SC_GIT_SHA"
[ "$SC_TAG" != "latest" ] || sc_fail "refusing the tag latest" 2
# Finding T1-M2: the ECR image digest (sha256:<64 hex>, a content hash, no
# account ID) is captured on BOTH branches and written to the release record
# (image_digest=). UNOBSERVED: no push or describe-images call has run.
SC_IMAGE_DIGEST=""
if SC_IMAGE_DIGEST="$(trap - ERR; aws ecr describe-images --repository-name "$SC_REPO_NAME" --image-ids "imageTag=${SC_TAG}" \
  --query 'imageDetails[0].imageDigest' --output text 2>/dev/null)"; then
  printf 'image %s:%s already in ECR (immutable tag); not pushed again\n' "$SC_REPO_NAME" "$SC_TAG"
else
  SC_IMAGE_DIGEST=""
  aws ecr get-login-password | docker login --username AWS --password-stdin "$SC_REGISTRY" 2>&1 | sc_mask_account
  docker tag "$SC_LOCAL_IMAGE" "${SC_ECR_URL}:${SC_TAG}"
  docker push "${SC_ECR_URL}:${SC_TAG}" 2>&1 | sc_mask_account
  SC_IMAGE_DIGEST="$(aws ecr describe-images --repository-name "$SC_REPO_NAME" --image-ids "imageTag=${SC_TAG}" \
    --query 'imageDetails[0].imageDigest' --output text)"
fi
case "$SC_IMAGE_DIGEST" in
  sha256:*) ;;
  *) sc_fail "ECR returned no image digest for ${SC_REPO_NAME}:${SC_TAG} (got '${SC_IMAGE_DIGEST}'); the release cannot be recorded" 1 ;;
esac
SC_DIGEST_HEX="${SC_IMAGE_DIGEST#sha256:}"
case "$SC_DIGEST_HEX" in
  *[!0-9a-f]*) sc_fail "the image digest is not sha256:<lowercase hex>" 1 ;;
esac
[ "${#SC_DIGEST_HEX}" -eq 64 ] || sc_fail "the image digest is not sha256:<64 hex characters>" 1
printf 'image digest: %s\n' "$SC_IMAGE_DIGEST"
sc_ok

# -------------------------------------------------------- 8 resolve revision
sc_step 8 resolve-revision
SC_CURRENT_TD_ARN="$(aws ecs describe-services --cluster "$SC_CLUSTER" --services "$SC_SERVICE" \
  --query 'services[0].taskDefinition' --output text)"
if [ -z "$SC_CURRENT_TD_ARN" ] || [ "$SC_CURRENT_TD_ARN" = "None" ]; then
  sc_fail "service ${SC_SERVICE} not found in cluster ${SC_CLUSTER}" 2
fi
SC_PREVIOUS_IMAGE="$(aws ecs describe-task-definition --task-definition "$SC_CURRENT_TD_ARN" \
  --query "taskDefinition.containerDefinitions[?name=='services'].image | [0]" --output text)"
SC_PREVIOUS_SHA="${SC_PREVIOUS_IMAGE##*:}"
if [ "$SC_PREVIOUS_SHA" = "$SC_GIT_SHA" ]; then
  # Round 4 (B-06): the service already runs HEAD (a retry), so HEAD is not a
  # rollback target. Take it from the newest earlier release record.
  SC_PRIOR_REC="$( (find "$SC_RELEASE_DIR" -maxdepth 1 -type f -name 'release-*.txt' -print 2>/dev/null || true) | sort | tail -n 1)"
  SC_PRIOR_SHA=""
  if [ -n "$SC_PRIOR_REC" ]; then
    SC_PRIOR_GIT="$(grep '^git_sha=' "$SC_PRIOR_REC" | cut -d '=' -f 2- || true)"
    SC_PRIOR_PREV="$(grep '^previous_release_sha=' "$SC_PRIOR_REC" | cut -d '=' -f 2- || true)"
    if [ "$SC_PRIOR_GIT" = "$SC_GIT_SHA" ]; then SC_PRIOR_SHA="$SC_PRIOR_PREV"; else SC_PRIOR_SHA="$SC_PRIOR_GIT"; fi
  fi
  case "$SC_PRIOR_SHA" in
    *[!0-9a-f]* | '') SC_PRIOR_SHA="" ;;
  esac
  if [ "${#SC_PRIOR_SHA}" -eq 40 ] && [ "$SC_PRIOR_SHA" != "$SC_GIT_SHA" ]; then
    SC_ROLLBACK_SHA="$SC_PRIOR_SHA"
    printf 'service already runs HEAD (retry); rollback target taken from the newest earlier release record: %s\n' "$SC_ROLLBACK_SHA"
  else
    SC_ROLLBACK_SHA="UNKNOWN"
    printf 'WARNING: the service already runs HEAD and no earlier release record names another release: the rollback target is UNKNOWN (not HEAD). Find the previous task definition revision before any rollback.\n' >&2
  fi
else
  SC_ROLLBACK_SHA="$SC_PREVIOUS_SHA"
fi
printf 'current revision: %s (image tag %s)\n' "${SC_CURRENT_TD_ARN##*/}" "$SC_PREVIOUS_SHA"
# The Terraform-managed revision (S6-01): no clone, no register.
SC_TF_TD="$(aws ecs describe-task-definition --task-definition "$SC_TF_TD_ARN" --output json)"
SC_TF_FAMILY="$(printf '%s' "$SC_TF_TD" | jq -r '.taskDefinition.family')"
SC_TF_STATUS="$(printf '%s' "$SC_TF_TD" | jq -r '.taskDefinition.status')"
SC_TF_IMAGE="$(printf '%s' "$SC_TF_TD" | jq -r '.taskDefinition.containerDefinitions[] | select(.name == "services") | .image')"
SC_TF_TAG="${SC_TF_IMAGE##*:}"
[ "$SC_TF_FAMILY" = "$SC_FAMILY" ] || sc_fail "Terraform revision family ${SC_TF_FAMILY} is not ${SC_FAMILY}" 2
[ "$SC_TF_STATUS" = "ACTIVE" ] || sc_fail "Terraform revision ${SC_TF_TD_ARN##*/} is ${SC_TF_STATUS}, not ACTIVE" 2
[ "$SC_TF_TAG" = "$SC_GIT_SHA" ] || sc_fail "Terraform revision ${SC_TF_TD_ARN##*/} runs image tag ${SC_TF_TAG}, not HEAD ${SC_GIT_SHA}; has the human applied the plan for this commit?" 2
SC_NEW_TD_ARN="$SC_TF_TD_ARN"
printf 'release revision (Terraform-managed): %s, image tag %s\n' "${SC_NEW_TD_ARN##*/}" "$SC_TF_TAG"
sc_ok

# ---------------------------------------------------------- 9 update service
sc_step 9 update-service
aws ecs update-service --cluster "$SC_CLUSTER" --service "$SC_SERVICE" \
  --task-definition "$SC_NEW_TD_ARN" --query 'service.serviceName' --output text
sc_ok

# ------------------------------------------------------------ 10 wait stable
sc_step 10 wait-stable
# The AWS CLI waiter polls DescribeServices and gives up after its own limit
# (about 10 minutes, UNVERIFIED); a timeout is a failure here.
aws ecs wait services-stable --cluster "$SC_CLUSTER" --services "$SC_SERVICE"
sc_ok

# --------------------------------------------------------- 11 verify revision
sc_step 11 verify-revision
SC_LIVE="$(aws ecs describe-services --cluster "$SC_CLUSTER" --services "$SC_SERVICE" --query 'services[0]' --output json)"
SC_LIVE_TD="$(printf '%s' "$SC_LIVE" | jq -r '.taskDefinition')"
SC_PRIMARY_TD="$(printf '%s' "$SC_LIVE" | jq -r '[.deployments[] | select(.status == "PRIMARY")][0].taskDefinition')"
SC_DESIRED="$(printf '%s' "$SC_LIVE" | jq -r '.desiredCount')"
SC_RUNNING="$(printf '%s' "$SC_LIVE" | jq -r '.runningCount')"
SC_LIVE_IMAGE="$(aws ecs describe-task-definition --task-definition "$SC_LIVE_TD" --query "taskDefinition.containerDefinitions[?name=='services'].image | [0]" --output text)"
SC_LIVE_TAG="${SC_LIVE_IMAGE##*:}"
printf 'service revision: %s; primary deployment: %s; image tag: %s; desired %s, running %s\n' \
  "${SC_LIVE_TD##*/}" "${SC_PRIMARY_TD##*/}" "$SC_LIVE_TAG" "$SC_DESIRED" "$SC_RUNNING"
[ "$SC_LIVE_TD" = "$SC_NEW_TD_ARN" ] || sc_fail "service runs revision ${SC_LIVE_TD##*/}, expected ${SC_NEW_TD_ARN##*/} (circuit breaker rollback?)" 4
[ "$SC_PRIMARY_TD" = "$SC_NEW_TD_ARN" ] || sc_fail "primary deployment is ${SC_PRIMARY_TD##*/}, expected ${SC_NEW_TD_ARN##*/}" 4
[ "$SC_LIVE_TAG" = "$SC_GIT_SHA" ] || sc_fail "deployed image tag ${SC_LIVE_TAG} is not the Git SHA ${SC_GIT_SHA}" 4
[ "$SC_RUNNING" = "$SC_DESIRED" ] || sc_fail "running count ${SC_RUNNING} differs from desired ${SC_DESIRED}" 4
if [ "$SC_DESIRED" = "0" ]; then
  printf 'NOTE: desired count is 0: the revision is set, but no task runs (services_desired_count).\n'
fi
printf 'NOTE: no load balancer or ingress exists and the task has no export or configuration file; no HTTP check is possible or claimed.\n'
sc_ok

# ------------------------------------------------------------------ 12 record
sc_step 12 release-record
mkdir -p "$SC_RELEASE_DIR"
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_RECORD="${SC_RELEASE_DIR}/release-${SC_STAMP}-${SC_GIT_SHA}.txt"
{
  printf 'released_utc=%s\n' "$SC_STAMP"
  printf 'git_sha=%s\n' "$SC_GIT_SHA"
  printf 'image=%s:%s\n' "$SC_REPO_NAME" "$SC_TAG"
  printf 'image_digest=%s\n' "$SC_IMAGE_DIGEST"
  printf 'image_digest_source=ecr describe-images for the tag, step 7\n'
  printf 'revision=%s\n' "${SC_NEW_TD_ARN##*/}"
  printf 'revision_source=terraform\n'
  printf 'previous_revision=%s\n' "${SC_CURRENT_TD_ARN##*/}"
  printf 'previous_release_sha=%s\n' "$SC_ROLLBACK_SHA"
  printf 'plan_file=%s\n' "$(basename "$SC_PLAN_FILE")"
  printf 'plan_sha256=%s\n' "$SC_PLAN_SHA256"
  printf 'region=%s\n' "$SC_REGION"
  printf 'desired_count=%s\nrunning_count=%s\n' "$SC_DESIRED" "$SC_RUNNING"
  printf 'http_check=NOT RUN (no ingress; see smoke-test.sh)\n'
} >"$SC_RECORD"
printf 'release record: %s\n' "$SC_RECORD"
printf 'image digest recorded: %s\n' "$SC_IMAGE_DIGEST"
printf 'PREVIOUS RELEASE SHA (rollback target): %s\n' "$SC_ROLLBACK_SHA"
sc_ok
printf 'SCHOLARCHAIN RESULT %s OK exit=0 stage=release sha=%s\n' "$SC_SCRIPT" "$SC_GIT_SHA"
