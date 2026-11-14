#!/usr/bin/env bash
# ScholarChain cleanup.sh: prepare the two-step cleanup of the ephemeral
# course environment, listing every affected resource BEFORE anything is
# deleted. Explicit human invocation only.
#
# Owner: infra-engineer (stage S14). Executed only after registration
# (docs/agents.md section 8: registry EMPTY, so AUTHORED, NOT APPROVED).
# Data destruction is a human decision (docs/agents.md section 7).
#
# THIS SCRIPT NEVER RUNS terraform apply OR terraform destroy, and makes no
# direct AWS deletion call. Both are denied to every agent (sections 7, 13,
# and section 14: "Scripts must not contain apply"). It produces two saved,
# reviewable plans and PRINTS the command the human architect runs outside
# any agent session (human decision D7: the printed text stays; it is never
# executed). Terraform acts only on the resources in the state of the root
# it runs in; this script refuses any root other than this repository's
# environments/course (repair 1, S6-05), so the state is this environment's.
#
# The cleanup_mode two-step (infra/terraform/README.md, "Cleanup mode"):
#   --step 1  plan with cleanup_mode=true. The plan may only UPDATE the
#             safeguard-carrying resources (S3 buckets, the vector bucket,
#             DynamoDB tables, the Neptune cluster, the ECR repository);
#             any other update, any creation and any deletion or replacement
#             is refused (repair 1, S3-8). The human reviews and applies it.
#   --step 2  requires cleanup_mode=true already applied (read from the
#             `data` output). Plans the destroy (terraform plan -destroy),
#             lists every resource it deletes, and hands the saved plan to the
#             human. Applying that saved plan performs the deletion.
#
# Steps: 1 preflight  2 confirmation  3 clean tree  4 list state  5 warnings
#        6 plan  7 plan check  8 handoff
#
# Confirmation (non-interactive):
#   --i-am-the-human-architect-and-approve-cleanup <environment name>
# (or SC_OPS_APPROVE_CLEANUP). Must equal the environment, which must be the
# ephemeral environment "course"; any other environment is refused.
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   SC_OPS_AWS_REGION       default us-east-2
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable holding the AWS profile
#                           (default AWS_PROFILE); the value is never printed
#   SC_OPS_ENVIRONMENT      default course (anything else is refused)
#   SC_OPS_TF_DIR           default and ONLY accepted value:
#                           <repo>/infra/terraform/environments/course
#   SC_OPS_TF_VAR_FILE      optional variable file OUTSIDE the repository
#                           (any *.tfvars, *.tfvars.json or *.auto.tfvars*
#                           file in the Terraform root other than
#                           course.example.tfvars is refused; repair 2, A-R4;
#                           names are matched case-insensitively in the
#                           pinned real directory; round 3, R2-1)
#   SC_OPS_PLAN_DIR         default <repo>/target/terraform-plans; made absolute, and
#                           inside the repository only under target/ (round 4, A3-2)
#   TF_VAR_services_image_tag     REQUIRED: the tag of the last apply, so the
#                                 plan does not also replace the task definition
#   TF_VAR_name_suffix, TF_VAR_budget_alert_emails,
#   TF_VAR_deployment_trusted_principal_arns, TF_VAR_allowed_account_ids
#                                 REQUIRED (or in the var file), as for plan.sh
#
# Exit codes: 0 plan saved and handed off; 1 unexpected command failure (the
# command's own code is printed); 2 refused; 3 terraform plan failed.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="cleanup.sh"
readonly SC_TOTAL=8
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

# Phase 13 repair round 1 (T1-M3, human decision D1): the shared bounds.
# This script makes no AWS CLI call; for Terraform: plan -lock-timeout=0s
# (fail at once on a held lock) and AWS_MAX_ATTEMPTS=3 exported for the AWS
# provider's refresh reads (that the provider reads it is UNVERIFIED). NOT
# bounded: the wall time of init, state list and the plan refresh.
SC_LIB_BOUNDS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/aws-bounds.sh"
[ -f "$SC_LIB_BOUNDS" ] || sc_fail "scripts/lib/aws-bounds.sh not found" 2
# shellcheck source=/dev/null
. "$SC_LIB_BOUNDS"

