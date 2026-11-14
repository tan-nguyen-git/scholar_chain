#!/usr/bin/env bash
# ScholarChain plan.sh: produce a saved, reviewable Terraform plan. NEVER applies.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8). Running it needs the human's approval, because
# `terraform plan` reads the AWS account (ask list in .claude/settings.json).
#
# What it does
#   1. checks tools and configuration       5. terraform init -input=false -lockfile=readonly
#   2. refuses a dirty source tree          6. terraform validate
#   3. pins the image tag to the HEAD SHA   7. terraform plan -lock-timeout=0s -out=<saved plan> (output shown in full)
#   4. checks the plan-time inputs          8. classifies the plan (scripts/lib/plan-classify.jq) and
#                                              REFUSES: a stateful delete or replacement without the
#                                              matching approval, a Neptune delete while its deletion
#                                              protection is on, a name_suffix or environment that
#                                              differs from the applied one, no allowed_account_ids
#                                           9. writes <plan>.meta and prints the sha256 the
#                                              human passes to deploy.sh as approval
#
# Refusals (repair 1, human decisions D3, D4, D5). A refused plan gets NO
# .meta file, so deploy.sh cannot hand it off. The saved plan file stays
# under target/ for inspection.
#   - Any delete or replacement of a stateful resource (single list in
#     scripts/lib/plan-classify.jq) is refused, except:
#       module.neptune.*  with --approve-neptune-teardown <cluster identifier>
#                         (step 2 of the Neptune off procedure, README)
#       module.vectors.*  with --approve-vector-rebuild <vector bucket name>
#                         (an index or vector-bucket rebuild deletes vectors)
#     Whole-environment deletion goes through scripts/cleanup.sh only.
#   - A Neptune cluster delete whose deletion protection is still on is
#     refused even with the approval (run step 1 of the off procedure first).
#   - name_suffix and environment must equal the applied `names` output
#     (sticky for the life of the environment; S3-3). No applied output means
#     a first apply, and nothing is compared.
#   - allowed_account_ids must be set (TF_VAR_allowed_account_ids or the
#     variable file), so the provider refuses any other account.
#   - A non-default Terraform workspace (TF_WORKSPACE in step 4, the selected
#     workspace file right after init in step 5) is refused before any plan
#     is saved (round 4, B-11; Phase 13, F7).
#   - Outside a git work tree the script refuses in step 1 (Phase 13, F5).
#   - Any *.tfvars, *.tfvars.json or *.auto.tfvars* file in the Terraform root
#     other than course.example.tfvars is refused in step 4, before init
#     (repair 2, A-R4: auto-loaded files override the checked inputs). Names
#     are matched case-insensitively in the resolved real directory, so a
#     symlinked root is covered (round 3, R2-1).
#
# The plan output is never hidden: it is printed and also copied to a log
# with tee. No -no-color, no redirect to /dev/null. The only change to the
# printed text is that account IDs in account contexts (ARNs, ECR registry
# hosts, "account ..." phrases, account_id / owner_id / registry_id
# attributes, quoted standalone 12-digit values) are shown as <account>; Git
# SHAs and sha256 values are not touched (repair 1, S6-04; repair 2, N-C1).
# The saved plan file itself is unchanged.
#
# Configuration (environment variables; names only, no values in this file).
# The prefix SC_OPS_ is used because the core configuration loader refuses
# unknown SCHOLARCHAIN_* variables (repair 1, F6).
#   SC_OPS_AWS_REGION       Region, default us-east-2.
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable that holds the AWS profile,
#                           default AWS_PROFILE. The profile value is never printed.
#   SC_OPS_TF_DIR           Terraform root, default
#                           <repo>/infra/terraform/environments/course.
#   SC_OPS_TF_VAR_FILE      Optional variable file OUTSIDE the repository
#                           (no secret values in it).
#   SC_OPS_PLAN_DIR         Output directory, default <repo>/target/terraform-plans.
#                           Made absolute; inside the repository only under
#                           target/ (round 4, A3-2). SC_OPS_TF_DIR must be this
#                           repository's course root (round 4, B-03).
#   TF_VAR_name_suffix, TF_VAR_budget_alert_emails,
#   TF_VAR_deployment_trusted_principal_arns   required (or in the var file)
#   TF_VAR_allowed_account_ids    required (or in the var file)
#   TF_VAR_services_image_tag     if set, must equal the HEAD SHA; otherwise set here
#
# Usage
#   scripts/plan.sh
#   scripts/plan.sh --approve-neptune-teardown <neptune cluster identifier>
#   scripts/plan.sh --approve-vector-rebuild <vector bucket name>
# (no prompts)
# Exit codes: 0 plan saved; 1 unexpected command failure (the failing
# command's own code is printed); 2 refused (input, repository state or plan
# content); 3 terraform plan failed.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="plan.sh"
readonly SC_TOTAL=9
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
  # $1 message, $2 exit code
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
# bounded: the wall time of init (provider download) and of the plan refresh.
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
  # Masks an AWS account ID only where it appears as one: inside an ARN
  # (arn:<partition>:<service>:<region>:<account>), in an ECR registry host
  # (<account>.dkr.ecr.), after the word account, after an account_id /
  # owner_id / registry_id attribute (any case, with or without the
  # underscore), or as a quoted standalone 12-digit value (repair 2, N-C1).
  # Every rule needs a non-alphanumeric character or a quote right after the
  # 12 digits, so hex SHAs and sha256 values are never touched (repair 1,
  # S6-04).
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

