#!/usr/bin/env bash
# ScholarChain package.sh: build the Hadoop and Spark job jars and the
# services image locally, and record their checksums, the image ID and the
# image tags derived from the Git commit SHA (spec Phase 13, script 2).
# Local only: no push, no registry login, no AWS contact.
#
# Owner: infra-engineer (stage S14). Status: AUTHORED, NOT REGISTERED
# (docs/agents.md section 8: registry EMPTY).
#
# One definition, shared conventions (no second build path):
#   - the builds are the build.sbt aliases `packageJobs` (hadoop/assembly and
#     sparkAnalytics/assembly) and `dockerLocal` (services/assembly, then a
#     local docker build tagged scholarchain-services:local with the label
#     org.opencontainers.image.revision = HEAD, `<sha>-dirty` or `unknown`);
#     scripts/deploy.sh (step 6) and scripts/run-bounded-pipeline.sh (step 6)
#     call the same aliases;
#   - the jars are the only match of scholarchain-hadoop-jobs.jar under
#     target/modules/hadoop and of scholarchain-spark-jobs.jar under
#     target/modules/sparkAnalytics (build.sbt target setting; the same
#     exactly-one rule as run-bounded-pipeline.sh, round 4 B-07);
#   - one sbt JVM at a time (docs/agents.md section 16 rule 2, the same
#     ps|grep check as deploy.sh);
#   - after the build, HEAD and the tree state must be unchanged (as in
#     run-bounded-pipeline.sh).
# Both aliases run in ONE sbt invocation (`sbt --batch packageJobs dockerLocal`).
#
# Steps: 1 preflight  2 tree state  3 build  4 jars  5 image  6 record
#
# Tree state and deployability:
#   - clean tree (git status --porcelain empty): revision = HEAD (40 hex). The
#     record says deployable=true; deploy.sh --skip-build accepts such an
#     image only while HEAD is unchanged.
#   - dirty tree: REFUSED (exit 2) unless --allow-dirty is given; then the
#     revision is <sha>-dirty, the record says deployable=false, and deploy.sh
#     refuses that image (its label is not HEAD).
#
# Image tags: the build writes scholarchain-services:local; this script adds
# the LOCAL tag scholarchain-services:<revision> (for example
# scholarchain-services:<40-hex> or scholarchain-services:<40-hex>-dirty) to
# the same image ID. Nothing is pushed. A local image has no registry digest
# until it is pushed; THIS record holds the image ID (the sha256 of the image
# configuration) and image_registry_digest=NONE, and says so. The registry
# digest is recorded elsewhere: scripts/deploy.sh reads it from ECR (ecr
# describe-images for the tag, step 7, on the push branch and on the
# already-in-ECR branch) and writes it as image_digest= into its release
# record target/releases/release-<UTC>-<sha>.txt; scripts/rollback.sh writes
# the digest of the rollback image into target/releases/rollback-<UTC>-<sha>.txt;
# scripts/archive-evidence.sh lists both as IMAGE-DIGEST lines in its INDEX.txt
# (Phase 13 repair round 1, T1-M2). Those deploy and rollback paths are
# UNOBSERVED: no cloud call has run.
#
# Record: target/packages/<revision>/package-<UTC timestamp>.txt (key=value)
# and checksums-<UTC timestamp>.sha256 (shasum format). The jars are not
# copied; the record names their repository-relative paths. No secret, account
# ID or credential is read or written.
#
# Arguments
#   --allow-dirty   package a dirty tree; the record says deployable=false
#
# Configuration (environment variables; names only): none is required.
#   SC_OPS_PACKAGE_DIR   default <repo>/target/packages; must be under <repo>/target/
#   (git and docker honour their own GIT_* and DOCKER_* variables, as in build.sbt)
#
# Prerequisites: git, sbt with a JDK 17, a running Docker daemon, shasum or
# sha256sum, jq.
#
# Usage
#   scripts/package.sh
#   scripts/package.sh --allow-dirty
#
# Exit codes: 0 packaged and recorded; 1 unexpected command failure (the
# command's own code is printed); 2 refused (arguments, missing tool, dirty
# tree without --allow-dirty, another sbt JVM, tree or HEAD changed during the
# build, not exactly one jar); 3 the Docker daemon is not reachable;
# 4 the built image's revision label is not the expected revision.

