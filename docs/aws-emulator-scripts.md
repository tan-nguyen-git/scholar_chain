# AWS Emulator helper scripts: snapshots

Written 2026-11-18 by documentation-engineer (S19), on branch `phase-13`, HEAD `222e17a`. The work order dates the snapshots 2026-11-19. The system clock in the writing session read 2026-11-18, and the scripts' header also says 2026-11-19 for the state-directory layout. The date conflict is not resolved here; the sha256 values are the reliable identifier.

These are snapshots of two UNTRACKED files under `target/phase15-logs/`, a git-ignored directory. They are copied here so the work is in version control. The originals stay the source of truth for what was run. The runbook that explains them is [aws-emulator-runbook.md](aws-emulator-runbook.md).

How the copy was made:

- Each file was read in full and copied. The sha256 below is the hash of the ORIGINAL file at the time of copying (`shasum -a 256`, read-only).
- The scan for secrets found no key, token, password value or account number in either file. It did find one absolute path that contains the local username, in each file. Those three occurrences were replaced by the placeholder `<REPO>` (the repository root). Nothing else was changed. Because of that edit, the hash below will NOT match a hash of the code blocks as printed here. It matches the original file only.
- Changed lines: `probe-emulator.sh` line 8 (`OUT=`); `run-emulator-storage-tests.sh` line 5 (the Usage comment) and line 65 (`REPO=`). To run a copy, replace `<REPO>` with the real absolute path of the repository, or run the original.
- `$HOME` references were kept as they are.

## 1. probe-emulator.sh

sha256 of the original: `f20cc43f64fc12890e9d2ca158a3238114b89cff5af18d0c8546700c66c3163d`

```bash
#!/usr/bin/env bash
# Probe which AWS services the local emulator answers. Run in your own terminal:
#   bash target/phase15-logs/probe-emulator.sh
# Talks only to https://127.0.0.1:9297. Uses the emulator's own generated test credentials,
# not your real AWS profile. Creates tiny throwaway resources named sc-probe-* inside the
# emulator (in-memory; restart the container to clear). Output has no credentials.
D="$HOME/.aws/emulator/9297"
OUT=<REPO>/target/phase15-logs/emulator-probe.txt

unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
export AWS_ENDPOINT_URL=https://127.0.0.1:9297
export AWS_SHARED_CREDENTIALS_FILE="$D/emulator_credentials"
export AWS_CONFIG_FILE="$D/config"
export AWS_CA_BUNDLE="$D/ca.pem"
export AWS_EC2_METADATA_DISABLED=true
export AWS_DISABLE_HOST_PREFIX_INJECTION=true
export AWS_REGION=us-east-1 AWS_DEFAULT_REGION=us-east-1
export AWS_PAGER=""

: > "$OUT"
probe() {
  label="$1"; shift
  res=$("$@" 2>&1); code=$?
  first=$(printf '%s' "$res" | head -n 2 | tr '\n' ' ' | cut -c1-220)
  if [ $code -eq 0 ]; then echo "OK    $label" | tee -a "$OUT"
  else echo "FAIL  $label :: $first" | tee -a "$OUT"; fi
}

echo "health: $(curl -sk -m 5 https://127.0.0.1:9297/__admin/health)" | tee -a "$OUT"
probe "sts get-caller-identity"        aws sts get-caller-identity
probe "s3 create-bucket"               aws s3api create-bucket --bucket sc-probe-bucket
printf 'probe' > "$HOME/.sc-probe-body.txt"
probe "s3 put-object"                  aws s3api put-object --bucket sc-probe-bucket --key a.txt --body "$HOME/.sc-probe-body.txt"
probe "s3 get-object"                  aws s3api get-object --bucket sc-probe-bucket --key a.txt /dev/null
rm -f "$HOME/.sc-probe-body.txt"
probe "s3 list-objects-v2"             aws s3api list-objects-v2 --bucket sc-probe-bucket
probe "dynamodb create-table"          aws dynamodb create-table --table-name sc-probe-table --attribute-definitions AttributeName=pk,AttributeType=S --key-schema AttributeName=pk,KeyType=HASH --billing-mode PAY_PER_REQUEST
probe "dynamodb describe-table"        aws dynamodb describe-table --table-name sc-probe-table --query Table.TableStatus --output text
probe "dynamodb wait table-exists"     aws dynamodb wait table-exists --table-name sc-probe-table
probe "dynamodb put-item"             aws dynamodb put-item --table-name sc-probe-table --item '{"pk":{"S":"k1"}}'
probe "dynamodb get-item"              aws dynamodb get-item --table-name sc-probe-table --key '{"pk":{"S":"k1"}}'
probe "s3vectors create-vector-bucket" aws s3vectors create-vector-bucket --vector-bucket-name sc-probe-vectors
probe "s3vectors create-index"         aws s3vectors create-index --vector-bucket-name sc-probe-vectors --index-name sc-probe-index --data-type float32 --dimension 4 --distance-metric cosine
probe "s3vectors put-vectors"          aws s3vectors put-vectors --vector-bucket-name sc-probe-vectors --index-name sc-probe-index --vectors '[{"key":"v1","data":{"float32":[0.1,0.2,0.3,0.4]},"metadata":{"k":"v"}}]'
probe "s3vectors query-vectors"        aws s3vectors query-vectors --vector-bucket-name sc-probe-vectors --index-name sc-probe-index --top-k 1 --query-vector '{"float32":[0.1,0.2,0.3,0.4]}'
probe "secretsmanager create-secret"   aws secretsmanager create-secret --name sc-probe-secret --secret-string placeholder
probe "kms list-keys"                  aws kms list-keys
probe "neptune describe-db-clusters"   aws neptune describe-db-clusters
probe "neptune-graph list-graphs"      aws neptune-graph list-graphs
probe "emr list-clusters"              aws emr list-clusters
probe "ecr describe-repositories"      aws ecr describe-repositories
probe "ecs list-clusters"              aws ecs list-clusters
echo "---- saved in: $OUT ----"
```

