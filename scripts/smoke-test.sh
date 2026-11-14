#!/usr/bin/env bash
# ScholarChain smoke-test.sh: two modes.
#   --local  start the services container from the local image over the bounded
#            fixture export, run the HTTP smoke checks against it, then stop and
#            remove that one container. No AWS contact of any kind.
#   (default, cloud) READ-ONLY checks that the deployed resources of one
#            environment exist and that the services revision is the expected
#            Git SHA. Its HTTP check always prints SKIP (see step 10 below).
#
# Owner: infra-engineer (stage S14). Executed by deploy-engineer after a
# deploy or rollback (stages S16, S17), only after registration
# (docs/agents.md section 8: registry EMPTY, so AUTHORED, NOT APPROVED).
#
# ------------------------------------------------------------ local mode
# Steps: 1 preflight  2 local prerequisites  3 start container
#        4 health and readiness  5 bounded researcher query  6 evidence fetch
#        7 idempotency  8 error paths  9 record (the container is removed on exit)
#
# Container recipe (Phase 13 report 01, Main.scala scaladoc lines 36-47):
#   - image SC_OPS_LOCAL_IMAGE (default scholarchain-services:local, the name
#     `sbt dockerLocal` and scripts/package.sh write); `--pull never`, so
#     Docker never contacts a registry;
#   - the export directory mounted READ-ONLY at the one-level container path
#     /fixture (`-v <host export dir>:/fixture:ro`), and the manifests' host
#     table paths mapped onto it in memory by `Main --uri-prefix-map
#     <host export dir>=/fixture` (Phase 13 step a1c, report 08,
#     UriPrefixMap.scala). The manifests and their .crc sidecars are read
#     byte-identical. The earlier recipe, a mount at the export's own host
#     absolute path, was OBSERVED TO FAIL on Docker Desktop for macOS: the
#     path did not exist inside the container, while one-level targets such as
#     /fixture worked (Phase 13 STATE.md "Local smoke run", report 07). The new
#     recipe passed two --local runs on 2026-11-13, each logged by name in
#     target/phase13-logs/: smoke-local-3.log and smoke-local-4.log (the
#     second after repair round 1), each ending "SCHOLARCHAIN RESULT
#     smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11"
#     and EXIT=0: a local container on Docker Desktop for macOS, over the
#     fixture export, from an image built from a DIRTY tree (the "image
#     revision label" line of each log reads <sha>-dirty). The script text has
#     changed since (repair round 3: the cloud-mode tool check only) and was
#     not run again. It has not run from a clean-tree image or on another host;
#   - <host export dir> must satisfy the mapping rules of report 08: absolute,
#     not /, no trailing /, no empty, . or .. segment, none of = , \ ? # @ :,
#     no whitespace or control characters, at most 4096 characters; otherwise
#     the script refuses (exit 2). Every S3-manifest table path must lie under
#     it (else exit 3, step 2), which is exactly what the mapping requires;
#   - modules/services/container/scholarchain-local.conf mounted read-only and
#     named by SCHOLARCHAIN_CONFIG_FILE;
#   - SC_API_QUERY_TOKEN and SC_API_READ_TOKEN passed by NAME only
#     (`docker run -e NAME`). Both values are generated fresh by this script
#     for this one container (32 random bytes each, 64 hex characters, inside
#     the 32..512 b64token range of docs/services.md section 7), live only in
#     this process and the container, and are never printed or written to a
#     file. curl receives the Authorization header on stdin (`curl -K -`), so
#     no token is in any process argument list;
#   - the container port 8080 published on the host LOOPBACK only
#     (127.0.0.1:<SC_OPS_SMOKE_HOST_PORT>);
#   - command: --export-dir /fixture/_load/graph=graph-v1-er-researcher-v1/run=<run>
#     --uri-prefix-map <host export dir>=/fixture
#     --spark-run <run> --port 8080 --bind-host 0.0.0.0 --allow-non-loopback-bind
#   - bounded: --memory 1024m --cpus 1 (the Fargate task size of the course
#     environment, infra/terraform/modules/compute task_memory_mib 1024).
# An EXIT trap stops and removes exactly the container ID this run started
# (never another container), after copying its log into the record directory.
# If `docker run -d` fails or prints no ID after Docker may already have
# CREATED the container (for example, host port in use; Docker behaviour
# UNVERIFIED), the script prints the container name and looks it up with
# `docker ps -a --no-trunc --filter label=org.scholarchain.smoke-run=<name>`;
# only when that shows exactly one container, its ID is taken and the EXIT
# trap removes it by that ID (Phase 13 repair round 1, T1-m4). Zero matches:
# nothing to remove; more than one: none is removed, and the names are
# printed for the human.
#
# Routes and headers checked (docs/services.md): GET /healthz and /readyz
# (section 2, 13); POST /v1/query with Authorization: Bearer, Idempotency-Key
# (a UUID) and Content-Type: application/json (section 6); GET
# /v1/evidence/{evidenceId} with the read token (section 10); replay with the
# same key and body answers with Idempotent-Replayed: true and the same
# queryId and jobId (section 8); error paths: no bearer token on POST
# /v1/query is 401 UNAUTHENTICATED with WWW-Authenticate (sections 3.1, 7),
# and an unknown but well-formed evidence ID (ev: + 64 zeros, the core
# grammar in StableIds.scala line 206) is 404 EVIDENCE_NOT_FOUND (section 3.1).
#
# The researcher name (local mode; default "Mustafa Bilgic 0001", overridable
# with --researcher-name or SC_OPS_SMOKE_RESEARCHER_NAME; the " 0001" is the
# DBLP disambiguation suffix and is part of the display name): the question is
# "How many coauthors does <name> have?", the same template as the services
# test "answer the same first candidate name in two independent starts, the
# second with the container recipe, with evidence and provenance" in
# modules/services/src/test/scala/scholarchain/services/BindAndStartSpec.scala
# (its `question` helper). That test picks five candidates (researchers with a
# range-2015-2018 metric of more than 0 distinct coauthors and a display name
# no one else has, ordered by researcherId), logs one SMOKE-CANDIDATE line per
# candidate (name and outcome) and one SMOKE-NAME line with the first ANSWERED
# name. Phase 13 step a1b recorded them in target/phase13-logs/a1b-services-test.log:
# candidates 1-4 ANSWERED (Mustafa Bilgic 0001, Kirill Kogan, Robin Kothari,
# Fahad Panolan) and candidate 5 "Yasmine N. El-Glaly" REJECTED_PLAN, so
# candidate 5 must NOT be used. The default depends on the git-ignored Phase 8
# export (SC_OPS_SMOKE_EXPORT_DIR default below); the test cancels where that
# export is absent, and a different or regenerated export can change the name.
# Then rerun that test and pass the name its SMOKE-NAME line prints. This
# script cannot read the Parquet export, so it cannot check the name itself.
# Any outcome other than ANSWERED is a failed check (CHECK query-outcome
# FAIL, exit 5), never a pass.
#
# ------------------------------------------------------------ cloud mode
# Read-only: AWS describe-* and list-* calls only (plus sts
# get-caller-identity for the account guard), and `terraform output`, which
# reads names already in state. Nothing is created, changed or deleted.
# Bounds (scripts/lib/aws-bounds.sh, Phase 13 repair round 1, T1-M3): every
# aws call has a 10 s connect and a 30 s read timeout per attempt and at most
# 3 attempts (all calls here are reads); AWS behaviour UNVERIFIED offline.
# Steps: 1 preflight  2 read outputs  3 ecs service and revision  4 ecr image
#        5 dynamodb tables  6 s3 buckets  7 s3 vectors  8 workflow
#        9 optional neptune and emr  10 http check (SKIP)
# NO HTTP check in cloud mode: no load balancer or ingress exists, and the
# ECS task has no export and no configuration file (services_container_command
# is empty), so a started task exits 2 (infra/terraform/README.md, "Runtime
# compute"). The http-check step always prints SKIP and never reports a pass.
# Every check runs; the script exits non-zero if any check failed.
#
# Arguments
#   --local                    local container mode (default: cloud mode)
#   --researcher-name <name>   local mode only; default "Mustafa Bilgic 0001"
#                              (see above)
#   --expect-sha <40-hex>      cloud: expected image tag (default HEAD);
#                              local: if given, the image revision label must
#                              equal it (a CHECK); if not given, the label is
#                              only printed (a dirty build is <sha>-dirty)
#
# Configuration (environment variables; names only; prefix SC_OPS_ because the
# core configuration loader refuses unknown SCHOLARCHAIN_* names, repair 1 F6)
#   local mode:
#   SC_OPS_LOCAL_IMAGE            default scholarchain-services:local
#   SC_OPS_SMOKE_EXPORT_DIR       default <repo>/target/phase8-spark/dblp-1000/analytics/v1
#                                 (absolute; no empty, . or .. segments; none of
#                                 = , \ ? # @ : whitespace or control characters;
#                                 the --uri-prefix-map <from> rules, report 08)
#   SC_OPS_SMOKE_SPARK_RUN        default run-8d1e2f3a-0301-4000-8000-000000000301
#   SC_OPS_SMOKE_CONFIG_FILE      default <repo>/modules/services/container/scholarchain-local.conf
#   SC_OPS_SMOKE_RESEARCHER_NAME  same as --researcher-name (the argument wins);
#                                 default "Mustafa Bilgic 0001"
#   SC_OPS_SMOKE_HOST_PORT        default 18080 (1024..65535; 18080 rather than
#                                 8080 so a local service on 8080 does not clash)
#   SC_OPS_SMOKE_START_TIMEOUT    seconds to wait for /healthz, default 180,
#                                 30..600 (JVM start plus loading the 1k export;
#                                 an assumption, never measured in a container)
#   SC_OPS_SMOKE_HTTP_TIMEOUT     seconds per HTTP request, default 30, 5..120
#                                 (the local conf's synchronous budget is
#                                 15000 ms, operations.synchronousDeadlineMs)
#   SC_OPS_SMOKE_RUN_DIR          default <repo>/target/smoke-runs; must be under
#                                 <repo>/target/
#   cloud mode:
#   SC_OPS_AWS_REGION       default us-east-2
#   SC_OPS_AWS_PROFILE_VAR  NAME of the variable holding the AWS profile
#                           (default AWS_PROFILE); the value is never printed.
#                           A read-only profile is enough.
#   SC_OPS_TF_DIR           default <repo>/infra/terraform/environments/course
#   TF_VAR_allowed_account_ids    if set, the caller account must be in it
#                                 (advisory here: this script changes nothing)
#
# Usage
#   scripts/smoke-test.sh --local [--researcher-name "<display name>"]
#   scripts/smoke-test.sh [--expect-sha <40-hex>]
#
# Exit codes: 0 every check passed; 1 unexpected command failure (the
# command's own code is printed); 2 refused (arguments, configuration);
# 3 local prerequisite missing (Docker daemon not reachable, local image
# absent, fixture export or configuration file absent, fixture manifests that
# point outside the export); 5 one or more checks failed (each printed as
# CHECK ... FAIL).

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="smoke-test.sh"
SC_TOTAL=10
SC_STEP_NO=0
SC_STEP_NAME="startup"
SC_FAILED_CHECKS=0
SC_PASSED_CHECKS=0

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