# --------------------------------------------------------------- arguments
SC_NEPTUNE_TOKEN=""
SC_VECTOR_TOKEN=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --approve-neptune-teardown)
      [ "$#" -ge 2 ] || sc_fail "--approve-neptune-teardown needs the Neptune cluster identifier" 2
      SC_NEPTUNE_TOKEN="$2"
      shift 2
      ;;
    --approve-vector-rebuild)
      [ "$#" -ge 2 ] || sc_fail "--approve-vector-rebuild needs the vector bucket name" 2
      SC_VECTOR_TOKEN="$2"
      shift 2
      ;;
    *) sc_fail "unknown argument: $1 (configuration is by environment variable)" 2 ;;
  esac
done
for t in "$SC_NEPTUNE_TOKEN" "$SC_VECTOR_TOKEN"; do
  case "$t" in
    '') ;;
    *[!a-z0-9-]*) sc_fail "an approval value must be a resource name (lowercase letters, digits, hyphens)" 2 ;;
  esac
done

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
SC_TF_DIR="${SC_OPS_TF_DIR:-${SC_REPO_ROOT}/infra/terraform/environments/course}"
[ -d "$SC_TF_DIR" ] || sc_fail "Terraform root not found: $SC_TF_DIR" 2
# Round 4 (B-03): only this repository's course root is used, as in cleanup.sh.
SC_COURSE_DIR_REAL="$(cd "${SC_REPO_ROOT}/infra/terraform/environments/course" && pwd -P)"
SC_TF_DIR_REAL="$(cd "$SC_TF_DIR" && pwd -P)"
[ "$SC_TF_DIR_REAL" = "$SC_COURSE_DIR_REAL" ] ||
  sc_fail "SC_OPS_TF_DIR must be this repository's infra/terraform/environments/course; another Terraform root is refused" 2
SC_TF_DIR="$SC_TF_DIR_REAL"
[ -d "$SC_TF_DIR" ] || sc_fail "Terraform root not found: $SC_TF_DIR" 2
SC_PLAN_DIR="${SC_OPS_PLAN_DIR:-${SC_REPO_ROOT}/target/terraform-plans}"
# Round 4 (B-08, A3-2): the plan directory is made absolute here, because
# terraform -chdir resolves a relative path against the Terraform root. A
# directory inside the repository is refused unless it is under target/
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
sc_resolve_profile
sc_tf_bounds_print
printf 'region: %s\nterraform root: %s\n' "$SC_REGION" "$SC_TF_DIR"
[ -z "$SC_NEPTUNE_TOKEN" ] || printf 'approval given: Neptune teardown of %s\n' "$SC_NEPTUNE_TOKEN"
[ -z "$SC_VECTOR_TOKEN" ] || printf 'approval given: vector rebuild in %s\n' "$SC_VECTOR_TOKEN"
terraform version
sc_ok