set -euo pipefail
set -o errtrace

readonly SC_SCRIPT="package.sh"
readonly SC_TOTAL=6
readonly SC_IMAGE="scholarchain-services:local"
readonly SC_IMAGE_REPO="scholarchain-services"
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

sc_sbt_running() {
  # docs/agents.md section 16 rule 2 prescribes this ps|grep check, not pgrep -f.
  # No grep -q (repair 2, N-C2): under pipefail an early grep exit can SIGPIPE ps.
  # shellcheck disable=SC2009
  ps -axo pid,command | grep '[j]ava.*sbt' >/dev/null
}

sc_one_jar() {
  # $1 sbt project id, $2 jar name. Sets SC_FOUND_JAR to the only match;
  # refuses otherwise. Called directly (not in a command substitution), so a
  # refusal exits the script with 2, not through the ERR trap.
  local dir="${SC_REPO_ROOT}/target/modules/$1" found count
  [ -d "$dir" ] || sc_fail "target/modules/$1 does not exist after the build" 2
  found="$(find "$dir" -name "$2" -type f 2>/dev/null || true)"
  count="$(printf '%s\n' "$found" | grep -c . || true)"
  [ "$count" = "1" ] ||
    sc_fail "expected exactly one $2 under target/modules/$1, found ${count} (a stale jar from an older build directory? the human removes the stale directory)" 2
  SC_FOUND_JAR="$found"
}

# --------------------------------------------------------------- arguments
SC_ALLOW_DIRTY="false"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --allow-dirty) SC_ALLOW_DIRTY="true"; shift ;;
    *) sc_fail "unknown argument: $1" 2 ;;
  esac
done

# ---------------------------------------------------------------- 1 preflight
sc_step 1 preflight
for tool in git sbt docker jq find; do
  command -v "$tool" >/dev/null 2>&1 || sc_fail "required tool not found on PATH: $tool" 2
