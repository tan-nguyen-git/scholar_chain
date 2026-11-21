#!/bin/bash
# capture-exp-b-concurrent.sh: cluster-bound raw evidence of the concurrent elasticity window
# (manifest experiments/manifests/exp-b-elasticity-concurrent-v3.yaml, design C). NOT RUN when authored.
#
# READ-ONLY AWS calls only: emr describe-cluster, list-steps, describe-step, list-instances,
# get-managed-scaling-policy, cloudwatch list-metrics and get-metric-statistics. No write call,
# no Terraform, no sbt. Run it BEFORE the teardown apply (cluster-bound reads cannot be done after).
# This script is outside the registry of docs/agents.md section 8 (law 7); it runs only on an explicit
# orchestrator instruction or by the human (plan v3 open question Q9).
#
# USAGE (values come from the environment or the arguments, never from this file):
#   export AWS_PROFILE=<profile name>          # required, read from the environment
#   export SC_ACCOUNT_ID=<12-digit account id> # required, used only to redact archived copies
#   export SC_CAPTURE_ORIG=<absolute dir outside the repository>  # required, originals (with the id) stay here
#   export SC_CLUSTER_ID=j-XXXXXXXXXXXXX       # or argument 1
#   export SC_WINDOW_START=2026-11-21T14:00:00Z  # or argument 2: 10 minutes before the apply
#   export SC_WINDOW_END=2026-11-21T18:00:00Z    # or argument 3: 5 minutes after the last datapoint of interest
#   export SC_CAPTURE_TAG=final                # optional label for repeated cluster-state samples (default final)
#   ./experiments/raw-capture-scripts/capture-exp-b-concurrent.sh [cluster-id] [start] [end]
#
# RUN ORDER: part 1 (this script), THEN part 2 (capture-exp-b-concurrent-part2.sh). Each part archives and
# checksums only its own files, so part 2 run first does not contaminate this part's checksum file, but the
# documented order is part 1 then part 2.
#
# STAGING (S13 finding F1). scripts/run-bounded-pipeline.sh refuses a dirty tree (git status --porcelain not
# empty) for each invocation, so from the start of job 1 until the scripts of jobs 2 and 3 have passed their
# step 2, NOTHING may be written under the repository except under target/. This script therefore stages
# everything under $SC_CAPTURE_OUT (default: <repo>/target/exp-b-concurrent-capture), which must be under
# <repo>/target/ or outside the repository, never under experiments/ or reports/:
#   $SC_CAPTURE_OUT/exp-b-concurrent/            the raw files (new files only; an existing file is NEVER
#                                                 overwritten, EXISTS is printed and the call is skipped)
#   $SC_CAPTURE_OUT/checksums-concurrent.sha256  one line per file, paths exp-b-concurrent/<file>
#                                                 (refused if it exists)
#   $SC_CAPTURE_OUT/CAPTURE-COMMANDS-concurrent.txt  one line per command
#   $SC_CAPTURE_OUT/REDACTION-LOG-concurrent.txt     one line per redacted file (original sha256, count)
# A failed call keeps its file and its .stderr (archived too) and is reported, not retried.
#
# COPY STEP (documented; run only after ALL THREE run scripts have passed their step 2, and in practice after
# the last step End when this capture runs; the copied files are not edited):
#   S=<repo>/target/exp-b-concurrent-capture ; D=<repo>/experiments/raw
#   mkdir -p $D/exp-b-concurrent && cp -n $S/exp-b-concurrent/* $D/exp-b-concurrent/
#   cp -n $S/checksums-concurrent*.sha256 $D/
#   cat $S/CAPTURE-COMMANDS-concurrent.txt >> $D/CAPTURE-COMMANDS.txt
#   cat $S/REDACTION-LOG-concurrent.txt >> $D/REDACTION-LOG.txt
#   (cd $D && shasum -a 256 -c checksums-concurrent.sha256)    # verifies the copy against the staged sums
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
SUMS=$OUT/checksums-concurrent.sha256
REL=experiments/raw/exp-b-concurrent

