# shellcheck shell=bash
# ScholarChain scripts/lib/aws-bounds.sh: the ONE shared preamble of time and
# retry bounds for every cloud-touching script (plan.sh, deploy.sh,
# rollback.sh, cleanup.sh, run-bounded-pipeline.sh, smoke-test.sh cloud mode).
# Phase 13 repair round 1, finding T1-M3, human decision D1 (spec line 1938,
# "Timeouts on cloud operations"). Sourced, never executed. When sourced it
# sets readonly values, exports AWS_RETRY_MODE and AWS_MAX_ATTEMPTS, and
# defines functions; it makes no call.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY).
#
# EVERY AWS BEHAVIOUR BELOW IS UNVERIFIED OFFLINE: the options and variables
# are taken from the AWS CLI v2 documentation as remembered (global options
# --cli-connect-timeout and --cli-read-timeout, both 60 seconds by default;
# AWS_MAX_ATTEMPTS counts the first attempt; AWS_RETRY_MODE standard). No
# call was made to observe them.
#
# AWS CLI: a script that sources this file calls `aws` as before; the shell
# function aws() below runs the real CLI (`command aws`) with:
#   --cli-connect-timeout 10   seconds per connection attempt. Reason: a TCP
#                              and TLS handshake to a regional endpoint
#                              normally takes well under 1 second; 10 seconds
#                              allows a slow network, and a dead route fails
#                              in 10 s instead of the 60 s default.
#   --cli-read-timeout 30      seconds without data on an open connection.
#                              Reason: every call here is a small control-plane
#                              request (describe, list, update, start) that
#                              answers in seconds; 30 s is half the 60 s
#                              default. It bounds each socket read, not the
#                              whole transfer (s3 cp of the job jar keeps
#                              reading while data arrives).
#   AWS_MAX_ATTEMPTS 3         for READ operations only: the operation (the
#                              second argument) is describe-*, list-*, get-*,
#                              head-*, or the waiter `wait`. Reason: 3 is the
#                              standard-mode default made explicit (1 call plus
#                              2 retries); reads are idempotent, so a retry
#                              cannot change anything.
#   AWS_MAX_ATTEMPTS 1         for EVERY OTHER operation (no retry): for
#                              example ecs update-service, ecs
#                              register-task-definition (a retry after a lost
#                              answer could register a second revision),
#                              stepfunctions start-execution, s3 cp. A call
#                              whose first argument is an option (aws --x ...)
#                              is treated as not a read (1 attempt).
#   AWS_RETRY_MODE standard    exported for every call.
# Worst case of one read call, estimated: 3 x (10 + 30) s plus the backoff
# between attempts (standard mode caps one backoff at 20 s, UNVERIFIED), about
# 160 s. One non-read call: about 40 s.
#
# NOT bounded by this file (stated, not hidden):
#   - `aws ecs wait services-stable` as a whole: each poll is bounded as
#     above, the waiter's own limit (about 40 polls x 15 s = 10 minutes,
#     UNVERIFIED) ends it;
#   - the total transfer time of `aws s3 cp` (only each socket read);
#   - docker login, docker push and docker build, and sbt;
#   - Terraform (below).
#
# Terraform has no per-request timeout flag. Bounds used by plan.sh and
# cleanup.sh:
#   -lock-timeout=0s           (SC_TF_LOCK_TIMEOUT) on terraform plan: the
#                              Terraform default made explicit. A held state
#                              lock means another operation (normally the
#                              human's apply) is running; the plan fails at
#                              once instead of waiting.
#   AWS_MAX_ATTEMPTS 3         exported above, so the AWS provider inherits it
#                              during plan (a read-only refresh). That the
#                              provider reads it (instead of its own
#                              max_retries default, 25 as remembered) is
#                              UNVERIFIED.
#   NOT bounded: the wall time of terraform init (provider download from the
#   registry), of the plan refresh as a whole, and the provider's per-request
#   HTTP timeouts. `terraform output` and `terraform show` read local files
#   only (local backend, infra/terraform/README.md) and make no AWS call.

readonly SC_AWS_CONNECT_TIMEOUT_SECONDS=10
readonly SC_AWS_READ_TIMEOUT_SECONDS=30
readonly SC_AWS_READ_MAX_ATTEMPTS=3
readonly SC_AWS_OTHER_MAX_ATTEMPTS=1
readonly SC_TF_LOCK_TIMEOUT="0s"
export AWS_RETRY_MODE="standard"
export AWS_MAX_ATTEMPTS="$SC_AWS_READ_MAX_ATTEMPTS"

sc_aws_attempts_for() {
  # $1 service (or an option), $2 operation. Prints the attempt count.
  case "${1:-}" in
    -*) printf '%s' "$SC_AWS_OTHER_MAX_ATTEMPTS"; return 0 ;;
  esac
  case "${2:-}" in
    describe-* | list-* | get-* | head-* | wait) printf '%s' "$SC_AWS_READ_MAX_ATTEMPTS" ;;
    *) printf '%s' "$SC_AWS_OTHER_MAX_ATTEMPTS" ;;
  esac
}

aws() {
  local attempts
  attempts="$(sc_aws_attempts_for "${1:-}" "${2:-}")"
  AWS_MAX_ATTEMPTS="$attempts" AWS_RETRY_MODE="standard" command aws \
    --cli-connect-timeout "$SC_AWS_CONNECT_TIMEOUT_SECONDS" \
    --cli-read-timeout "$SC_AWS_READ_TIMEOUT_SECONDS" "$@"
}

sc_aws_bounds_print() {
  printf 'aws bounds: connect %ss, read %ss per attempt; read operations at most %s attempts, other operations %s (no retry); retry mode standard (AWS behaviour UNVERIFIED offline; scripts/lib/aws-bounds.sh)\n' \
    "$SC_AWS_CONNECT_TIMEOUT_SECONDS" "$SC_AWS_READ_TIMEOUT_SECONDS" "$SC_AWS_READ_MAX_ATTEMPTS" "$SC_AWS_OTHER_MAX_ATTEMPTS"
}

sc_tf_bounds_print() {
  printf 'terraform bounds: plan -lock-timeout=%s; AWS_MAX_ATTEMPTS=%s exported for the provider (UNVERIFIED that it is read); no per-request or wall-time bound on init or plan (scripts/lib/aws-bounds.sh)\n' \
    "$SC_TF_LOCK_TIMEOUT" "$SC_AWS_READ_MAX_ATTEMPTS"
}