# Phase 13 (B-13): sed block-buffers into a pipe, so the plan output reached
# tee in chunks. `-u` (unbuffered) is accepted by the macOS sed (observed
# 2026-11-13, target/phase13-logs/r1-infra/probes.log) and by GNU sed
# (documented); it is used only when this probe shows the local sed accepts it.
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

# --------------------------------------------------------------- arguments
SC_CLEANUP_STEP=""
SC_CONFIRM="${SC_OPS_APPROVE_CLEANUP:-}"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --step) [ "$#" -ge 2 ] || sc_fail "--step needs a value" 2; SC_CLEANUP_STEP="$2"; shift 2 ;;
    --i-am-the-human-architect-and-approve-cleanup)
      [ "$#" -ge 2 ] || sc_fail "the confirmation flag needs the environment name" 2
      SC_CONFIRM="$2"
      shift 2
      ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
case "$SC_CLEANUP_STEP" in
  1 | 2) ;;
  *) sc_fail "--step 1|2 is required (1: lift safeguards with cleanup_mode=true; 2: plan the destroy)" 2 ;;
esac

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git terraform jq; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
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
SC_CLASSIFY="${SC_REPO_ROOT}/scripts/lib/plan-classify.jq"
[ -f "$SC_CLASSIFY" ] || sc_fail "plan classifier not found: scripts/lib/plan-classify.jq" 2
SC_REGION="${SC_OPS_AWS_REGION:-us-east-2}"
case "$SC_REGION" in
  [a-z][a-z]-*-[0-9]) ;;
  *) sc_fail "SC_OPS_AWS_REGION does not look like a Region (example us-east-2)" 2 ;;
esac
export AWS_REGION="$SC_REGION" AWS_DEFAULT_REGION="$SC_REGION"
SC_ENVIRONMENT="${SC_OPS_ENVIRONMENT:-course}"
SC_COURSE_DIR="${SC_REPO_ROOT}/infra/terraform/environments/course"
SC_TF_DIR="${SC_OPS_TF_DIR:-$SC_COURSE_DIR}"
[ -d "$SC_TF_DIR" ] || sc_fail "Terraform root not found: $SC_TF_DIR" 2
# Repair 1 (S6-05): only this repository's course root may be cleaned up.
SC_TF_DIR_REAL="$(cd "$SC_TF_DIR" && pwd -P)"
SC_COURSE_DIR_REAL="$(cd "$SC_COURSE_DIR" && pwd -P)"
[ "$SC_TF_DIR_REAL" = "$SC_COURSE_DIR_REAL" ] ||
  sc_fail "SC_OPS_TF_DIR must be this repository's infra/terraform/environments/course; another Terraform root is refused" 2
# Repair 2 (A-R4): Terraform auto-loads terraform.tfvars, terraform.tfvars.json
# and *.auto.tfvars[.json] from the root; they would outrank the TF_VAR_*
# values checked below, and .gitignore hides them from the clean-tree step.
# Round 3 (R2-1): find runs on the pinned real path, so a symlinked root is
# searched too, and the names are compared case-insensitively (APFS).
SC_ROOT_VAR_FILES="$(find "$SC_TF_DIR_REAL" -maxdepth 1 \( -type f -o -type l \) \
  \( -iname '*.tfvars' -o -iname '*.tfvars.json' -o -iname '*.auto.tfvars*' \) ! -iname 'course.example.tfvars' -print)"
if [ -n "$SC_ROOT_VAR_FILES" ]; then
  printf '%s\n' "$SC_ROOT_VAR_FILES" >&2
  sc_fail "variable file(s) inside the Terraform root (listed above); only course.example.tfvars may be there. Terraform would load them automatically and override the checked TF_VAR_* values. Move them outside the repository (SC_OPS_TF_VAR_FILE); refused" 2