: "${AWS_PROFILE:?set AWS_PROFILE in the environment}"
: "${SC_ACCOUNT_ID:?set SC_ACCOUNT_ID in the environment}"
: "${SC_CAPTURE_ORIG:?set SC_CAPTURE_ORIG (absolute directory outside the repository) in the environment}"
export AWS_PROFILE
CL=${1:-${SC_CLUSTER_ID:-}}
START=${2:-${SC_WINDOW_START:-}}
END=${3:-${SC_WINDOW_END:-}}
TAG=${SC_CAPTURE_TAG:-final}
ORIG=$SC_CAPTURE_ORIG
REG=us-east-2
ACCT=$SC_ACCOUNT_ID

die() { echo "ERROR: $*" >&2; exit 2; }
case "$CL" in j-[A-Z0-9]*) ;; *) die "cluster id missing or not of the form j-XXXX (argument 1 or SC_CLUSTER_ID)";; esac
printf '%s' "$CL" | grep -Eq '^j-[A-Z0-9]+$' || die "cluster id has unexpected characters"
printf '%s' "$START" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$' || die "start time must be YYYY-MM-DDTHH:MM:SSZ (argument 2 or SC_WINDOW_START)"
printf '%s' "$END" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$' || die "end time must be YYYY-MM-DDTHH:MM:SSZ (argument 3 or SC_WINDOW_END)"
printf '%s' "$ACCT" | grep -Eq '^[0-9]{12}$' || die "SC_ACCOUNT_ID must be 12 digits"
printf '%s' "$TAG" | grep -Eq '^[A-Za-z0-9_-]+$' || die "SC_CAPTURE_TAG has unexpected characters"
case "/$ORIG/" in */../* | */./*) die "SC_CAPTURE_ORIG must not contain a . or .. path component";; esac
case "/$OUT/" in */../* | */./*) die "SC_CAPTURE_OUT must not contain a . or .. path component (S13 pass 2 F3)";; esac
case "$ORIG" in "$R" | "$R"/ | "$R"/*) die "SC_CAPTURE_ORIG must be outside the repository";; /*) ;; *) die "SC_CAPTURE_ORIG must be absolute";; esac
case "$OUT" in
  "$R" | "$R"/) die "SC_CAPTURE_OUT must not be the repository root (S13 pass 3 F-E)";;
  "$R"/target/*) ;;
  "$R"/*) die "SC_CAPTURE_OUT must be under $R/target/ or outside the repository (S13 F1: the run script refuses a dirty tree)";;
  /*) ;;
  *) die "SC_CAPTURE_OUT must be absolute";;
esac
[ -e "$SUMS" ] && die "$SUMS exists; raw checksum files are written once"
mkdir -p "$O" "$ORIG"

# cap_aws <file name> <aws args...>  (read-only calls only)
cap_aws() {
  name=$1; shift
  [ -e "$O/$name" ] && { echo "EXISTS $name"; return; }
  [ -e "$ORIG/$name" ] && { echo "EXISTS-ORIG $name"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> $REL/$name" | sed "s/$ACCT/<account>/g" >> "$CMDLOG"
  echo "$name rc=$rc"
}

# Cluster, steps, scaling policy
cap_aws describe-cluster-$TAG.json emr describe-cluster --cluster-id $CL
cap_aws list-steps.json emr list-steps --cluster-id $CL
cap_aws managed-scaling-policy.json emr get-managed-scaling-policy --cluster-id $CL
cap_aws cw-list-metrics.json cloudwatch list-metrics --namespace AWS/ElasticMapReduce --dimensions Name=JobFlowId,Value=$CL

# One describe-step per step id in list-steps (expected 3; the step name is the constant spark-analytics,
# so identify the steps by id and by the run= argument inside the file)
if [ -s "$ORIG/list-steps.json" ]; then
  for sid in $(grep -o '"Id": "s-[A-Z0-9]*"' "$ORIG/list-steps.json" | sed 's/.*"\(s-[A-Z0-9]*\)"/\1/' | sort -u); do
    cap_aws describe-step-$sid.json emr describe-step --cluster-id $CL --step-id $sid
  done
fi

# Instance timelines: PRIMARY evidence for scale-out and scale-in
cap_aws list-instances-ALL-$TAG.json emr list-instances --cluster-id $CL
for st in PROVISIONING BOOTSTRAPPING AWAITING_FULFILLMENT RUNNING TERMINATING TERMINATED; do
  cap_aws list-instances-$st-$TAG.json emr list-instances --cluster-id $CL --instance-states $st
done
for g in MASTER CORE TASK; do
  cap_aws list-instances-$g-$TAG.json emr list-instances --cluster-id $CL --instance-group-types $g
done

# CloudWatch, namespace AWS/ElasticMapReduce, period 60, all statistics (SampleCount included: P7 of plan v3)
for m in ContainerPending AppsPending AppsRunning AppsSubmitted AppsCompleted AppsFailed \
         ContainerAllocated ContainerReserved ContainerPendingRatio \
         MemoryAllocatedMB MemoryAvailableMB MemoryReservedMB MemoryTotalMB YARNMemoryAvailablePercentage \
         CoreNodesRequested CoreNodesRunning CoreNodesPending TotalNodesRequested TotalNodesRunning \
         MRActiveNodes MRLostNodes MRDecommissionedNodes MRUnhealthyNodes IsIdle \
         YarnContainersUsedVCPUSeconds YarnNodesUsedVCPUSeconds; do
  cap_aws cw-$m-$TAG.json cloudwatch get-metric-statistics --namespace AWS/ElasticMapReduce --metric-name $m \
    --dimensions Name=JobFlowId,Value=$CL --start-time $START --end-time $END --period 60 \
    --statistics Minimum Maximum Average SampleCount Sum
done

# EC2 CPUUtilization per instance id ever listed. Period 60 first, period 300 also filed (basic monitoring
# is ASSUMED to publish 5-minute datapoints; both attempts are kept and the resolution obtained is reported).
if [ -s "$ORIG/list-instances-ALL-$TAG.json" ]; then
  for iid in $(grep -o '"Ec2InstanceId": "i-[0-9a-f]*"' "$ORIG/list-instances-ALL-$TAG.json" | sed 's/.*"\(i-[0-9a-f]*\)"/\1/' | sort -u); do
    cap_aws ec2-cpu-$iid-p60-$TAG.json cloudwatch get-metric-statistics --namespace AWS/EC2 --metric-name CPUUtilization \
      --dimensions Name=InstanceId,Value=$iid --start-time $START --end-time $END --period 60 --statistics Average Maximum
    cap_aws ec2-cpu-$iid-p300-$TAG.json cloudwatch get-metric-statistics --namespace AWS/EC2 --metric-name CPUUtilization \
      --dimensions Name=InstanceId,Value=$iid --start-time $START --end-time $END --period 300 --statistics Average Maximum
  done
else
  echo "NO list-instances-ALL-$TAG.json: per-instance EC2 CPU not captured (reported as not measured)"
fi

# Archive: redact the account id (original sha256 and count logged), never overwrite
for f in "$ORIG"/*.json "$ORIG"/*.stderr; do
  [ -f "$f" ] || continue
  b=$(basename "$f")
  # part 2 files (run order: part 1, then part 2) are not part 1's: skip them if part 2 ran first
  case "$b" in run-record-* | sfn-describe-execution-* | s3-ls-out-* | emr-logs-listing-*) continue;; esac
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
  echo "exp-b-concurrent/$b" >> "$OUT/.part1-archived-list"
done

# Residual scan: no archived file may carry the account id
if grep -rl "$ACCT" "$O" >/dev/null 2>&1; then echo "RESIDUAL ACCOUNT ID FOUND in $O"; else echo "scan: no residual account id in $O"; fi
# Failed calls are kept; list the stderr files
ls "$O"/*.stderr >/dev/null 2>&1 && echo "STDERR files present (failed or noisy calls, kept): $(ls "$O"/*.stderr | wc -l | tr -d ' ')"

# Checksums into a NEW file (one line per archived file)
# (only the files archived by THIS part, from its own list, so a part 2 run before it cannot contaminate it)
if [ -f "$OUT/.part1-archived-list" ]; then
  ( cd "$OUT" && sort -u "$OUT/.part1-archived-list" | xargs shasum -a 256 > "$SUMS" )
  wc -l "$SUMS"
else
  echo "nothing archived by part 1; no checksum file written"
fi
