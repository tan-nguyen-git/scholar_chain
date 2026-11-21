#!/bin/bash
# capture-exp-b-concurrent-part2.sh: per-run evidence of the concurrent elasticity window (manifest
# experiments/manifests/exp-b-elasticity-concurrent-v3.yaml). NOT RUN when authored.
#
# Part 1 (capture-exp-b-concurrent.sh) holds the cluster-bound reads. This part holds, for each of the three
# run ids: a local copy of the pipeline run record (no aws call), the Step Functions execution description,
# and the S3 listing of the output prefix. READ-ONLY AWS calls only (stepfunctions describe-execution,
# s3 ls). Outside the registry (law 7); runs only on an explicit orchestrator instruction or by the human.
#
# USAGE:
#   export AWS_PROFILE=<profile name>            # required
#   export SC_ACCOUNT_ID=<12-digit account id>   # required (redaction, and to form the execution ARN)
#   export SC_CAPTURE_ORIG=<absolute dir outside the repository>   # required
#   export SC_RUN_IDS="run-<uuid a> run-<uuid b> run-<uuid c>"     # required, space separated
#   export SC_CURATED_BUCKET=<curated bucket name>                 # required for the output listings
#   export SC_EMR_LOG_URI=s3://<log bucket>/<prefix>/<cluster id>/ # optional: list the EMR log prefix only
#   export SC_CAPTURE_TAG=final                  # optional (default final)
#   ./experiments/raw-capture-scripts/capture-exp-b-concurrent-part2.sh
#
# RUN ORDER: part 1 (capture-exp-b-concurrent.sh), THEN part 2 (this script). Each part archives and
# checksums only its own files (part 1 skips part 2's file names, part 2 lists only the files it archived).
#
# STEP FUNCTIONS ARN (S13 pass 2 F5): the run record fields stateMachine and execution are BARE NAMES
# (OBSERVED in the committed record experiments/raw/exp-b-scaled/run-record-ab9f209b-final.json and in
# sc_write_record of scripts/run-bounded-pipeline.sh: stateMachine is SC_SFN_NAME, execution is
# SC_EXEC_NAME, the execution name <run id>-spark). This script builds the ARN from the account id,
# and also accepts a value that already is an arn:aws:states ARN. If either field is missing or empty it
# skips the call with a message (reported as not measured).
#
# STAGING (S13 finding F1): nothing is written under the repository except under target/ while the run
# scripts may still be passing their clean-tree step. Output goes to $SC_CAPTURE_OUT (default
# <repo>/target/exp-b-concurrent-capture; must be under <repo>/target/ or outside the repository), the same
# directory as part 1:
#   $SC_CAPTURE_OUT/exp-b-concurrent/ (new files only, never overwritten),
#   $SC_CAPTURE_OUT/checksums-concurrent-part2.sha256 (refused if it exists; the part 1 file is not touched;
#   paths exp-b-concurrent/<file>), $SC_CAPTURE_OUT/CAPTURE-COMMANDS-concurrent.txt (bucket name and account
#   id shown as placeholders), $SC_CAPTURE_OUT/REDACTION-LOG-concurrent.txt. A failed call keeps its files.
# The documented copy step into experiments/raw/ is in the header of capture-exp-b-concurrent.sh; it runs
# after all three run scripts have passed step 2.
# LIMITATIONS (S13 pass 3 F-E, F-F): SC_CAPTURE_ORIG and SC_CAPTURE_OUT are checked as TEXT: absolute, no . or ..
# component, ORIG outside the repository (not the root), OUT under <repo>/target/ or outside (not the root). A
# symbolic link inside either path is NOT resolved or detected. The archived-list file of this part is written
# in the OUT staging directory (.part1-archived-list / .part2-archived-list), so a stale list in SC_CAPTURE_ORIG
# cannot be reused after OUT is rebuilt; it is appended on reruns and de-duplicated (sort -u) for the checksums.
set -u
R=/Users/roserobot456/Projects/scholar_chain
OUT=${SC_CAPTURE_OUT:-$R/target/exp-b-concurrent-capture}
O=$OUT/exp-b-concurrent
CMDLOG=$OUT/CAPTURE-COMMANDS-concurrent.txt
RED=$OUT/REDACTION-LOG-concurrent.txt
SUMS=$OUT/checksums-concurrent-part2.sha256
REL=experiments/raw/exp-b-concurrent

