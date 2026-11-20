#!/bin/bash
# Final capture for exp-b-scaled after the cluster ended. READ-ONLY aws calls (describe-cluster, list-instances, cloudwatch get-metric-statistics).
# AWS_PROFILE from the environment. The account id is derived from captured ARNs, never written here.
# Never overwrites an existing raw file (EXISTS is printed and the call is skipped).
set -u
R=/Users/roserobot456/Projects/scholar_chain
O=$R/experiments/raw/exp-b-scaled
CMDLOG=$R/experiments/raw/CAPTURE-COMMANDS.txt
RED=$R/experiments/raw/REDACTION-LOG.txt
ORIG=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-mX4bk9/6f59b3a0-7d42-4990-a2ef-31d8b83454a2/scratchpad/orig-scaled-final
: "${AWS_PROFILE:?set AWS_PROFILE in the environment}"
export AWS_PROFILE
REG=us-east-2
CL=j-0076602SSP60ST42WDB
START=2026-11-20T04:20:00Z
END=2026-11-20T04:55:00Z
mkdir -p "$O" "$ORIG"

cap_aws() {
  name=$1; shift
  [ -e "$O/$name" ] && { echo "EXISTS $name"; return; }
  [ -e "$ORIG/$name" ] && { echo "EXISTS-ORIG $name"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> experiments/raw/exp-b-scaled/$name" >> "$CMDLOG"
  echo "$name rc=$rc"
}

# Task 1: final pipeline run record (local copy, no aws call)
SRC=$R/target/pipeline-runs/run-ab9f209b-09f7-4383-abf9-47d4af360146-spark.json
if [ -e "$O/run-record-ab9f209b-final.json" ]; then echo "EXISTS run-record-ab9f209b-final.json"; else
  cp "$SRC" "$O/run-record-ab9f209b-final.json"
  echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) rc=$? cp target/pipeline-runs/run-ab9f209b-09f7-4383-abf9-47d4af360146-spark.json -> experiments/raw/exp-b-scaled/run-record-ab9f209b-final.json (local copy, no aws call)" >> "$CMDLOG"
fi

cap_aws describe-cluster-final.json emr describe-cluster --cluster-id $CL
cap_aws list-instances-ALL-final.json emr list-instances --cluster-id $CL
for m in IsIdle CoreNodesRunning; do
  n=cw-$m-tail.json
  cap_aws $n cloudwatch get-metric-statistics --namespace AWS/ElasticMapReduce --metric-name $m \
    --dimensions Name=JobFlowId,Value=$CL --start-time $START --end-time $END --period 60 \
    --statistics Maximum Average Minimum
done

# Redaction: derive the id from the captured ARNs, replace with <account>, log the original sha256.
ACCT=$(cat "$ORIG"/*.json | grep -oE 'arn:aws[a-z-]*:[a-z0-9-]*:[a-z0-9-]*:[0-9]{12}:' | head -1 | sed -E 's/.*:([0-9]{12}):$/\1/')
for f in "$ORIG"/*.json; do
  b=$(basename "$f"); dst=$O/$b
  [ -e "$dst" ] && continue
  h=$(shasum -a 256 "$f" | cut -d' ' -f1)
  if [ -n "$ACCT" ] && grep -q "$ACCT" "$f"; then
    n=$(grep -o "$ACCT" "$f" | wc -l | tr -d ' ')
    sed "s/$ACCT/<account>/g" "$f" > "$dst"
    echo "experiments/raw/exp-b-scaled/$b original_sha256=$h replacements=$n" >> "$RED"
  else
    cp "$f" "$dst"
  fi
done
if [ -n "$ACCT" ]; then grep -rl "$ACCT" "$O" && echo RESIDUAL || echo "scan: no residual account id"; fi
( cd $R/experiments/raw && shasum -a 256 exp-b-scaled/run-record-ab9f209b-final.json exp-b-scaled/describe-cluster-final.json exp-b-scaled/list-instances-ALL-final.json exp-b-scaled/cw-IsIdle-tail.json exp-b-scaled/cw-CoreNodesRunning-tail.json > checksums-scaled-final.sha256 )
cat $R/experiments/raw/checksums-scaled-final.sha256