# -------------------------------------------------------------- 2 clean tree
sc_step 2 clean-tree
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  printf '%s\n' "$SC_DIRTY" >&2
  sc_fail "source tree is dirty (git status --porcelain above); commit or stash first, a plan must match one commit" 2
fi
sc_ok

# ------------------------------------------------------------ 3 source SHA
sc_step 3 source-sha
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
case "$SC_GIT_SHA" in
  *[!0-9a-f]*) sc_fail "HEAD is not a lowercase hex SHA" 2 ;;
esac
[ "${#SC_GIT_SHA}" -eq 40 ] || sc_fail "HEAD SHA is not 40 characters" 2
if [ -n "${TF_VAR_services_image_tag:-}" ] && [ "$TF_VAR_services_image_tag" != "$SC_GIT_SHA" ]; then
  sc_fail "TF_VAR_services_image_tag differs from HEAD ${SC_GIT_SHA}; the image tag must be the commit being planned (never latest)" 2
fi
export TF_VAR_services_image_tag="$SC_GIT_SHA"
printf 'git sha (image tag): %s\n' "$SC_GIT_SHA"
sc_ok

# ----------------------------------------------------------- 4 plan inputs
sc_step 4 plan-inputs
# Repair 2 (A-R4): Terraform auto-loads terraform.tfvars, terraform.tfvars.json
# and *.auto.tfvars[.json] from the root; they would outrank the TF_VAR_*
# values checked below, and .gitignore hides them from the clean-tree step.
# Round 3 (R2-1): find runs on the resolved real path, so a symlinked root is
# searched too, and the names are compared case-insensitively (APFS).
SC_TF_DIR_REAL="$(cd "$SC_TF_DIR" && pwd -P)"
SC_ROOT_VAR_FILES="$(find "$SC_TF_DIR_REAL" -maxdepth 1 \( -type f -o -type l \) \
  \( -iname '*.tfvars' -o -iname '*.tfvars.json' -o -iname '*.auto.tfvars*' \) ! -iname 'course.example.tfvars' -print)"
if [ -n "$SC_ROOT_VAR_FILES" ]; then
  printf '%s\n' "$SC_ROOT_VAR_FILES" >&2
  sc_fail "variable file(s) inside the Terraform root (listed above); only course.example.tfvars may be there. Terraform would load them automatically and override the checked TF_VAR_* values. Move them outside the repository (SC_OPS_TF_VAR_FILE); refused" 2
fi
SC_VAR_FILE_ARGS=""
if [ -n "${SC_OPS_TF_VAR_FILE:-}" ]; then
  [ -f "$SC_OPS_TF_VAR_FILE" ] || sc_fail "SC_OPS_TF_VAR_FILE does not name a file" 2
  # Absolute and physical (round 4, B-08): -chdir would resolve a relative path against the root.
  SC_VAR_FILE_DIR="$(cd "$(dirname "$SC_OPS_TF_VAR_FILE")" && pwd -P)"
  case "${SC_VAR_FILE_DIR}/" in
    "${SC_REPO_ROOT}/"*) sc_fail "SC_OPS_TF_VAR_FILE is inside the repository; keep plan-time values outside it" 2 ;;
  esac
  SC_VAR_FILE_ARGS="-var-file=${SC_VAR_FILE_DIR}/$(basename "$SC_OPS_TF_VAR_FILE")"
  printf 'variable file: given by SC_OPS_TF_VAR_FILE (outside the repository)\n'