# Phase 13 repair round 1 (T1-M3): the shared AWS CLI bounds for cloud mode
# (local mode makes no aws call). Every `aws` call goes through its aws().
SC_LIB_BOUNDS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/aws-bounds.sh"
[ -f "$SC_LIB_BOUNDS" ] || sc_fail "scripts/lib/aws-bounds.sh not found" 2
# shellcheck source=/dev/null
. "$SC_LIB_BOUNDS"

# Phase 13 (B-13): sed block-buffers into a pipe. `-u` (unbuffered) is
# accepted by the macOS sed (observed 2026-11-13: `sed -u -E` ran,
# target/phase13-logs/r1-infra/probes.log) and by GNU sed (documented); it is
# used only when this probe shows the local sed accepts it, so no sed without
# -u is broken.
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

sc_check_pass() {
  printf 'CHECK %s PASS %s\n' "$1" "$2"
  SC_PASSED_CHECKS=$((SC_PASSED_CHECKS + 1))
}
sc_check_fail() {
  printf 'CHECK %s FAIL %s\n' "$1" "$2" >&2
  SC_FAILED_CHECKS=$((SC_FAILED_CHECKS + 1))
}

sc_repo_root() {
  # Round 4 (B-10): the repository is the one this script lives in; a different
  # current directory (another clone) is refused, so the checks, the build and
  # the classifier always belong to the same tree.
  # Phase 13 (F5): outside any git work tree `git rev-parse` fails; that is
  # refused here (exit 2) instead of running `cd ""`.
  local top=""
  SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
  top="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || top=""
  [ -n "$top" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
  SC_REPO_ROOT="$(cd "$top" && pwd -P)"
  [ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
}

sc_is_uint() {
  case "$1" in
    '' | *[!0-9]* | 0[0-9]*) return 1 ;;
  esac
  return 0
}

sc_bounded_int() {
  # $1 variable label, $2 value, $3 min, $4 max
  sc_is_uint "$2" || sc_fail "$1 must be a positive integer without a leading zero" 2
  if [ "$2" -lt "$3" ] || [ "$2" -gt "$4" ]; then
    sc_fail "$1 is $2, outside $3..$4" 2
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
SC_MODE="cloud"
SC_EXPECT_SHA=""
SC_RESEARCHER_NAME="${SC_OPS_SMOKE_RESEARCHER_NAME:-}"
SC_RESEARCHER_NAME_GIVEN="false"
# Local-mode default (header, "The researcher name"): first ANSWERED candidate
# of the Phase 8 export, per the SMOKE-NAME line of the BindAndStartSpec test.
readonly SC_DEFAULT_RESEARCHER_NAME="Mustafa Bilgic 0001"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --expect-sha) [ "$#" -ge 2 ] || sc_fail "--expect-sha needs a value" 2; SC_EXPECT_SHA="$2"; shift 2 ;;
    --local) SC_MODE="local"; shift ;;
    --researcher-name) [ "$#" -ge 2 ] || sc_fail "--researcher-name needs a value" 2; SC_RESEARCHER_NAME="$2"; SC_RESEARCHER_NAME_GIVEN="true"; shift 2 ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done