done
command -v shasum >/dev/null 2>&1 || command -v sha256sum >/dev/null 2>&1 || sc_fail "neither shasum nor sha256sum found" 2
SC_SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SC_TOPLEVEL="$(trap - ERR; git rev-parse --show-toplevel 2>/dev/null)" || SC_TOPLEVEL=""
[ -n "$SC_TOPLEVEL" ] || sc_fail "the current directory is not inside a git work tree; run this script from inside its own repository (${SC_SCRIPT_ROOT})" 2
SC_REPO_ROOT="$(cd "$SC_TOPLEVEL" && pwd -P)"
[ "$SC_REPO_ROOT" = "$SC_SCRIPT_ROOT" ] || sc_fail "the current directory is in a different repository (${SC_REPO_ROOT}) than this script (${SC_SCRIPT_ROOT}); run it from inside its own repository" 2
SC_PACKAGE_ROOT="${SC_OPS_PACKAGE_DIR:-${SC_REPO_ROOT}/target/packages}"
case "$SC_PACKAGE_ROOT" in
  /*) ;;
  *) SC_PACKAGE_ROOT="$(pwd -P)/${SC_PACKAGE_ROOT}" ;;
esac
case "/${SC_PACKAGE_ROOT}/" in
  */../* | */./*) sc_fail "SC_OPS_PACKAGE_DIR must not contain . or .. path segments" 2 ;;
esac
case "${SC_PACKAGE_ROOT}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "SC_OPS_PACKAGE_DIR must be under ${SC_REPO_ROOT}/target/" 2 ;;
esac
if sc_sbt_running; then
  sc_fail "another sbt JVM is running; one sbt at a time (docs/agents.md section 16 rule 2)" 2
fi
docker info >/dev/null 2>&1 ||
  sc_fail "the Docker daemon is not reachable (docker info failed); start Docker and rerun. Nothing was built." 3
sc_ok

# -------------------------------------------------------------- 2 tree state
sc_step 2 tree-state
SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse --verify HEAD)"
case "$SC_GIT_SHA" in
  *[!0-9a-f]*) sc_fail "HEAD is not a lowercase hex SHA" 2 ;;
esac
[ "${#SC_GIT_SHA}" -eq 40 ] || sc_fail "HEAD SHA is not 40 characters" 2
SC_DIRTY="$(git -C "$SC_REPO_ROOT" status --porcelain)"
if [ -n "$SC_DIRTY" ]; then
  if [ "$SC_ALLOW_DIRTY" != "true" ]; then
    printf '%s\n' "$SC_DIRTY" >&2
    sc_fail "source tree is dirty (git status --porcelain above); a release package must match one commit. Commit first, or pass --allow-dirty for a NOT deployable local package" 2
  fi
  SC_TREE_STATE="dirty"
  SC_REVISION="${SC_GIT_SHA}-dirty"
  SC_DEPLOYABLE="false"
  printf 'WARNING: dirty tree; revision %s; this package is NOT deployable (deploy.sh refuses its image)\n' "$SC_REVISION" >&2
else
  SC_TREE_STATE="clean"
  SC_REVISION="$SC_GIT_SHA"
  SC_DEPLOYABLE="true"
fi
printf 'git sha: %s\ntree: %s\nrevision: %s\n' "$SC_GIT_SHA" "$SC_TREE_STATE" "$SC_REVISION"
sc_ok

# -------------------------------------------------------------------- 3 build
sc_step 3 build
SC_STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
printf 'running: sbt --batch packageJobs dockerLocal\n'
(cd "$SC_REPO_ROOT" && sbt --batch packageJobs dockerLocal </dev/null)
[ "$(git -C "$SC_REPO_ROOT" rev-parse --verify HEAD)" = "$SC_GIT_SHA" ] || sc_fail "HEAD moved during the build; refused" 2
[ "$(git -C "$SC_REPO_ROOT" status --porcelain)" = "$SC_DIRTY" ] ||
  sc_fail "the tree state changed during the build (tracked or unignored files differ); refused" 2
sc_ok

# --------------------------------------------------------------------- 4 jars
sc_step 4 jars
SC_FOUND_JAR=""
sc_one_jar hadoop scholarchain-hadoop-jobs.jar
SC_HADOOP_JAR="$SC_FOUND_JAR"
sc_one_jar sparkAnalytics scholarchain-spark-jobs.jar
SC_SPARK_JAR="$SC_FOUND_JAR"
SC_HADOOP_SHA256="$(sc_sha256 "$SC_HADOOP_JAR")"
SC_SPARK_SHA256="$(sc_sha256 "$SC_SPARK_JAR")"
SC_HADOOP_REL="${SC_HADOOP_JAR#"${SC_REPO_ROOT}/"}"
SC_SPARK_REL="${SC_SPARK_JAR#"${SC_REPO_ROOT}/"}"
printf 'hadoop jar: %s sha256 %s\nspark jar: %s sha256 %s\n' "$SC_HADOOP_REL" "$SC_HADOOP_SHA256" "$SC_SPARK_REL" "$SC_SPARK_SHA256"
sc_ok

# -------------------------------------------------------------------- 5 image
sc_step 5 image
docker image inspect "$SC_IMAGE" >/dev/null 2>&1 || sc_fail "the build did not leave ${SC_IMAGE}" 2
SC_IMAGE_ID="$(docker image inspect --format '{{.Id}}' "$SC_IMAGE")"
SC_IMAGE_ARCH="$(docker image inspect --format '{{.Architecture}}' "$SC_IMAGE")"
SC_IMAGE_CREATED="$(docker image inspect --format '{{.Created}}' "$SC_IMAGE")"
SC_LABEL="$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$SC_IMAGE" 2>/dev/null || true)"
[ "$SC_LABEL" = "$SC_REVISION" ] ||
  sc_fail "image ${SC_IMAGE} has revision label '${SC_LABEL}', expected ${SC_REVISION}; the image is not the one this run built" 4
SC_SHA_TAG="${SC_IMAGE_REPO}:${SC_REVISION}"
docker tag "$SC_IMAGE" "$SC_SHA_TAG"
[ "$(docker image inspect --format '{{.Id}}' "$SC_SHA_TAG")" = "$SC_IMAGE_ID" ] ||
  sc_fail "the tag ${SC_SHA_TAG} does not point at image ${SC_IMAGE_ID}" 2
printf 'image: %s and %s, id %s, architecture %s, revision label %s\n' "$SC_IMAGE" "$SC_SHA_TAG" "$SC_IMAGE_ID" "$SC_IMAGE_ARCH" "$SC_LABEL"
printf 'NOTE: a local image has no registry digest until it is pushed; this package record says image_registry_digest=NONE. deploy.sh writes the ECR digest as image_digest= into its release record under target/releases/ (UNOBSERVED: no deploy has run).\n'
sc_ok

# ------------------------------------------------------------------- 6 record
sc_step 6 record
SC_STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
SC_RECORD_DIR="${SC_PACKAGE_ROOT}/${SC_REVISION}"
# Finding T1-i1: the nearest existing ancestor is resolved and checked before
# mkdir -p, so no directory is created through a symbolic link outside target/.
SC_ANCESTOR="$SC_RECORD_DIR"
while [ ! -d "$SC_ANCESTOR" ]; do SC_ANCESTOR="$(dirname "$SC_ANCESTOR")"; done
SC_ANCESTOR="$(cd "$SC_ANCESTOR" && pwd -P)"
case "${SC_ANCESTOR}/" in
  "${SC_REPO_ROOT}/" | "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "the package directory resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
mkdir -p "$SC_RECORD_DIR"
SC_RECORD_DIR="$(cd "$SC_RECORD_DIR" && pwd -P)"
case "${SC_RECORD_DIR}/" in
  "${SC_REPO_ROOT}/target/"*) ;;
  *) sc_fail "the package directory resolves outside ${SC_REPO_ROOT}/target/ (symbolic link?)" 2 ;;
esac
SC_RECORD="${SC_RECORD_DIR}/package-${SC_STAMP}.txt"
SC_SUMS="${SC_RECORD_DIR}/checksums-${SC_STAMP}.sha256"
[ ! -e "$SC_RECORD" ] || sc_fail "record ${SC_RECORD} already exists" 2
{
  printf 'packaged_utc=%s\n' "$SC_STAMP"
  printf 'build_started_utc=%s\n' "$SC_STARTED"
  printf 'git_sha=%s\n' "$SC_GIT_SHA"
  printf 'tree_state=%s\n' "$SC_TREE_STATE"
  printf 'revision=%s\n' "$SC_REVISION"
  printf 'deployable=%s\n' "$SC_DEPLOYABLE"
  printf 'hadoop_jar=%s\nhadoop_jar_sha256=%s\n' "$SC_HADOOP_REL" "$SC_HADOOP_SHA256"
  printf 'spark_jar=%s\nspark_jar_sha256=%s\n' "$SC_SPARK_REL" "$SC_SPARK_SHA256"
  printf 'image=%s\nimage_sha_tag=%s\n' "$SC_IMAGE" "$SC_SHA_TAG"
  printf 'image_id=%s\n' "$SC_IMAGE_ID"
  printf 'image_architecture=%s\nimage_created=%s\n' "$SC_IMAGE_ARCH" "$SC_IMAGE_CREATED"
  printf 'image_revision_label=%s\n' "$SC_LABEL"
  printf 'image_registry_digest=NONE (local image, not pushed)\n'
} >"$SC_RECORD"
{
  printf '%s  %s\n' "$SC_HADOOP_SHA256" "$SC_HADOOP_REL"
  printf '%s  %s\n' "$SC_SPARK_SHA256" "$SC_SPARK_REL"
} >"$SC_SUMS"
printf 'package record: %s\nchecksums: %s\n' "$SC_RECORD" "$SC_SUMS"
sc_ok
printf 'SCHOLARCHAIN RESULT %s OK exit=0 revision=%s deployable=%s\n' "$SC_SCRIPT" "$SC_REVISION" "$SC_DEPLOYABLE"