else
  for v in TF_VAR_name_suffix TF_VAR_budget_alert_emails TF_VAR_deployment_trusted_principal_arns TF_VAR_allowed_account_ids; do
    [ -n "${!v:-}" ] || sc_fail "${v} is not set (and no SC_OPS_TF_VAR_FILE)" 2
  done
fi
# Repair 1 (P4-F3, human decision D10): EBS encryption by default is not
# managed by default. This script does not call AWS; it prints the read-only
# check for the human.
printf 'PRE-CHECK (read-only, run by the human before enabling EMR): aws ec2 get-ebs-encryption-by-default --region %s\n' "$SC_REGION"
printf '  If it prints false, EMR node volumes are not encrypted by default; see infra/terraform/README.md, "EMR placement".\n'
# Round 4 (B-11): a non-default workspace has its own, empty state, so it is
# refused instead of being read as a first apply. Phase 13 (F7): checked
# here, before init and before any plan is saved.
SC_WORKSPACE="${TF_WORKSPACE:-}"
[ -z "$SC_WORKSPACE" ] || [ "$SC_WORKSPACE" = "default" ] ||
  sc_fail "TF_WORKSPACE is set to a non-default workspace; this environment uses the default workspace (a named workspace has empty state, which would skip the sticky-name check)" 2
sc_ok

# ---------------------------------------------------------------- 5 init
sc_step 5 terraform-init
# -lockfile=readonly (Phase 13 repair round 1, T1-m5): init never rewrites
# the tracked .terraform.lock.hcl, so the clean tree of step 2 stays clean;
# a provider package that matches none of the recorded hashes fails init.
terraform -chdir="$SC_TF_DIR" init -input=false -lockfile=readonly
# Phase 13 (F7): the selected-workspace file is read right after init and
# before the plan (it was read after the plan was saved).
if [ -f "${SC_TF_DIR}/.terraform/environment" ]; then
  SC_WORKSPACE="$(cat "${SC_TF_DIR}/.terraform/environment")"
  [ "$SC_WORKSPACE" = "default" ] || sc_fail "the selected Terraform workspace is not default; select it with terraform workspace select default (human)" 2
fi
sc_ok

# ------------------------------------------------------------ 6 validate
sc_step 6 terraform-validate
terraform -chdir="$SC_TF_DIR" validate
sc_ok

# ---------------------------------------------------------------- 7 plan
sc_step 7 terraform-plan
mkdir -p "$SC_PLAN_DIR"
SC_PLAN_DIR="$(cd "$SC_PLAN_DIR" && pwd -P)"
sc_check_plan_dir
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_PLAN_FILE="${SC_PLAN_DIR}/course-${SC_GIT_SHA}-${SC_STAMP}.tfplan"
SC_PLAN_LOG="${SC_PLAN_FILE}.log"
printf 'saved plan: %s\nplan log (copy of the output below): %s\n' "$SC_PLAN_FILE" "$SC_PLAN_LOG"
SC_PLAN_RC=0
# Output goes to the terminal AND the log (tee). Exit codes with
# -detailed-exitcode: 0 no changes, 1 error, 2 changes present.
if [ -n "$SC_VAR_FILE_ARGS" ]; then
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode \
    -var "region=${SC_REGION}" "$SC_VAR_FILE_ARGS" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
else
  terraform -chdir="$SC_TF_DIR" plan -input=false -lock=true -lock-timeout="$SC_TF_LOCK_TIMEOUT" -detailed-exitcode \
    -var "region=${SC_REGION}" -out="$SC_PLAN_FILE" 2>&1 | sc_mask_account | tee "$SC_PLAN_LOG" || SC_PLAN_RC=$?
fi
case "$SC_PLAN_RC" in
  0) printf 'terraform plan: no changes (exit 0)\n' ;;
  2) printf 'terraform plan: changes present (exit 2)\n' ;;
  *) sc_fail "terraform plan failed with exit code ${SC_PLAN_RC}; full output above and in ${SC_PLAN_LOG}" 3 ;;