: "${AWS_PROFILE:?set AWS_PROFILE in the environment}"
: "${SC_ACCOUNT_ID:?set SC_ACCOUNT_ID in the environment}"
: "${SC_CAPTURE_ORIG:?set SC_CAPTURE_ORIG (absolute directory outside the repository) in the environment}"
: "${SC_RUN_IDS:?set SC_RUN_IDS to the three run ids, space separated}"
: "${SC_CURATED_BUCKET:?set SC_CURATED_BUCKET in the environment}"
export AWS_PROFILE
ACCT=$SC_ACCOUNT_ID
ORIG=$SC_CAPTURE_ORIG
TAG=${SC_CAPTURE_TAG:-final}
REG=us-east-2

die() { echo "ERROR: $*" >&2; exit 2; }
printf '%s' "$ACCT" | grep -Eq '^[0-9]{12}$' || die "SC_ACCOUNT_ID must be 12 digits"
printf '%s' "$TAG" | grep -Eq '^[A-Za-z0-9_-]+$' || die "SC_CAPTURE_TAG has unexpected characters"
printf '%s' "$SC_CURATED_BUCKET" | grep -Eq '^[a-z0-9.-]+$' || die "SC_CURATED_BUCKET has unexpected characters"
case "$ORIG" in "$R" | "$R"/ | "$R"/*) die "SC_CAPTURE_ORIG must be outside the repository";; /*) ;; *) die "SC_CAPTURE_ORIG must be absolute";; esac
for id in $SC_RUN_IDS; do
  printf '%s' "$id" | grep -Eq '^run-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' || die "bad run id: $id"
done
case "/$ORIG/" in */../* | */./*) die "SC_CAPTURE_ORIG must not contain a . or .. path component";; esac
case "/$OUT/" in */../* | */./*) die "SC_CAPTURE_OUT must not contain a . or .. path component (S13 pass 2 F3)";; esac
case "$OUT" in
  "$R" | "$R"/) die "SC_CAPTURE_OUT must not be the repository root (S13 pass 3 F-E)";;
  "$R"/target/*) ;;
  "$R"/*) die "SC_CAPTURE_OUT must be under $R/target/ or outside the repository (S13 F1: the run script refuses a dirty tree)";;
  /*) ;;
  *) die "SC_CAPTURE_OUT must be absolute";;
esac
[ -e "$SUMS" ] && die "$SUMS exists; raw checksum files are written once"
mkdir -p "$O" "$ORIG"

logline() { echo "$1" | sed "s/$ACCT/<account>/g; s/$SC_CURATED_BUCKET/<curated-bucket>/g" >> "$CMDLOG"; }

# run record copies (local, no aws call)
for id in $SC_RUN_IDS; do
  short=${id#run-}; short=${short%%-*}
  name=run-record-$short-$TAG.json
  src=$R/target/pipeline-runs/$id-spark.json
  if [ -e "$O/$name" ] || [ -e "$ORIG/$name" ]; then echo "EXISTS $name"; continue; fi
  if [ -f "$src" ]; then
    cp "$src" "$ORIG/$name"; rc=$?
  else
    rc=1; echo "MISSING run record $src (reported, not created)"
  fi
  logline "$(date -u +%Y-%m-%dT%H:%M:%SZ) rc=$rc cp target/pipeline-runs/$id-spark.json -> $REL/$name (local copy, no aws call)"
done

# Step Functions executions (execution ARN built from the run record: stateMachine and execution fields)
for id in $SC_RUN_IDS; do
  short=${id#run-}; short=${short%%-*}
  rec=$R/target/pipeline-runs/$id-spark.json
  name=sfn-describe-execution-$short-$TAG.json
  [ -e "$O/$name" ] || [ -e "$ORIG/$name" ] && { echo "EXISTS $name"; continue; }
  sm=$(grep -o '"stateMachine": "[^"]*"' "$rec" 2>/dev/null | sed 's/.*: "\(.*\)"/\1/')
  ex=$(grep -o '"execution": "[^"]*"' "$rec" 2>/dev/null | sed 's/.*: "\(.*\)"/\1/')
  if [ -z "$sm" ] || [ -z "$ex" ]; then echo "NO stateMachine/execution in run record of $id: sfn call skipped (reported as not measured)"; continue; fi
  case "$ex" in
    arn:aws:states:*) ARN=$ex ;;
    *) case "$sm" in
         arn:aws:states:*:stateMachine:*) ARN="arn:aws:states:$REG:$ACCT:execution:${sm##*:}:$ex" ;;
         arn:aws:states:*) echo "unexpected state machine ARN form in run record of $id: sfn call skipped"; continue ;;
         *) ARN="arn:aws:states:$REG:$ACCT:execution:$sm:$ex" ;;
       esac ;;
  esac
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws stepfunctions describe-execution --execution-arn "$ARN" \
    --region $REG --output json > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  logline "$now rc=$rc aws stepfunctions describe-execution --execution-arn $(printf '%s' "$ARN" | sed "s/$ACCT/<account>/g") --region $REG --output json -> $REL/$name"
  echo "$name rc=$rc"
done

# S3 listings of the three output prefixes (counts and bytes), read-only
for id in $SC_RUN_IDS; do
  short=${id#run-}; short=${short%%-*}
  name=s3-ls-out-$short-$TAG.txt
  [ -e "$O/$name" ] || [ -e "$ORIG/$name" ] && { echo "EXISTS $name"; continue; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws s3 ls "s3://$SC_CURATED_BUCKET/experiments/elasticity-v1/out/10000/run=$id/" --recursive --summarize \
    --region $REG > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  logline "$now rc=$rc aws s3 ls s3://$SC_CURATED_BUCKET/experiments/elasticity-v1/out/10000/run=$id/ --recursive --summarize --region $REG -> $REL/$name"
  echo "$name rc=$rc"
done

# Optional EMR log prefix listing (listing only, no download)
if [ -n "${SC_EMR_LOG_URI:-}" ]; then
  case "$SC_EMR_LOG_URI" in s3://*/) ;; *) die "SC_EMR_LOG_URI must start with s3:// and end with /";; esac
  name=emr-logs-listing-$TAG.txt
  if [ -e "$O/$name" ] || [ -e "$ORIG/$name" ]; then echo "EXISTS $name"; else
    now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    aws s3 ls "$SC_EMR_LOG_URI" --recursive --region $REG > "$ORIG/$name" 2> "$ORIG/$name.stderr"
    rc=$?
    [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
    logline "$now rc=$rc aws s3 ls <emr-log-uri> --recursive --region $REG -> $REL/$name"
    echo "$name rc=$rc"
  fi
fi

# Archive with account id redaction, never overwrite. Only files of this part (matched by the names above).
for f in "$ORIG"/run-record-*-$TAG.json "$ORIG"/sfn-describe-execution-*-$TAG.json "$ORIG"/s3-ls-out-*-$TAG.txt \
         "$ORIG"/emr-logs-listing-$TAG.txt "$ORIG"/sfn-describe-execution-*-$TAG.json.stderr \
         "$ORIG"/s3-ls-out-*-$TAG.txt.stderr "$ORIG"/emr-logs-listing-$TAG.txt.stderr; do
  [ -f "$f" ] || continue
  b=$(basename "$f")
  dst=$O/$b
  [ -e "$dst" ] && { echo "EXISTS archived $b"; continue; }
  h=$(shasum -a 256 "$f" | cut -d' ' -f1)
  if grep -q "$ACCT" "$f"; then
    n=$(grep -o "$ACCT" "$f" | wc -l | tr -d ' ')
    sed "s/$ACCT/<account>/g" "$f" > "$dst"
    echo "$REL/$b original_sha256=$h replacements=$n" >> "$RED"
  else
    cp "$f" "$dst"
  fi
  echo "exp-b-concurrent/$b" >> "$OUT/.part2-archived-list"
done

if grep -rl "$ACCT" "$O" >/dev/null 2>&1; then echo "RESIDUAL ACCOUNT ID FOUND in $O"; else echo "scan: no residual account id in $O"; fi

# Checksums of the files archived by this part only, into a NEW file
if [ -f "$OUT/.part2-archived-list" ]; then
  ( cd "$OUT" && sort -u "$OUT/.part2-archived-list" | xargs shasum -a 256 > "$SUMS" )
  wc -l "$SUMS"
else
  echo "nothing archived by this part; no checksum file written"
fi
