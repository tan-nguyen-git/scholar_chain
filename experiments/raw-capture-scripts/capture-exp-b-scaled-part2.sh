#!/bin/bash
# Part 2 of the exp-b-scaled capture: instance-group-type lists and extra CloudWatch metrics. READ-ONLY.
# AWS_PROFILE from the environment. The account id is derived from captured ARNs, never written here.
set -u
R=/Users/roserobot456/Projects/scholar_chain
O=$R/experiments/raw/exp-b-scaled
CMDLOG=$R/experiments/raw/CAPTURE-COMMANDS.txt
RED=$R/experiments/raw/REDACTION-LOG.txt
ORIG=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-mX4bk9/6f59b3a0-7d42-4990-a2ef-31d8b83454a2/scratchpad/orig-scaled
: "${AWS_PROFILE:?set AWS_PROFILE in the environment}"
export AWS_PROFILE
REG=us-east-2
CL=j-0076602SSP60ST42WDB
START=2026-11-20T03:35:00Z
END=2026-11-20T04:35:00Z
mkdir -p "$O" "$ORIG"

cap_aws() {
  name=$1; shift
  [ -e "$ORIG/$name" ] && { echo "EXISTS $name"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> experiments/raw/exp-b-scaled/$name" >> "$CMDLOG"
  echo "$name rc=$rc"
}

cap_aws list-instances-CORE.json emr list-instances --cluster-id $CL --instance-group-types CORE
cap_aws list-instances-MASTER.json emr list-instances --cluster-id $CL --instance-group-types MASTER
cap_aws list-instances-TASK.json emr list-instances --cluster-id $CL --instance-group-types TASK
for m in CoreNodesRequested TaskNodesRequested TaskNodesRunning ContainerPendingRatio ContainerReserved MRLostNodes MRActiveNodes MRDecommissionedNodes MRUnhealthyNodes AppsFailed AppsCompleted AppsSubmitted MemoryAllocatedMB; do
  cap_aws cw-$m.json cloudwatch get-metric-statistics --namespace AWS/ElasticMapReduce --metric-name $m \
    --dimensions Name=JobFlowId,Value=$CL --start-time $START --end-time $END --period 60 \
    --statistics Maximum Average Minimum
done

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
( cd $R/experiments/raw && find exp-b-scaled -type f ! -name 'ANALYSIS-NOTE.txt' | sort | xargs shasum -a 256 > checksums-scaled.sha256 )
wc -l $R/experiments/raw/checksums-scaled.sha256