esac
[ -f "$SC_PLAN_FILE" ] || sc_fail "terraform plan returned ${SC_PLAN_RC} but wrote no plan file" 3
sc_ok

# ------------------------------------------------------------- 8 summary
sc_step 8 plan-summary-and-refusals
# The plan JSON is kept in memory only; never written to disk or printed.
SC_PLAN_JSON="$(terraform -chdir="$SC_TF_DIR" show -json "$SC_PLAN_FILE")"
SC_SUMMARY="$(printf '%s' "$SC_PLAN_JSON" | jq -r -f "$SC_CLASSIFY" \
  --arg mode summary --arg neptune_token "$SC_NEPTUNE_TOKEN" --arg vector_token "$SC_VECTOR_TOKEN")"
printf '%s\n' "$SC_SUMMARY"
printf 'Terraform summary line from the plan output:\n'
grep -E 'Plan: [0-9]+ to add|No changes' "$SC_PLAN_LOG" || printf '(no summary line found in the log; use the COUNTS line above)\n'
# grep without -q throughout (repair 2, N-C2): under pipefail an early grep -q
# exit could SIGPIPE the writer and turn a match into a false negative.
if printf '%s\n' "$SC_SUMMARY" | grep '^SECURITY-CHANGE' >/dev/null; then
  printf 'NOTE: IAM, KMS, secret, security-group or access-policy changes are present: human security review required (docs/agents.md section 7).\n'
fi
if printf '%s\n' "$SC_SUMMARY" | grep '^PROTECTION-REMOVED' >/dev/null; then
  # Phase 13 (F3): only CloudWatch alarms reach PROTECTION-REMOVED; a budget or
  # EBS encryption default delete is a STATEFUL-REFUSED line (category other).
  printf 'NOTE: a CloudWatch alarm is deleted without replacement (PROTECTION-REMOVED above): the human confirms this is intended.\n'
fi
if printf '%s\n' "$SC_SUMMARY" | grep '^APPROVAL-UNUSED' >/dev/null; then
  printf 'NOTE: an approval was given but the plan deletes nothing it covers (APPROVAL-UNUSED above); it is not recorded.\n' >&2
fi

# Sticky names (S3-3, human decision D5).
SC_PLAN_SUFFIX="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.name_suffix.value // ""')"
SC_PLAN_ENV="$(printf '%s' "$SC_PLAN_JSON" | jq -r '.variables.environment.value // ""')"
# Round 3 (R2-2): `trap - ERR;` first in each conditional substitution, so the
# expected failure (no names output on a first plan) does not run sc_on_err in
# the subshell under errtrace (bash 3.2) and print a false RESULT FAIL line.
# The workspace refusals (round 4, B-11) run in steps 4 and 5, before the
# plan is saved (Phase 13, F7).
SC_NAMES_RC=0
SC_APPLIED_NAMES="$(trap - ERR; terraform -chdir="$SC_TF_DIR" output -json names 2>/dev/null)" || SC_NAMES_RC=$?
if [ "$SC_NAMES_RC" -eq 0 ]; then
  SC_APPLIED_SUFFIX="$(printf '%s' "$SC_APPLIED_NAMES" | jq -r '.name_suffix // (.buckets.raw // "" | split("-") | last) // ""')"
  SC_APPLIED_ENV="$(printf '%s' "$SC_APPLIED_NAMES" | jq -r '.environment // ""')"
  printf 'sticky names: applied name_suffix=%s environment=%s; planned name_suffix=%s environment=%s\n' \
    "$SC_APPLIED_SUFFIX" "${SC_APPLIED_ENV:-?}" "$SC_PLAN_SUFFIX" "$SC_PLAN_ENV"
  [ "$SC_APPLIED_SUFFIX" = "$SC_PLAN_SUFFIX" ] ||
    sc_fail "name_suffix ${SC_PLAN_SUFFIX} differs from the applied ${SC_APPLIED_SUFFIX}; it is fixed for the life of the environment (a change replaces every bucket); no metadata written" 2
  if [ -n "$SC_APPLIED_ENV" ] && [ "$SC_APPLIED_ENV" != "$SC_PLAN_ENV" ]; then
    sc_fail "environment ${SC_PLAN_ENV} differs from the applied ${SC_APPLIED_ENV}; it is fixed for the life of the environment; no metadata written" 2
  fi