## 2. run-emulator-storage-tests.sh

sha256 of the original: `d2fd34dd65969d1cd335b6f47e0944137ea69f0e930c4c3851d98de343c7432d`

```bash
#!/usr/bin/env bash
# Runs scholarchain.storage.AwsIntegrationSpec against the LOCAL AWS emulator. For the HUMAN to run in
# their own terminal. The agent that wrote this never read the emulator's state directory.
#
# Usage:  bash <REPO>/target/phase15-logs/run-emulator-storage-tests.sh
#
# Inputs (all read at run time by YOUR shell):
#   EMULATOR_STATE_DIR   default $HOME/.aws/emulator/9297 if that directory exists, else
#                        $HOME/.aws/emulator. Layout OBSERVED by the human on 2026-11-19 (ls of the
#                        9297 directory): exactly four files, ca.pem, config, emulator_credentials and
#                        truststore.p12. Their contents were never read by the author. Roles:
#                          emulator_credentials  AWS shared-credentials INI file (test credentials);
#                                                a file named "credentials" is also accepted, and
#                                                is tried first
#                          config        AWS shared-config INI file (optional)
#                          ca.pem        PEM CA file for the AWS CLI (ca.crt and ca-bundle.pem are
#                                        also tried)
#                          truststore.p12  PKCS12 truststore holding the emulator CA, for the JVM
#                        Override the PEM name with EMULATOR_CA_PEM. If the credentials file holds
#                        several profiles, name one with EMULATOR_AWS_PROFILE.
#   EMULATOR_ENDPOINT    default https://127.0.0.1:9297 (must be https and 127.0.0.1, localhost or [::1])
#   EMULATOR_TRUSTSTORE_PASSWORD
#                        the truststore password. NOT INVENTED here: if unset you are asked (input
#                        hidden). Empty input omits the password property (a certificate-only PKCS12
#                        may then load; ASSUMED, not verified). A password containing a space, quote
#                        or backslash is refused.
#
# CREDENTIAL ISOLATION. Every AWS profile, key, session token, container-credential, web-identity,
# role, endpoint (all AWS_ENDPOINT_URL*, including _S3_VECTORS) and FIPS/dualstack variable is unset
# below, EC2 metadata is disabled, and AWS_CONFIG_FILE is /dev/null when the emulator has no config
# file. The only source of keys is therefore the emulator's own credentials file, named by
# AWS_SHARED_CREDENTIALS_FILE. (Assumed: the AWS CLI and the Java SDK both honour those variables.)
#
# TRUST LIMITATION, STATED HONESTLY. The storage tests are NOT forked (build.sbt has no fork for the
# storage project), so the test JVM IS the sbt JVM. The trust options therefore cannot be given to the
# test JVM alone without a build.sbt change (build-engineer). They are given to the sbt JVM of the
# SECOND sbt command only, as JAVA_TOOL_OPTIONS, which REPLACES that JVM's default CA set: sbt could
# not download from Maven Central under it. So the script first runs `storage/Test/compile` under the
# normal trust (a network step that fills the dependency and compiler caches), then runs the tests
# with the emulator trust and -Dsbt.offline=true. If that second step reports a missing dependency,
# the warm-up did not cover it (ASSUMED sufficient, not verified). An existing JAVA_TOOL_OPTIONS is
# kept and the trust options are appended to it.
#
# PASSWORD HANDLING, HONESTLY. The JVM prints the whole JAVA_TOOL_OPTIONS value to stderr at start
# ("Picked up JAVA_TOOL_OPTIONS: ..."), so a password would reach the log. An EXIT trap (it also runs
# on Ctrl-C and on termination) replaces every occurrence of the password in the log with *****.
# While the run lasts it is visible in the environment of the second sbt process. If the truststore
# password is a published non-secret value that is harmless; if it is a secret, do not use this script.
#
# No delete, truncate or drop of any AWS resource is done here: only create-if-absent. The only
# local files it truncates, overwrites or rewrites are its own, all inside target/phase15-logs/: the
# log (truncated at start, rewritten through a .redacted file) and the placeholder config (overwritten).
#
# PROXIES. Signed emulator requests must never go through a proxy. The script exports
# NO_PROXY/no_proxy=127.0.0.1,localhost,::1 and removes HTTP_PROXY, HTTPS_PROXY and ALL_PROXY (and the
# lowercase forms) from its own environment, so the AWS CLI and the test JVM never see them. The
# warm-up step (Maven resolution) is the one exception: if a proxy was set when you started the script,
# those variables are passed to that one sbt command only. (Assumed: sbt and Coursier honour them.)
#
# JVM PROPERTY ISOLATION. The script refuses to run when JAVA_TOOL_OPTIONS, JAVA_OPTS, SBT_OPTS or
# JDK_JAVA_OPTIONS contain "-Daws." (a caller could redirect or re-credential the SDK), and it unsets
# every AWS_BEARER_TOKEN_* variable.
set -u -o pipefail

REPO=<REPO>
LOGDIR="$REPO/target/phase15-logs"
LOG="$LOGDIR/emulator-storage-tests.log"
CONF="$REPO/target/phase15-logs/emulator-storage.placeholder.conf"
if [ -n "${EMULATOR_STATE_DIR:-}" ]; then
  STATE="$EMULATOR_STATE_DIR"
elif [ -d "$HOME/.aws/emulator/9297" ]; then
  STATE="$HOME/.aws/emulator/9297"
else
  STATE="$HOME/.aws/emulator"
fi
ENDPOINT="${EMULATOR_ENDPOINT:-https://127.0.0.1:9297}"
REGION=us-east-1
PW=""
FINISHED=0

die() { echo "ERROR: $*" >&2; exit 2; }

# Redacts the password from the log. Literal match, no regex. Safe to call with no log or no password.
redact() {
  if [ -n "$PW" ] && [ -f "$LOG" ]; then
    PW="$PW" awk 'BEGIN{p=ENVIRON["PW"]; n=length(p)} {s=$0; o=""; while((i=index(s,p))>0){o=o substr(s,1,i-1) "*****"; s=substr(s,i+n)} print o s}' "$LOG" > "$LOG.redacted" && mv "$LOG.redacted" "$LOG"
  fi
}
# Runs on every exit, including Ctrl-C (INT) and TERM, which first become a normal exit.
on_exit() {
  local code=$?
  redact
  if [ "$FINISHED" -eq 0 ] && [ -f "$LOG" ] && ! grep -q '^EXIT=' "$LOG"; then echo "EXIT=$code" >> "$LOG"; fi
}
trap on_exit EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Same rule as the Scala guard: https, host exactly 127.0.0.1, localhost or [::1], nothing else.
if ! [[ "$ENDPOINT" =~ ^https://(127\.0\.0\.1|localhost|\[::1\])(:[0-9]{1,5})?/?$ ]]; then
  die "EMULATOR_ENDPOINT must be https with host exactly 127.0.0.1, localhost or [::1], with no user information or path"
fi

mkdir -p "$LOGDIR"

# 1. No other sbt.
if ps -axo pid,command | grep "[j]ava.*sbt" >/dev/null; then
  die "another sbt JVM is running; stop it first (ps -axo pid,command | grep '[j]ava.*sbt')"
fi

# 2. Emulator files (paths only are checked here; contents are read by the AWS CLI and the JVM).
[ -d "$STATE" ] || die "emulator state directory not found: $STATE (set EMULATOR_STATE_DIR)"
CREDS=""
for c in credentials emulator_credentials; do
  if [ -f "$STATE/$c" ]; then CREDS="$STATE/$c"; break; fi
done
[ -n "$CREDS" ] || die "no credentials file in the emulator state directory (looked for 'credentials' and 'emulator_credentials')"
[ -f "$STATE/truststore.p12" ] || die "no truststore.p12 in the emulator state directory"
case "$STATE" in
  *[[:space:]\"\'\\]*) die "the emulator state directory path contains a space, quote or backslash; refused" ;;
esac
CA="${EMULATOR_CA_PEM:-}"
if [ -z "$CA" ]; then
  for c in ca.pem ca.crt ca-bundle.pem; do
    if [ -f "$STATE/$c" ]; then CA="$STATE/$c"; break; fi
  done
fi
[ -n "$CA" ] && [ -f "$CA" ] || die "no CA PEM found for the AWS CLI; set EMULATOR_CA_PEM"

# Credential isolation: nothing from the caller's shell may supply keys, a profile, a role or an endpoint.
unset AWS_PROFILE AWS_DEFAULT_PROFILE AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN \
  AWS_CONTAINER_CREDENTIALS_RELATIVE_URI AWS_CONTAINER_CREDENTIALS_FULL_URI \
  AWS_CONTAINER_AUTHORIZATION_TOKEN AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE \
  AWS_WEB_IDENTITY_TOKEN_FILE AWS_ROLE_ARN AWS_ROLE_SESSION_NAME \
  AWS_USE_FIPS_ENDPOINT AWS_USE_DUALSTACK_ENDPOINT
for v in $(env | cut -d= -f1 | grep -E '^AWS_(ENDPOINT_URL|BEARER_TOKEN_)'); do unset "$v"; done

# JVM property isolation: refuse caller JVM options that set -Daws.* system properties.
for v in JAVA_TOOL_OPTIONS JAVA_OPTS SBT_OPTS JDK_JAVA_OPTIONS; do
  case "${!v:-}" in
    *-Daws.*) die "$v contains -Daws.; refused (it could redirect or re-credential the SDK)" ;;
  esac
done

# Proxies: keep them only for the warm-up step, remove them for everything else.
PROXY_ENV=()
for v in HTTP_PROXY HTTPS_PROXY ALL_PROXY http_proxy https_proxy all_proxy; do
  if [ -n "${!v:-}" ]; then PROXY_ENV+=("$v=${!v}"); fi
  unset "$v"
done
export NO_PROXY=127.0.0.1,localhost,::1 no_proxy=127.0.0.1,localhost,::1
export AWS_EC2_METADATA_DISABLED=true
export AWS_SHARED_CREDENTIALS_FILE="$CREDS"
if [ -f "$STATE/config" ]; then export AWS_CONFIG_FILE="$STATE/config"; else export AWS_CONFIG_FILE=/dev/null; fi
[ -n "${EMULATOR_AWS_PROFILE:-}" ] && export AWS_PROFILE="$EMULATOR_AWS_PROFILE"
export AWS_CA_BUNDLE="$CA"
export AWS_REGION="$REGION" AWS_DEFAULT_REGION="$REGION"
export AWS_PAGER=""

# 3. Names the test needs (from AwsIntegrationSpec: reports and logs go to the curated bucket, the
#    vector spec goes to the graph bucket, the ledger item goes to the run-ledger table, the vector
#    index goes into the vector bucket and is created by the test itself).
RAW=emu-raw; CURATED=emu-curated; GRAPH=emu-graph; RAG=emu-rag
VECTOR_BUCKET=emu-vectors
LEDGER=emu-run-ledger

cat > "$CONF" <<EOF
# NON-SECRET PLACEHOLDER for the local emulator run. Dummy values, no credentials.
configVersion = 3
application { environment = "test", region = "$REGION" }
storage { rawBucket = "$RAW", curatedBucket = "$CURATED", graphBucket = "$GRAPH", ragBucket = "$RAG" }
neptune { graphName = "scholarchain-graph", endpoint = "neptune.test.invalid", port = 8182, queryTimeoutMs = 5000 }
dynamodb {
  runLedgerTable = "$LEDGER"
  entityLinkCacheTable = "emu-entity-link-cache"
  querySessionTable = "emu-query-session"
  evidenceBundleTable = "emu-evidence-bundle"
  artifactRegistryTable = "emu-artifact-registry"
  queryJobTable = "emu-query-job"
  idempotencyTable = "emu-idempotency"
  evidenceIndexTable = "emu-evidence-index"
}
s3Vectors {
  vectorBucket = "$VECTOR_BUCKET"
  indexes {
    researchers = "researcher-profile-v1"
    communities = "collaboration-community-v1"
    abstracts = "paper-abstract-v1"
    paths = "collaboration-path-v1"
    topicInstitutions = "topic-institution-summary-v1"
  }
}
entityResolution { policyVersion = "er-test", acceptThreshold = 0.9, rejectThreshold = 0.3, llmBandMin = 0.6, llmBandMax = 0.9 }
retrieval { graphLimit = 100, vectorLimit = 50, contextTokenBudget = 12000, maxPathDepth = 6, fusionPolicyVersion = "fusion-test" }
models { embeddingModel = "test-embedding-model", synthesisModel = "test-synthesis-model", verificationModel = "test-verification-model" }
operations { synchronousDeadlineMs = 15000, maxWorkflowRetries = 2, maxConcurrentLlmCalls = 8, jobDeadlineMs = 120000, queryJobTtlSeconds = 86400, idempotencyTtlSeconds = 86400 }
graph { windowStartYear = 2015, windowEndYear = 2025, policyVersion = "graph-test" }
bridge { algorithm = "test-bridge-algorithm", algorithmVersion = "bridge-test", sampleSize = 256, randomSeed = 42, maxIterations = 20 }
EOF

aws_() { aws --endpoint-url "$ENDPOINT" "$@"; }

echo "== creating resources if absent (endpoint $ENDPOINT) =="
for b in "$RAW" "$CURATED" "$GRAPH" "$RAG"; do
  if aws_ s3api head-bucket --bucket "$b" >/dev/null 2>&1; then echo "bucket $b: present"
  else aws_ s3api create-bucket --bucket "$b" >/dev/null && echo "bucket $b: created" || die "cannot create bucket $b"; fi
done

if aws_ dynamodb describe-table --table-name "$LEDGER" >/dev/null 2>&1; then echo "table $LEDGER: present"
else
  aws_ dynamodb create-table --table-name "$LEDGER" \
    --attribute-definitions AttributeName=pk,AttributeType=S AttributeName=sk,AttributeType=S \
    --key-schema AttributeName=pk,KeyType=HASH AttributeName=sk,KeyType=RANGE \
    --billing-mode PAY_PER_REQUEST >/dev/null && echo "table $LEDGER: created" || die "cannot create table $LEDGER"
fi
aws_ dynamodb wait table-exists --table-name "$LEDGER" || die "table $LEDGER never became visible"
STATUS=""
for _ in $(seq 1 60); do
  STATUS=$(aws_ dynamodb describe-table --table-name "$LEDGER" --query Table.TableStatus --output text 2>/dev/null || true)
  [ "$STATUS" = "ACTIVE" ] && break
  sleep 1
done
[ "$STATUS" = "ACTIVE" ] || die "table $LEDGER is not ACTIVE (status: ${STATUS:-unknown})"
echo "table $LEDGER: ACTIVE"

if aws_ s3vectors get-vector-bucket --vector-bucket-name "$VECTOR_BUCKET" >/dev/null 2>&1; then echo "vector bucket $VECTOR_BUCKET: present"
else aws_ s3vectors create-vector-bucket --vector-bucket-name "$VECTOR_BUCKET" >/dev/null && echo "vector bucket $VECTOR_BUCKET: created" || die "cannot create vector bucket"; fi
# The vector index is created by the test through the store (createIndex), so it is not created here.

# 4. JVM trust options (see TRUST LIMITATION in the header).
if [ -n "${EMULATOR_TRUSTSTORE_PASSWORD+x}" ]; then
  PW="$EMULATOR_TRUSTSTORE_PASSWORD"
else
  printf 'Truststore password (input hidden, empty to omit): ' >&2
  IFS= read -rs PW; echo >&2
fi
case "$PW" in
  *[[:space:]\"\'\\]*) PW=""; die "the truststore password contains a space, quote or backslash; refused" ;;
esac
JTO="-Djavax.net.ssl.trustStore=$STATE/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12"
[ -n "$PW" ] && JTO="$JTO -Djavax.net.ssl.trustStorePassword=$PW"
# Append to, never overwrite, an existing JAVA_TOOL_OPTIONS.
if [ -n "${JAVA_TOOL_OPTIONS:-}" ]; then JTO="$JAVA_TOOL_OPTIONS $JTO"; fi
export SCHOLARCHAIN_CONFIG_FILE="$CONF"

# 5. Run.
cd "$REPO" || die "cannot cd to the repository"
: > "$LOG"

echo "== step 1: warm the dependency and compiler caches under the NORMAL trust (network) =="
env ${PROXY_ENV[@]+"${PROXY_ENV[@]}"} sbt --batch "storage/Test/compile" >> "$LOG" 2>&1
WARM=$?
if [ "$WARM" -ne 0 ]; then
  echo "EXIT=3" >> "$LOG"; FINISHED=1
  die "the warm-up (storage/Test/compile) failed with $WARM; see $LOG"
fi

echo "== step 2: the integration spec under the emulator trust, offline =="
# JAVA_TOOL_OPTIONS is set for this one command only (a prefix assignment, so it is not in any argv).
JAVA_TOOL_OPTIONS="$JTO" sbt --batch -Dsbt.offline=true \
  -Dscholarchain-storage.integration=true \
  -Dscholarchain-storage.emulator-endpoint="$ENDPOINT" \
  "storage/testOnly scholarchain.storage.AwsIntegrationSpec" >> "$LOG" 2>&1
CODE=$?

redact
echo "EXIT=$CODE" >> "$LOG"
FINISHED=1

echo "== summary (log: $LOG) =="
grep -E "Tests: succeeded|All tests passed|\*\*\* FAILED|CANCELED|Total number of tests|Suites: completed" "$LOG" | head -20
tail -1 "$LOG"
exit "$CODE"
```