fi
SC_PLAN_DIR="${SC_OPS_PLAN_DIR:-${SC_REPO_ROOT}/target/terraform-plans}"
# Round 4 (B-08, A3-2): absolute, and inside the repository only under target/
# (ignored by .gitignore): a saved plan holds every variable value.
sc_check_plan_dir() {
  case "/${SC_PLAN_DIR}/" in
    */../* | */./*) sc_fail "SC_OPS_PLAN_DIR must not contain . or .. path segments" 2 ;;
  esac
  case "${SC_PLAN_DIR}/" in
    "${SC_REPO_ROOT}/target/"*) ;;
    "${SC_REPO_ROOT}/"*) sc_fail "SC_OPS_PLAN_DIR is inside the repository but not under target/; a saved plan holds every variable value and must stay in an ignored or external directory" 2 ;;
  esac
}
case "$SC_PLAN_DIR" in
  /*) ;;
  *) SC_PLAN_DIR="$(pwd -P)/${SC_PLAN_DIR}" ;;
esac
sc_check_plan_dir
[ -n "${TF_VAR_services_image_tag:-}" ] || sc_fail "TF_VAR_services_image_tag must be the tag of the last apply (see the release record); it is not defaulted" 2
SC_VAR_FILE_ARGS=""
if [ -n "${SC_OPS_TF_VAR_FILE:-}" ]; then
  [ -f "$SC_OPS_TF_VAR_FILE" ] || sc_fail "SC_OPS_TF_VAR_FILE does not name a file" 2
  # Absolute and physical (round 4, B-08): -chdir would resolve a relative path against the root.
  SC_VAR_FILE_DIR="$(cd "$(dirname "$SC_OPS_TF_VAR_FILE")" && pwd -P)"
  case "${SC_VAR_FILE_DIR}/" in
    "${SC_REPO_ROOT}/"*) sc_fail "SC_OPS_TF_VAR_FILE is inside the repository; keep plan-time values outside it" 2 ;;
  esac
  SC_VAR_FILE_ARGS="-var-file=${SC_VAR_FILE_DIR}/$(basename "$SC_OPS_TF_VAR_FILE")"
else
  for v in TF_VAR_name_suffix TF_VAR_budget_alert_emails TF_VAR_deployment_trusted_principal_arns TF_VAR_allowed_account_ids; do
    [ -n "${!v:-}" ] || sc_fail "${v} is not set (and no SC_OPS_TF_VAR_FILE)" 2
  done
fi
sc_resolve_profile
sc_tf_bounds_print
printf 'cleanup step: %s\nenvironment: %s\nregion: %s\n' "$SC_CLEANUP_STEP" "$SC_ENVIRONMENT" "$SC_REGION"
sc_ok

# ------------------------------------------------------------- 2 confirmation
sc_step 2 confirmation
[ "$SC_ENVIRONMENT" = "course" ] || sc_fail "only the ephemeral environment course has a cleanup mode; ${SC_ENVIRONMENT} is refused" 2
[ "$SC_CONFIRM" = "$SC_ENVIRONMENT" ] || sc_fail "no explicit human confirmation: pass --i-am-the-human-architect-and-approve-cleanup ${SC_ENVIRONMENT}" 2
printf 'explicit confirmation for environment %s received\n' "$SC_ENVIRONMENT"
sc_ok

# -------------------------------------------------------------- 3 clean tree
sc_step 3 clean-tree
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  printf '%s\n' "$SC_DIRTY" >&2
  sc_fail "source tree is dirty (git status --porcelain above); a cleanup plan must match one commit" 2
fi
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
printf 'git sha: %s\n' "$SC_GIT_SHA"
sc_ok

# -------------------------------------------------------------- 4 list state
sc_step 4 list-state
# -lockfile=readonly (T1-m5): init never rewrites the tracked lock file.
terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
SC_STATE_ALL="$(terraform -chdir="$SC_TF_DIR" state list)"
# Repair 1 (P8-10): data sources (data.* and module.<m>.data.*) are listed by
# `terraform state list` but a destroy does not delete anything for them.
SC_STATE_LIST="$(printf '%s\n' "$SC_STATE_ALL" | grep -Ev '(^|\.)data\.' || true)"
SC_STATE_DATA="$(printf '%s\n' "$SC_STATE_ALL" | grep -E '(^|\.)data\.' || true)"
SC_STATE_COUNT="$(printf '%s\n' "$SC_STATE_LIST" | grep -c . || true)"
[ "$SC_STATE_COUNT" -gt 0 ] || sc_fail "this environment's state lists no managed resource; nothing to clean up" 2
printf 'Managed resources in this environment state (%s); step 2 plans the deletion of these:\n' "$SC_STATE_COUNT"
printf '%s\n' "$SC_STATE_LIST" | sed 's/^/  STATE /'
printf 'Data sources in state (read-only lookups; nothing is deleted for them):\n'
if [ -n "$SC_STATE_DATA" ]; then printf '%s\n' "$SC_STATE_DATA" | sed 's/^/  DATA /'; else printf '  (none)\n'; fi
sc_ok

# ----------------------------------------------------------------- 5 warnings
sc_step 5 warnings
# One list of stateful types for every script (scripts/lib/plan-classify.jq).
SC_STATEFUL_TYPES="$(jq -n -r -f "$SC_CLASSIFY" --arg mode regex --arg neptune_token "" --arg vector_token "")"
printf 'STATEFUL resources (their DATA or protection is removed in step 2; copy any evidence first):\n'
printf '%s\n' "$SC_STATE_LIST" | grep -E "(^|\.)${SC_STATEFUL_TYPES}\." | sed 's/^/  STATEFUL /' || printf '  (none)\n'
printf 'WARNING KMS: Terraform deletes the environment key only after every resource that references it in this\n'
printf '  configuration. If a destroy stops part-way, do not delete the key by hand: data still encrypted with it\n'
printf '  becomes unreadable when the key deletion completes (waiting period kms_deletion_window_days, default 7).\n'
printf '  Anything outside state that is encrypted with it (a Neptune final snapshot, DynamoDB PITR system backups)\n'
printf '  becomes unreadable too.\n'
if printf '%s\n' "$SC_STATE_LIST" | grep 'aws_ebs_encryption_by_default' >/dev/null; then
  printf 'WARNING EBS: manage_ebs_encryption_by_default was set: destroying it turns EBS encryption by default OFF\n'
  printf '  for the whole account in this Region. The human decides before step 2 (default is not to manage it).\n'
fi
printf 'WARNING secrets: the three secret records enter their recovery window (secret_recovery_window_days, default 7).\n'
printf '  A NEW apply of this environment inside that window fails on CreateSecret (name scheduled for deletion;\n'
printf '  ASSUMED AWS behaviour): wait out the window, or the human restores each record\n'
printf '  (aws secretsmanager restore-secret) and imports it (terraform import) before applying (README, "Cleanup mode").\n'
printf 'WARNING DynamoDB: AWS may keep a system backup of each point-in-time-recovery table for up to 35 days\n'
printf '  after deletion (ASSUMED); it is encrypted with the environment key and unreadable after the key is deleted.\n'
printf 'WARNING Neptune: cleanup_mode skips the Neptune final snapshot. Snapshots from earlier Neptune windows\n'
printf '  (<cluster>-final-<window id>) are NOT in state and are NOT deleted; deleting them is a separate human decision.\n'
printf 'WARNING ECS: task-definition revisions registered by scripts/rollback.sh are not in state and stay registered.\n'
printf 'WARNING logs: CloudWatch log groups are deleted; copy evidence lines into docs/agent-runs first.\n'
sc_ok

# --------------------------------------------------------------------- 6 plan
sc_step 6 plan
mkdir -p "$SC_PLAN_DIR"
SC_PLAN_DIR="$(cd "$SC_PLAN_DIR" && pwd -P)"
sc_check_plan_dir
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_PLAN_FILE="${SC_PLAN_DIR}/cleanup-step${SC_CLEANUP_STEP}-${SC_ENVIRONMENT}-${SC_STAMP}.tfplan"
SC_PLAN_LOG="${SC_PLAN_FILE}.log"
SC_DESTROY_FLAG=""
if [ "$SC_CLEANUP_STEP" = "2" ]; then
  SC_CURRENT_MODE="$(terraform -chdir="$SC_TF_DIR" output -json data | jq -r '.cleanup_mode')"
  [ "$SC_CURRENT_MODE" = "true" ] || sc_fail "cleanup_mode is ${SC_CURRENT_MODE} in the applied state; run and apply step 1 first" 2
  SC_DESTROY_FLAG="-destroy"
fi
printf 'saved plan: %s\nplan log (copy of the output below): %s\n' "$SC_PLAN_FILE" "$SC_PLAN_LOG"
SC_PLAN_RC=0
# Plan output is printed in full and copied to the log (tee).
if [ -n "$SC_DESTROY_FLAG" ] && [ -n "$SC_VAR_FILE_ARGS" ]; then
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode "$SC_DESTROY_FLAG" \
    -var "region=${SC_REGION}" -var "cleanup_mode=true" "$SC_VAR_FILE_ARGS" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
elif [ -n "$SC_DESTROY_FLAG" ]; then
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode "$SC_DESTROY_FLAG" \
    -var "region=${SC_REGION}" -var "cleanup_mode=true" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
elif [ -n "$SC_VAR_FILE_ARGS" ]; then
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode \
    -var "region=${SC_REGION}" -var "cleanup_mode=true" "$SC_VAR_FILE_ARGS" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
else
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode \
    -var "region=${SC_REGION}" -var "cleanup_mode=true" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
fi
case "$SC_PLAN_RC" in
  0) printf 'terraform plan: no changes (exit 0)\n' ;;
  2) printf 'terraform plan: changes present (exit 2)\n' ;;
  *) sc_fail "terraform plan failed with exit code ${SC_PLAN_RC}; full output above and in ${SC_PLAN_LOG}" 3 ;;
esac
[ -f "$SC_PLAN_FILE" ] || sc_fail "terraform plan wrote no plan file" 3
sc_ok

# --------------------------------------------------------------- 7 plan check
sc_step 7 plan-check
# Plan JSON is kept in memory only; never written to disk or printed whole.
SC_PLAN_JSON="$(terraform -chdir="$SC_TF_DIR" show -json "$SC_PLAN_FILE")"
SC_PLAN_JSON_FACTS="$(printf '%s' "$SC_PLAN_JSON" | jq -r '
  (.resource_changes // []) as $rc
  | "COUNTS update=\([$rc[] | select(.change.actions == ["update"])] | length) delete=\([$rc[] | select((.change.actions | index("delete")) != null)] | length) create=\([$rc[] | select((.change.actions | index("create")) != null)] | length)",
    ($rc[] | select(.change.actions == ["update"]) | "UPDATE \(.address)"),
    ($rc[] | select((.change.actions | index("delete")) != null) | "DELETE \(.address) actions=\(.change.actions | join("+"))"),
    ($rc[] | select((.change.actions | index("create")) != null) | "CREATE \(.address) actions=\(.change.actions | join("+"))")
')"
printf '%s\n' "$SC_PLAN_JSON_FACTS"

# Sticky names (S3-3): the plan must use the applied name_suffix and environment.
SC_PLAN_SUFFIX="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.name_suffix.value // ""')"
SC_PLAN_ENV="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.environment.value // ""')"
SC_APPLIED_NAMES="$(terraform -chdir="$SC_TF_DIR" output -json names)"
SC_APPLIED_SUFFIX="$(printf '%s' "$SC_APPLIED_NAMES" | jq -r '.name_suffix // (.buckets.raw // "" | split("-") | last) // ""')"
SC_APPLIED_ENV="$(printf '%s' "$SC_APPLIED_NAMES" | jq -r '.environment // ""')"
[ "$SC_APPLIED_SUFFIX" = "$SC_PLAN_SUFFIX" ] || sc_fail "name_suffix ${SC_PLAN_SUFFIX} differs from the applied ${SC_APPLIED_SUFFIX}; refused" 2
if [ -n "$SC_APPLIED_ENV" ] && [ "$SC_APPLIED_ENV" != "$SC_PLAN_ENV" ]; then
  sc_fail "environment ${SC_PLAN_ENV} differs from the applied ${SC_APPLIED_ENV}; refused" 2
fi
SC_PLAN_ACCOUNTS="$(printf '%s' "$SC_PLAN_JSON" | jq -r '(.variables.allowed_account_ids.value // []) | length')"
[ "$SC_PLAN_ACCOUNTS" -ge 1 ] || sc_fail "allowed_account_ids is empty in the plan; set TF_VAR_allowed_account_ids (or the variable file)" 2

SC_DELETES="$(printf '%s\n' "$SC_PLAN_JSON_FACTS" | grep '^DELETE ' || true)"
SC_CREATES="$(printf '%s\n' "$SC_PLAN_JSON_FACTS" | grep '^CREATE ' || true)"
if [ "$SC_CLEANUP_STEP" = "1" ]; then
  [ -z "$SC_DELETES" ] || sc_fail "step 1 must only lift safeguards, but the plan deletes or replaces resources (DELETE lines above); refused" 2
  [ -z "$SC_CREATES" ] || sc_fail "step 1 must only lift safeguards, but the plan creates resources (CREATE lines above); check TF_VAR_* match the last apply" 2
  # Repair 1 (S3-8): only the safeguard-carrying resources may be updated.
  SC_SAFEGUARD_ADDR='^module\.(data_lake\.aws_s3_bucket\.this\[[^]]*\]|vectors\.aws_s3vectors_vector_bucket\.this|dynamodb\.aws_dynamodb_table\.this\[[^]]*\]|neptune\.aws_neptune_cluster\.this\[0\]|compute\.aws_ecr_repository\.services)$'
  SC_OTHER_UPDATES="$(printf '%s\n' "$SC_PLAN_JSON_FACTS" | sed -n 's/^UPDATE //p' | grep -Ev "$SC_SAFEGUARD_ADDR" || true)"
  [ -z "$SC_OTHER_UPDATES" ] ||
    sc_fail "step 1 may update only the S3 buckets, the vector bucket, the DynamoDB tables, the Neptune cluster and the ECR repository; it also updates: ${SC_OTHER_UPDATES}; check TF_VAR_* match the last apply; refused" 2
  printf 'step 1 updates only safeguard-carrying resources\n'
else
  [ -z "$SC_CREATES" ] || sc_fail "the destroy plan creates resources; refused" 2
  SC_DELETE_ADDRS="$(printf '%s\n' "$SC_DELETES" | sed -n 's/^DELETE \([^ ]*\) .*/\1/p')"
  # Consistency check only (P8-10, S6-05): a destroy plan covers this root's
  # state by construction; the root itself is pinned in step 1.
  SC_NOT_IN_STATE="$(printf '%s\n' "$SC_DELETE_ADDRS" | grep -vxF -f <(printf '%s\n' "$SC_STATE_LIST") || true)"
  [ -z "$SC_NOT_IN_STATE" ] || sc_fail "planned deletions not in the state list of step 4 (state changed in between?): ${SC_NOT_IN_STATE}; refused" 2
  printf 'every planned deletion matches the state list of step 4 (%s resources)\n' "$(printf '%s\n' "$SC_DELETE_ADDRS" | grep -c . || true)"
fi
sc_ok

# ------------------------------------------------------------------ 8 handoff
sc_step 8 handoff
SC_PLAN_SHA256="$(sc_sha256 "$SC_PLAN_FILE")"
{
  printf 'plan_file=%s\n' "$(basename "$SC_PLAN_FILE")"
  printf 'plan_sha256=%s\n' "$SC_PLAN_SHA256"
  printf 'cleanup_step=%s\n' "$SC_CLEANUP_STEP"
  printf 'environment=%s\n' "$SC_ENVIRONMENT"
  printf 'git_sha=%s\n' "$SC_GIT_SHA"
  printf 'region=%s\n' "$SC_REGION"
  printf 'created_utc=%s\n' "$SC_STAMP"
} >"${SC_PLAN_FILE}.meta"
printf 'plan sha256: %s\n' "$SC_PLAN_SHA256"
printf 'NOTHING WAS DELETED OR CHANGED. The HUMAN ARCHITECT reviews the lists above and, outside any agent session, runs:\n'
printf '  terraform -chdir=%s apply -input=false %s\n' "$SC_TF_DIR" "$SC_PLAN_FILE"
printf 'After the apply, back up the local state (infra/terraform/README.md, section "State: local, backup after every apply, sticky names").\n'
if [ "$SC_CLEANUP_STEP" = "1" ]; then
  printf 'Then: scripts/cleanup.sh --step 2 --i-am-the-human-architect-and-approve-cleanup %s\n' "$SC_ENVIRONMENT"
else
  printf 'Applying this saved destroy plan deletes every DELETE resource above; the KMS key only after the resources that reference it (scheduled deletion).\n'
fi
sc_ok
printf 'SCHOLARCHAIN RESULT %s OK exit=0 step=%s (handoff only, nothing applied)\n' "$SC_SCRIPT" "$SC_CLEANUP_STEP"