if [ -n "$SC_EXPECT_SHA" ]; then
  case "$SC_EXPECT_SHA" in
    *[!0-9a-f]*) sc_fail "expected SHA must be lowercase hex" 2 ;;
  esac
  [ "${#SC_EXPECT_SHA}" -eq 40 ] || sc_fail "expected SHA must be 40 characters" 2
fi

if [ "$SC_MODE" = "local" ]; then
  # ============================================================ LOCAL MODE
  SC_TOTAL=9
  SC_CONTAINER_ID=""
  SC_RECORD_DIR=""
  SC_LOCAL_QUERY_TOKEN=""
  SC_LOCAL_READ_TOKEN=""
  readonly SC_GRAPH_POLICY="graph-v1-er-researcher-v1"
  readonly SC_UNKNOWN_EVIDENCE="ev:0000000000000000000000000000000000000000000000000000000000000000"

  sc_local_cleanup() {
    # EXIT trap: copy the container log, then remove ONLY the container this
    # run started (by the ID `docker run -d` printed). Never fails the exit.
    trap - ERR
    set +e
    if [ -n "$SC_CONTAINER_ID" ]; then
      if [ -n "$SC_RECORD_DIR" ] && [ -d "$SC_RECORD_DIR" ]; then
        docker logs "$SC_CONTAINER_ID" >"${SC_RECORD_DIR}/container.log" 2>&1
      fi
      if docker rm -f "$SC_CONTAINER_ID" >/dev/null 2>&1; then
        printf 'container %s stopped and removed\n' "${SC_CONTAINER_ID:0:12}"
      else
        printf 'WARNING: could not remove container %s; remove it by hand (docker rm -f %s)\n' \
          "${SC_CONTAINER_ID:0:12}" "${SC_CONTAINER_ID:0:12}" >&2
      fi
      SC_CONTAINER_ID=""
    fi
  }
  trap 'sc_local_cleanup' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM

  sc_adopt_partial_container() {
    # Phase 13 repair round 1 (T1-m4): `docker run -d` failed or printed no
    # ID; Docker may already have created the container (UNVERIFIED). Take
    # its ID only if exactly one container carries this run's unique label,
    # so the EXIT trap removes it BY ID; never remove by name or by a match
    # of more than one.
    local ids="" count=0
    ids="$(trap - ERR; docker ps -a --no-trunc --filter "label=org.scholarchain.smoke-run=${SC_CONTAINER_NAME}" --format '{{.ID}}' 2>/dev/null)" || ids=""
    if [ -n "$ids" ]; then count="$(printf '%s\n' "$ids" | grep -c . || true)"; fi
    if [ "$count" = "1" ] && printf '%s' "$ids" | grep -Eq '^[0-9a-f]{64}$'; then
      SC_CONTAINER_ID="$ids"
      printf 'container %s (%s) exists although docker run failed; the exit trap removes it by that ID\n' \
        "$SC_CONTAINER_NAME" "${SC_CONTAINER_ID:0:12}" >&2
    elif [ "$count" = "0" ]; then
      printf 'no container labelled org.scholarchain.smoke-run=%s exists; nothing to remove\n' "$SC_CONTAINER_NAME" >&2
    else
      printf 'WARNING: %s container(s) carry the label org.scholarchain.smoke-run=%s; none is removed. Inspect them by hand: docker ps -a --filter label=org.scholarchain.smoke-run=%s\n' \
        "$count" "$SC_CONTAINER_NAME" "$SC_CONTAINER_NAME" >&2
    fi
  }

  sc_new_token() {
    # 32 random bytes as 64 lowercase hex characters; od reads exactly 32
    # bytes, so no writer is cut off by SIGPIPE under pipefail.
    od -An -N32 -tx1 /dev/urandom | tr -d ' \n'
  }

  sc_http() {
    # $1 method  $2 path  $3 token kind (query, read or none)  $4 body file or ""
    # $5 Idempotency-Key or "". Sets SC_HTTP_CODE (000 when curl itself
    # failed); the body is in ${SC_WORK}/body.json, headers in ${SC_WORK}/headers.txt.
    local method="$1" path="$2" kind="$3" body="$4" key="$5" token=""
    local -a args
    args=(-sS --max-time "$SC_HTTP_TIMEOUT" -o "${SC_WORK}/body.json" -D "${SC_WORK}/headers.txt"
      -w '%{http_code}' -X "$method")
    [ -z "$key" ] || args+=(-H "Idempotency-Key: ${key}")
    [ -z "$body" ] || args+=(-H 'Content-Type: application/json' --data-binary "@${body}")
    args+=("${SC_BASE_URL}${path}")
    case "$kind" in
      query) token="$SC_LOCAL_QUERY_TOKEN" ;;
      read) token="$SC_LOCAL_READ_TOKEN" ;;
      none) token="" ;;
      *) sc_fail "internal: unknown token kind" 1 ;;
    esac
    : >"${SC_WORK}/body.json"
    : >"${SC_WORK}/headers.txt"
    if [ -n "$token" ]; then
      # The header reaches curl on stdin (-K -), never in its argument list.
      SC_HTTP_CODE="$(
        trap - ERR
        printf 'header = "Authorization: Bearer %s"\n' "$token" | curl -q -K - "${args[@]}"
      )" || SC_HTTP_CODE="000"
    else
      SC_HTTP_CODE="$(
        trap - ERR
        curl -q "${args[@]}"
      )" || SC_HTTP_CODE="000"
    fi
    case "$SC_HTTP_CODE" in
      [0-9][0-9][0-9]) ;;
      *) SC_HTTP_CODE="000" ;;
    esac
  }

  sc_header_value() {
    # $1 header name (case-insensitive); prints the value of the first match.
    tr -d '\r' <"${SC_WORK}/headers.txt" | awk -v h="$1" '
      { name = tolower($0); sub(/:.*/, "", name) }
      name == tolower(h) { v = $0; sub(/^[^:]*:[ \t]*/, "", v); print v; exit }'
  }

  sc_body_jq() {
    # $1 jq program; exit status of jq -e on the last body.
    jq -e "$1" "${SC_WORK}/body.json" >/dev/null 2>&1
  }

  sc_local_finish() {
    # Writes the record and exits 0 or 5.
    if [ -n "$SC_RECORD_DIR" ] && [ -d "$SC_RECORD_DIR" ]; then
      {
        printf 'mode=local\n'
        printf 'started_utc=%s\n' "$SC_STARTED"
        printf 'ended_utc=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
        printf 'git_sha=%s\n' "$SC_GIT_SHA"
        printf 'tree_state=%s\n' "$SC_TREE_STATE"
        printf 'image=%s\n' "$SC_LOCAL_IMAGE"
        printf 'image_id=%s\n' "${SC_IMAGE_ID:-}"
        printf 'image_revision_label=%s\n' "${SC_IMAGE_LABEL:-}"
        printf 'export_dir=%s\n' "$SC_EXPORT_DIR_SHOWN"
        printf 'container_export_dir=%s\n' "${SC_CONTAINER_LOAD_DIR:-}"
        printf 'spark_run=%s\n' "$SC_SPARK_RUN"
        printf 'question=%s\n' "${SC_QUESTION:-}"
        printf 'query_id=%s\njob_id=%s\noutcome=%s\n' "${SC_QUERY_ID:-}" "${SC_JOB_ID:-}" "${SC_OUTCOME:-}"
        printf 'evidence_id=%s\n' "${SC_EVIDENCE_ID:-}"
        printf 'checks_passed=%s\nchecks_failed=%s\n' "$SC_PASSED_CHECKS" "$SC_FAILED_CHECKS"
        printf 'http_check=RUN (local container)\n'
        printf 'cloud_calls=0\n'
      } >"${SC_RECORD_DIR}/smoke-record.txt"
      printf 'smoke record: %s/smoke-record.txt\n' "$SC_RECORD_DIR"
    fi
    sc_local_cleanup
    if [ "$SC_FAILED_CHECKS" -ne 0 ]; then
      printf 'SCHOLARCHAIN RESULT %s FAIL exit=5 mode=local failed_checks=%s passed_checks=%s\n' \
        "$SC_SCRIPT" "$SC_FAILED_CHECKS" "$SC_PASSED_CHECKS" >&2
      exit 5
    fi
    printf 'SCHOLARCHAIN RESULT %s OK exit=0 mode=local failed_checks=0 passed_checks=%s\n' "$SC_SCRIPT" "$SC_PASSED_CHECKS"
    exit 0
  }

  # ---------------------------------------------------------- 1 preflight
  sc_step 1 preflight
  for tool in git docker curl jq od uuidgen awk; do
    command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
  done
  sc_repo_root
  SC_STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"
  if [ -n "$(git -C "$SC_REPO_ROOT" status --porcelain)" ]; then SC_TREE_STATE="dirty"; else SC_TREE_STATE="clean"; fi
  # Phase 13 (a3b): the default applies in local mode only, so cloud mode still
  # refuses any given name. An explicitly empty --researcher-name is refused.
  if [ "$SC_RESEARCHER_NAME_GIVEN" = "true" ] && [ -z "$SC_RESEARCHER_NAME" ]; then
    sc_fail "--researcher-name must not be empty; omit it to use the default \"${SC_DEFAULT_RESEARCHER_NAME}\"" 2
  fi
  [ -n "$SC_RESEARCHER_NAME" ] || SC_RESEARCHER_NAME="$SC_DEFAULT_RESEARCHER_NAME"
  case "$SC_RESEARCHER_NAME" in
    *[[:cntrl:]]*) sc_fail "--researcher-name must not contain control characters" 2 ;;
  esac
  [ "${#SC_RESEARCHER_NAME}" -le 200 ] || sc_fail "--researcher-name is longer than 200 characters" 2
  SC_LOCAL_IMAGE="${SC_OPS_LOCAL_IMAGE:-scholarchain-services:local}"
  case "$SC_LOCAL_IMAGE" in
    '' | -* | *[!A-Za-z0-9._:/@-]*) sc_fail "SC_OPS_LOCAL_IMAGE is not a plain image reference" 2 ;;
  esac
  SC_EXPORT_DIR="${SC_OPS_SMOKE_EXPORT_DIR:-${SC_REPO_ROOT}/target/phase8-spark/dblp-1000/analytics/v1}"
  case "$SC_EXPORT_DIR" in
    /*) ;;
    *) sc_fail "SC_OPS_SMOKE_EXPORT_DIR must be absolute (the load manifests hold absolute paths, and it is the <from> of --uri-prefix-map)" 2 ;;
  esac
  case "/${SC_EXPORT_DIR}/" in
    */../* | */./*) sc_fail "SC_OPS_SMOKE_EXPORT_DIR must not contain . or .. path segments" 2 ;;
  esac
  case "$SC_EXPORT_DIR" in
    *:* | *,* | *[[:cntrl:]]*) sc_fail "SC_OPS_SMOKE_EXPORT_DIR must not contain ':' ',' or control characters (docker -v syntax)" 2 ;;
  esac
  # Phase 13 (a3d): the export path is also the <from> side of
  # `--uri-prefix-map <host export dir>=/fixture`, so it must meet the rules of
  # UriPrefixMap.pathError (report 08). A path that breaks one is refused here,
  # never worked around (no copy, no rename, no symlink).
  case "$SC_EXPORT_DIR" in
    *=* | *\\* | *'?'*| *'#'* | *@* | *[[:space:]]*)
      sc_fail "SC_OPS_SMOKE_EXPORT_DIR must not contain '=' '\\' '?' '#' '@' or whitespace (it is the <from> of Main --uri-prefix-map, which refuses them); move the export to a plain path" 2 ;;
  esac
  SC_EXPORT_DIR="${SC_EXPORT_DIR%/}"
  case "$SC_EXPORT_DIR" in
    '' | *//*) sc_fail "SC_OPS_SMOKE_EXPORT_DIR must not be / and must not contain an empty path segment (//) (Main --uri-prefix-map refuses both)" 2 ;;
  esac
  [ "${#SC_EXPORT_DIR}" -le 4096 ] ||
    sc_fail "SC_OPS_SMOKE_EXPORT_DIR is longer than 4096 characters (the Main --uri-prefix-map limit)" 2
  # The one-level container mount target (one-level targets were observed to
  # work on Docker Desktop for macOS; the host absolute path was not).
  readonly SC_FIXTURE_MOUNT="/fixture"
  case "$SC_EXPORT_DIR" in
    "${SC_REPO_ROOT}/"*) SC_EXPORT_DIR_SHOWN="<repo>/${SC_EXPORT_DIR#"${SC_REPO_ROOT}/"}" ;;
    *) SC_EXPORT_DIR_SHOWN="$SC_EXPORT_DIR" ;;
  esac
  SC_SPARK_RUN="${SC_OPS_SMOKE_SPARK_RUN:-run-8d1e2f3a-0301-4000-8000-000000000301}"
  printf '%s' "$SC_SPARK_RUN" | grep -Eq '^run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' ||
    sc_fail "SC_OPS_SMOKE_SPARK_RUN must be run-<lowercase version 4 UUID>" 2
  SC_CONFIG_FILE="${SC_OPS_SMOKE_CONFIG_FILE:-${SC_REPO_ROOT}/modules/services/container/scholarchain-local.conf}"
  case "$SC_CONFIG_FILE" in
    /*) ;;
    *) SC_CONFIG_FILE="$(pwd -P)/${SC_CONFIG_FILE}" ;;
  esac
  case "$SC_CONFIG_FILE" in
    *:* | *,* | *[[:cntrl:]]*) sc_fail "SC_OPS_SMOKE_CONFIG_FILE must not contain ':' ',' or control characters" 2 ;;
  esac
  SC_HOST_PORT="${SC_OPS_SMOKE_HOST_PORT:-18080}"
  sc_bounded_int SC_OPS_SMOKE_HOST_PORT "$SC_HOST_PORT" 1024 65535
  SC_START_TIMEOUT="${SC_OPS_SMOKE_START_TIMEOUT:-180}"
  sc_bounded_int SC_OPS_SMOKE_START_TIMEOUT "$SC_START_TIMEOUT" 30 600
  SC_HTTP_TIMEOUT="${SC_OPS_SMOKE_HTTP_TIMEOUT:-30}"
  sc_bounded_int SC_OPS_SMOKE_HTTP_TIMEOUT "$SC_HTTP_TIMEOUT" 5 120
  SC_RUN_ROOT="${SC_OPS_SMOKE_RUN_DIR:-${SC_REPO_ROOT}/target/smoke-runs}"
  case "$SC_RUN_ROOT" in
    /*) ;;
    *) SC_RUN_ROOT="$(pwd -P)/${SC_RUN_ROOT}" ;;
  esac
  case "/${SC_RUN_ROOT}/" in
    */../* | */./*) sc_fail "SC_OPS_SMOKE_RUN_DIR must not contain . or .. path segments" 2 ;;
  esac
  case "${SC_RUN_ROOT}/" in
    "${SC_REPO_ROOT}/target/"*) ;;
    *) sc_fail "SC_OPS_SMOKE_RUN_DIR must be under ${SC_REPO_ROOT}/target/" 2 ;;
  esac
  SC_BASE_URL="http://127.0.0.1:${SC_HOST_PORT}"
  printf 'mode: local (no AWS contact)\ngit sha: %s (tree %s)\nimage: %s\nexport: %s\nspark run: %s\nhost port: 127.0.0.1:%s\n' \
    "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_LOCAL_IMAGE" "$SC_EXPORT_DIR_SHOWN" "$SC_SPARK_RUN" "$SC_HOST_PORT"
  sc_ok

  # -------------------------------------------------- 2 local prerequisites
  sc_step 2 local-prerequisites
  docker info >/dev/null 2>&1 ||
    sc_fail "the Docker daemon is not reachable (docker info failed); start Docker and rerun" 3
  docker image inspect "$SC_LOCAL_IMAGE" >/dev/null 2>&1 ||
    sc_fail "local image ${SC_LOCAL_IMAGE} not found; build it with scripts/package.sh (or sbt dockerLocal)" 3
  SC_IMAGE_ID="$(docker image inspect --format '{{.Id}}' "$SC_LOCAL_IMAGE")"
  SC_IMAGE_LABEL="$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$SC_LOCAL_IMAGE" 2>/dev/null || true)"
  [ -d "$SC_EXPORT_DIR" ] ||
    sc_fail "fixture export not found: ${SC_EXPORT_DIR_SHOWN} (it is git-ignored; a clean clone does not have it; spark-engineer writes it)" 3
  SC_LOAD_DIR="${SC_EXPORT_DIR}/_load/graph=${SC_GRAPH_POLICY}/run=${SC_SPARK_RUN}"
  for m in s3-load-manifest.json dynamodb-load-manifest.json neptune-load-manifest.json; do
    [ -f "${SC_LOAD_DIR}/${m}" ] ||
      sc_fail "fixture load manifest missing: _load/graph=${SC_GRAPH_POLICY}/run=${SC_SPARK_RUN}/${m} under the export" 3
  done
  # Phase 13 (a3d): this is also the precondition of the mapping. Main
  # --uri-prefix-map <host export dir>=/fixture refuses to start unless EVERY
  # S3-manifest table path is under <host export dir>/ and its remainder holds
  # no . or .. segment (UriPrefixMap.mapTables); a path that is not a string
  # counts as outside. So exit 3 here means the mapped container would refuse.
  SC_OUTSIDE="$(jq -r --arg d "${SC_EXPORT_DIR}/" '[.tables[]?.uri
    | select((type != "string") or (startswith($d) | not)
      or (.[($d | length):] | split("/") | any(. == "." or . == "..")))] | length' "${SC_LOAD_DIR}/s3-load-manifest.json")"
  [ "$SC_OUTSIDE" = "0" ] ||
    sc_fail "${SC_OUTSIDE} table path(s) in s3-load-manifest.json are outside the export directory (an export written on another machine or at another path); --uri-prefix-map <export>=${SC_FIXTURE_MOUNT} cannot map them, so the container cannot see them" 3
  [ -f "$SC_CONFIG_FILE" ] || sc_fail "configuration file not found: ${SC_CONFIG_FILE}" 3
  printf 'image id: %s\nimage revision label: %s\n' "$SC_IMAGE_ID" "${SC_IMAGE_LABEL:-<none>}"
  SC_BEFORE=$SC_FAILED_CHECKS
  if [ -n "$SC_EXPECT_SHA" ]; then
    if [ "$SC_IMAGE_LABEL" = "$SC_EXPECT_SHA" ]; then
      sc_check_pass image-revision "label equals ${SC_EXPECT_SHA}"
    else
      sc_check_fail image-revision "label '${SC_IMAGE_LABEL}', expected ${SC_EXPECT_SHA}"
    fi
  elif [ "$SC_IMAGE_LABEL" = "$SC_GIT_SHA" ]; then
    printf 'NOTE: the image revision label equals HEAD\n'
  else
    printf 'NOTE: the image revision label is not HEAD %s (a dirty or older build); not a check without --expect-sha\n' "$SC_GIT_SHA"
  fi
  SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
  # Finding T1-i1: the nearest existing ancestor is resolved and checked
  # before mkdir -p, so no directory is created through a symbolic link
  # outside target/.
  SC_ANCESTOR="$SC_RUN_ROOT"
  while [ ! -d "$SC_ANCESTOR" ]; do SC_ANCESTOR="$(dirname "$SC_ANCESTOR")"; done
  SC_ANCESTOR="$(cd "$SC_ANCESTOR" && pwd -P)"
  case "${SC_ANCESTOR}/" in
    "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
    *) sc_fail "SC_OPS_SMOKE_RUN_DIR resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
  esac
  mkdir -p "$SC_RUN_ROOT"
  SC_RUN_ROOT="$(cd "$SC_RUN_ROOT" && pwd -P)"
  case "${SC_RUN_ROOT}/" in
    "${SC_REPO_ROOT}/target/"*) ;;
    *) sc_fail "SC_OPS_SMOKE_RUN_DIR resolves outside ${SC_REPO_ROOT}/target/" 2 ;;
  esac
  SC_RECORD_DIR="${SC_RUN_ROOT}/local-${SC_STAMP}-$$"
  mkdir "$SC_RECORD_DIR"
  SC_WORK="${SC_RECORD_DIR}/http"
  mkdir "$SC_WORK"
  printf 'record directory: %s\n' "$SC_RECORD_DIR"
  sc_step_end "$SC_BEFORE"

  # ------------------------------------------------------ 3 start container
  sc_step 3 start-container
  SC_BEFORE=$SC_FAILED_CHECKS
  SC_LOCAL_QUERY_TOKEN="$(sc_new_token)"
  SC_LOCAL_READ_TOKEN="$(sc_new_token)"
  for t in "$SC_LOCAL_QUERY_TOKEN" "$SC_LOCAL_READ_TOKEN"; do
    case "$t" in
      *[!0-9a-f]*) sc_fail "internal: generated token is not hex" 1 ;;
    esac
    [ "${#t}" -eq 64 ] || sc_fail "internal: generated token is not 64 characters" 1
  done
  [ "$SC_LOCAL_QUERY_TOKEN" != "$SC_LOCAL_READ_TOKEN" ] || sc_fail "internal: the two generated tokens are equal" 1
  SC_CONTAINER_NAME="scholarchain-smoke-${SC_STAMP}-$$"
  # Phase 13 (a3d): the export is mounted read-only at the one-level path
  # /fixture, NOT at its host absolute path (that recipe was observed to fail on
  # Docker Desktop for macOS, report 07). --export-dir is the container path of
  # the load directory (Main does not map it); --uri-prefix-map maps the host
  # table paths in the manifests onto /fixture in memory (report 08). The
  # manifests and their sidecars are not touched.
  SC_CONTAINER_LOAD_DIR="${SC_FIXTURE_MOUNT}/_load/graph=${SC_GRAPH_POLICY}/run=${SC_SPARK_RUN}"
  SC_URI_PREFIX_MAP="${SC_EXPORT_DIR}=${SC_FIXTURE_MOUNT}"
  printf 'container mount: %s -> %s (read-only)\ncontainer export dir: %s\n' \
    "$SC_EXPORT_DIR_SHOWN" "$SC_FIXTURE_MOUNT" "$SC_CONTAINER_LOAD_DIR"
  # Token VALUES reach docker only through its own environment (prefix
  # assignment); the argument list holds the variable NAMES only.
  SC_RUN_OUT="$(
    trap - ERR
    SC_API_QUERY_TOKEN="$SC_LOCAL_QUERY_TOKEN" SC_API_READ_TOKEN="$SC_LOCAL_READ_TOKEN" \
      docker run -d --pull never --name "$SC_CONTAINER_NAME" \
      --label "org.scholarchain.smoke-run=${SC_CONTAINER_NAME}" \
      --memory 1024m --cpus 1 \
      -p "127.0.0.1:${SC_HOST_PORT}:8080" \
      -v "${SC_EXPORT_DIR}:${SC_FIXTURE_MOUNT}:ro" \
      -v "${SC_CONFIG_FILE}:/config/scholarchain-local.conf:ro" \
      -e SCHOLARCHAIN_CONFIG_FILE=/config/scholarchain-local.conf \
      -e SC_API_QUERY_TOKEN -e SC_API_READ_TOKEN \
      "$SC_LOCAL_IMAGE" \
      --export-dir "$SC_CONTAINER_LOAD_DIR" --uri-prefix-map "$SC_URI_PREFIX_MAP" \
      --spark-run "$SC_SPARK_RUN" --port 8080 \
      --bind-host 0.0.0.0 --allow-non-loopback-bind 2>&1
  )" || {
    printf '%s\n' "$SC_RUN_OUT" >&2
    sc_check_fail container-start "docker run failed (output above) for container ${SC_CONTAINER_NAME}; is host port ${SC_HOST_PORT} free?"
    sc_adopt_partial_container
    sc_step_end "$SC_BEFORE"
    sc_local_finish
  }
  SC_CONTAINER_ID="$(printf '%s\n' "$SC_RUN_OUT" | tail -n 1)"
  if ! printf '%s' "$SC_CONTAINER_ID" | grep -Eq '^[0-9a-f]{64}$'; then
    printf '%s\n' "$SC_RUN_OUT" >&2
    SC_CONTAINER_ID=""
    sc_check_fail container-start "docker run printed no container ID (output above) for container ${SC_CONTAINER_NAME}"
    sc_adopt_partial_container
    sc_step_end "$SC_BEFORE"
    sc_local_finish
  fi
  sc_check_pass container-start "${SC_CONTAINER_NAME} (${SC_CONTAINER_ID:0:12}) on 127.0.0.1:${SC_HOST_PORT}"
  sc_step_end "$SC_BEFORE"

  # ------------------------------------------------ 4 health and readiness
  sc_step 4 health-readiness
  SC_BEFORE=$SC_FAILED_CHECKS
  SC_DEADLINE=$(($(date +%s) + SC_START_TIMEOUT))
  SC_HEALTHY="false"
  while :; do
    sc_http GET /healthz none "" ""
    if [ "$SC_HTTP_CODE" = "200" ]; then SC_HEALTHY="true"; break; fi
    SC_RUNNING="$(trap - ERR; docker inspect --format '{{.State.Running}}' "$SC_CONTAINER_ID" 2>/dev/null)" || SC_RUNNING="unknown"
    if [ "$SC_RUNNING" != "true" ]; then
      sc_check_fail healthz "the container stopped before /healthz answered (log: container.log in the record directory)"
      break
    fi
    if [ "$(date +%s)" -ge "$SC_DEADLINE" ]; then
      sc_check_fail healthz "no 200 from /healthz within ${SC_START_TIMEOUT} s (last status ${SC_HTTP_CODE})"
      break
    fi
    sleep 2
  done
  if [ "$SC_HEALTHY" != "true" ]; then
    sc_step_end "$SC_BEFORE"
    sc_local_finish
  fi
  if sc_body_jq '.status == "ok"'; then
    sc_check_pass healthz "200 {\"status\":\"ok\"}"
  else
    sc_check_fail healthz "200 but the body is not {\"status\":\"ok\"}"
  fi
  sc_http GET /readyz none "" ""
  if [ "$SC_HTTP_CODE" = "200" ]; then
    sc_check_pass readyz "200"
  else
    sc_check_fail readyz "status ${SC_HTTP_CODE}, expected 200"
  fi
  sc_step_end "$SC_BEFORE"

  # --------------------------------------------- 5 bounded researcher query
  sc_step 5 bounded-query
  SC_BEFORE=$SC_FAILED_CHECKS
  SC_QUESTION="How many coauthors does ${SC_RESEARCHER_NAME} have?"
  SC_BODY_FILE="${SC_RECORD_DIR}/query-request.json"
  jq -n --arg q "$SC_QUESTION" '{question: $q}' >"$SC_BODY_FILE"
  SC_IDEM_KEY="$(uuidgen | tr 'A-F' 'a-f')"
  printf 'question: %s\n' "$SC_QUESTION"
  sc_http POST /v1/query query "$SC_BODY_FILE" "$SC_IDEM_KEY"
  cp "${SC_WORK}/body.json" "${SC_RECORD_DIR}/query-response.json"
  SC_QUERY_ID=""
  SC_JOB_ID=""
  SC_OUTCOME=""
  SC_EVIDENCE_HREF=""
  SC_EVIDENCE_ID=""
  if [ "$SC_HTTP_CODE" = "200" ]; then
    sc_check_pass query-status "200"
    SC_QUERY_ID="$(jq -r '.queryId // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    SC_JOB_ID="$(jq -r '.jobId // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    SC_OUTCOME="$(jq -r '.outcome // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    if [ "$SC_OUTCOME" = "ANSWERED" ]; then
      sc_check_pass query-outcome "ANSWERED (query ${SC_QUERY_ID}, job ${SC_JOB_ID})"
    else
      sc_check_fail query-outcome "outcome '${SC_OUTCOME}', expected ANSWERED; use the name of the SMOKE-NAME line of the BindAndStartSpec test for this export (script header)"
    fi
    if sc_body_jq '(.answer.claims | length) > 0 and all(.answer.claims[]; (.evidenceIds | length) > 0 and (.provenance.sources | length) > 0 and (.provenance.pipelineRunId | startswith("run-")))'; then
      sc_check_pass query-claims "$(jq -r '.answer.claims | length' "${SC_WORK}/body.json") claim(s), each with evidence IDs and provenance"
    else
      sc_check_fail query-claims "no claims, or a claim without evidence IDs, provenance sources or a run-* pipelineRunId"
    fi
    SC_EVIDENCE_HREF="$(jq -r '.evidence[0].href // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    SC_EVIDENCE_ID="$(jq -r '.evidence[0].evidenceId // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    if printf '%s' "$SC_EVIDENCE_HREF" | grep -Eq '^/v1/evidence/ev:[0-9a-f]{64}$' &&
      [ "$SC_EVIDENCE_HREF" = "/v1/evidence/${SC_EVIDENCE_ID}" ]; then
      sc_check_pass query-evidence-link "${SC_EVIDENCE_ID}"
    else
      sc_check_fail query-evidence-link "no evidence link of the form /v1/evidence/ev:<64 hex> in the answer"
      SC_EVIDENCE_HREF=""
    fi
  else
    sc_check_fail query-status "status ${SC_HTTP_CODE}, expected 200 (body in query-response.json)"
  fi
  sc_step_end "$SC_BEFORE"

  # ------------------------------------------------------- 6 evidence fetch
  sc_step 6 evidence-fetch
  SC_BEFORE=$SC_FAILED_CHECKS
  if [ -n "$SC_EVIDENCE_HREF" ]; then
    sc_http GET "$SC_EVIDENCE_HREF" read "" ""
    cp "${SC_WORK}/body.json" "${SC_RECORD_DIR}/evidence-response.json"
    if [ "$SC_HTTP_CODE" = "200" ] &&
      jq -e --arg id "$SC_EVIDENCE_ID" '.evidenceId == $id and .provenance != null' "${SC_WORK}/body.json" >/dev/null 2>&1; then
      sc_check_pass evidence "200 for ${SC_EVIDENCE_ID} with provenance (read token)"
    else
      sc_check_fail evidence "status ${SC_HTTP_CODE} for ${SC_EVIDENCE_ID}, or the body does not carry that evidenceId and provenance"
    fi
  else
    sc_check_fail evidence "NOT RUN: step 5 returned no evidence link"
  fi
  sc_step_end "$SC_BEFORE"

  # --------------------------------------------------------- 7 idempotency
  sc_step 7 idempotency
  SC_BEFORE=$SC_FAILED_CHECKS
  if [ -n "$SC_QUERY_ID" ]; then
    sc_http POST /v1/query query "$SC_BODY_FILE" "$SC_IDEM_KEY"
    SC_REPLAYED="$(sc_header_value Idempotent-Replayed)"
    SC_QUERY_ID2="$(jq -r '.queryId // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    SC_JOB_ID2="$(jq -r '.jobId // ""' "${SC_WORK}/body.json" 2>/dev/null || true)"
    if [ "$SC_HTTP_CODE" = "200" ] && [ "$SC_REPLAYED" = "true" ] &&
      [ "$SC_QUERY_ID2" = "$SC_QUERY_ID" ] && [ "$SC_JOB_ID2" = "$SC_JOB_ID" ]; then
      sc_check_pass idempotent-replay "same key and body: 200, Idempotent-Replayed: true, same query and job"
    else
      sc_check_fail idempotent-replay "status ${SC_HTTP_CODE}, Idempotent-Replayed '${SC_REPLAYED}', query ${SC_QUERY_ID2:-?}, job ${SC_JOB_ID2:-?}"
    fi
  else
    sc_check_fail idempotent-replay "NOT RUN: step 5 returned no queryId"
  fi
  sc_step_end "$SC_BEFORE"

  # --------------------------------------------------------- 8 error paths
  sc_step 8 error-paths
  SC_BEFORE=$SC_FAILED_CHECKS
  sc_http POST /v1/query none "$SC_BODY_FILE" "$(uuidgen | tr 'A-F' 'a-f')"
  SC_CHALLENGE="$(sc_header_value WWW-Authenticate)"
  if [ "$SC_HTTP_CODE" = "401" ] && sc_body_jq '.code == "UNAUTHENTICATED"'; then
    case "$SC_CHALLENGE" in
      Bearer*) sc_check_pass error-unauthenticated "no token: 401 UNAUTHENTICATED with a Bearer challenge" ;;
      *) sc_check_fail error-unauthenticated "401 UNAUTHENTICATED but no WWW-Authenticate: Bearer header" ;;
    esac
  else
    sc_check_fail error-unauthenticated "no token: status ${SC_HTTP_CODE}, expected 401 UNAUTHENTICATED"
  fi
  sc_http GET "/v1/evidence/${SC_UNKNOWN_EVIDENCE}" read "" ""
  if [ "$SC_HTTP_CODE" = "404" ] && sc_body_jq '.code == "EVIDENCE_NOT_FOUND"'; then
    sc_check_pass error-evidence-not-found "unknown well-formed evidence ID: 404 EVIDENCE_NOT_FOUND"
  else
    sc_check_fail error-evidence-not-found "unknown evidence ID: status ${SC_HTTP_CODE}, expected 404 EVIDENCE_NOT_FOUND"
  fi
  sc_step_end "$SC_BEFORE"

  # -------------------------------------------------------------- 9 record
  sc_step 9 record
  sc_ok
  sc_local_finish
fi

# ============================================================== CLOUD MODE
# Phase 13 repair round 1 (T1-i2): name the source of the refused value.
if [ "$SC_RESEARCHER_NAME_GIVEN" = "true" ]; then
  sc_fail "--researcher-name is for --local only; cloud mode sends no query" 2
fi
[ -z "$SC_RESEARCHER_NAME" ] ||
  sc_fail "SC_OPS_SMOKE_RESEARCHER_NAME is set in the environment, but it is read in --local mode only; unset it for cloud mode" 2

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
# Repair round 3 (R1-N2): `type -P` finds an executable FILE on PATH only.
# `command -v aws` always succeeds once scripts/lib/aws-bounds.sh has defined
# the aws() function, so it could never refuse a missing AWS CLI.
for tool in git terraform jq aws; do
  type -P "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
sc_repo_root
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
sc_aws_bounds_print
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
printf 'CHECK http SKIP NOT RUN: no load balancer or ingress exists, and the ECS task has no export or\n'
printf '  configuration file (services_container_command is empty), so the deployed service is not reachable.\n'
printf '  This script does not claim any HTTP check passed. The HTTP checks run in --local mode only.\n'
printf 'SCHOLARCHAIN STEP %s/%s %s SKIP (%s)\n' "$SC_STEP_NO" "$SC_TOTAL" "$SC_STEP_NAME" "$SC_SCRIPT"

if [ "$SC_FAILED_CHECKS" -ne 0 ]; then
  printf 'SCHOLARCHAIN RESULT %s FAIL exit=5 failed_checks=%s http_check=NOT_RUN\n' "$SC_SCRIPT" "$SC_FAILED_CHECKS" >&2
  exit 5
fi
printf 'SCHOLARCHAIN RESULT %s OK exit=0 failed_checks=0 http_check=NOT_RUN\n' "$SC_SCRIPT"