else
  printf 'sticky names: no applied names output (assumed first apply, exit %s; a failure for another reason is not told apart: UNVERIFIED error text); nothing to compare\n' "$SC_NAMES_RC"
fi

# Account guard (S6-05): the provider must refuse any other account.
SC_PLAN_ACCOUNTS="$(printf '%s' "$SC_PLAN_JSON" | jq -r '(.variables.allowed_account_ids.value // []) | length')"
[ "$SC_PLAN_ACCOUNTS" -ge 1 ] || sc_fail "allowed_account_ids is empty in the plan; set TF_VAR_allowed_account_ids (or the variable file); no metadata written" 2

SC_REFUSE_COUNT="$(printf '%s\n' "$SC_SUMMARY" | sed -n 's/^REFUSE-COUNT //p')"
if [ "${SC_REFUSE_COUNT:-1}" != "0" ]; then
  if printf '%s\n' "$SC_SUMMARY" | grep '^NEPTUNE-DELETION-PROTECTED' >/dev/null; then
    printf 'REFUSED: a Neptune cluster with deletion protection on would be deleted; step 1 of the Neptune off procedure (TF_VAR_neptune_deletion_protection=false, plan, apply) comes first.\n' >&2
  fi
  sc_fail "the plan deletes or replaces ${SC_REFUSE_COUNT} stateful resource(s) without the matching approval (STATEFUL-REFUSED and NEPTUNE-DELETION-PROTECTED lines above); data destruction is a human decision; no metadata written, deploy.sh cannot use this plan" 2
fi
sc_ok

# ---------------------------------------------------------------- 9 meta
sc_step 9 plan-metadata
SC_PLAN_SHA256="$(sc_sha256 "$SC_PLAN_FILE")"
SC_META_NEPTUNE=""
SC_META_VECTOR=""
printf '%s\n' "$SC_SUMMARY" | grep '^STATEFUL-APPROVED .* category=neptune$' >/dev/null && SC_META_NEPTUNE="$SC_NEPTUNE_TOKEN"
printf '%s\n' "$SC_SUMMARY" | grep '^STATEFUL-APPROVED .* category=vectors$' >/dev/null && SC_META_VECTOR="$SC_VECTOR_TOKEN"
{
  printf 'plan_file=%s\n' "$(basename "$SC_PLAN_FILE")"
  printf 'plan_sha256=%s\n' "$SC_PLAN_SHA256"
  printf 'git_sha=%s\n' "$SC_GIT_SHA"
  printf 'region=%s\n' "$SC_REGION"
  printf 'created_utc=%s\n' "$SC_STAMP"
  printf 'plan_exit_code=%s\n' "$SC_PLAN_RC"
  printf 'approved_neptune_teardown=%s\n' "$SC_META_NEPTUNE"
  printf 'approved_vector_rebuild=%s\n' "$SC_META_VECTOR"
} >"${SC_PLAN_FILE}.meta"
printf 'plan sha256: %s\n' "$SC_PLAN_SHA256"
printf 'metadata: %s.meta\n' "$SC_PLAN_FILE"
printf 'NOT APPLIED. After reviewing the plan and its cost, the human architect may run:\n'
printf '  scripts/deploy.sh --stage infra --plan-file %s --i-am-the-human-architect-and-approve-plan %s\n' "$SC_PLAN_FILE" "$SC_PLAN_SHA256"
sc_ok
printf 'SCHOLARCHAIN RESULT %s OK exit=0\n' "$SC_SCRIPT"
