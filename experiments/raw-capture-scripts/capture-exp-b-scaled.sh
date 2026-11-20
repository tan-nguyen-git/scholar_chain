#!/bin/bash
# Capture of the raw evidence of the scaled elasticity window (exp-b-scaled). READ-ONLY AWS calls only
# (emr describe/list/get, cloudwatch list-metrics/get-metric-statistics). No writes to AWS, no Terraform.
# AWS_PROFILE is read from the environment. The 12-digit account id is derived at run time from the
# captured ARNs and is never written in this file. Originals (with the id) stay in a scratch dir outside
# the repository; the archived copies carry <account>. Refuses to overwrite.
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

cap_aws() {  # name, aws args...
  name=$1; shift
  [ -e "$ORIG/$name" ] && { echo "EXISTS $name"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$ORIG/$name" 2> "$ORIG/$name.stderr"
  rc=$?
  [ -s "$ORIG/$name.stderr" ] || rm -f "$ORIG/$name.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> experiments/raw/exp-b-scaled/$name" >> "$CMDLOG"
  echo "$name rc=$rc"
}

cap_aws describe-cluster.json emr describe-cluster --cluster-id $CL
cap_aws list-steps.json emr list-steps --cluster-id $CL
SID=$(grep -o '"Id": "s-[A-Z0-9]*"' "$ORIG/list-steps.json" | head -1 | sed 's/.*"\(s-[A-Z0-9]*\)"/\1/')
echo "step id: $SID"
cap_aws describe-step.json emr describe-step --cluster-id $CL --step-id $SID
for st in RUNNING TERMINATED PROVISIONING BOOTSTRAPPING AWAITING_FULFILLMENT; do
  cap_aws list-instances-$st.json emr list-instances --cluster-id $CL --instance-states $st
done
cap_aws list-instances-ALL-no-filter.json emr list-instances --cluster-id $CL
cap_aws managed-scaling-policy.json emr get-managed-scaling-policy --cluster-id $CL
cap_aws cw-list-metrics.json cloudwatch list-metrics --namespace AWS/ElasticMapReduce --dimensions Name=JobFlowId,Value=$CL

for m in CoreNodesRunning CoreNodesPending TotalNodesRunning TotalNodesRequested YARNMemoryAvailablePercentage ContainerPending ContainerAllocated AppsRunning AppsPending IsIdle MemoryAvailableMB MemoryTotalMB; do
  cap_aws cw-$m.json cloudwatch get-metric-statistics --namespace AWS/ElasticMapReduce --metric-name $m \
    --dimensions Name=JobFlowId,Value=$CL --start-time $START --end-time $END --period 60 \
    --statistics Maximum Average Minimum
done

# local copies (no aws): src, dst-name
cp_local() {
  src=$1; name=$2
  [ -e "$ORIG/$name" ] && { echo "EXISTS $name"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  cp "$src" "$ORIG/$name"
  echo "$now cp ${src#$R/} -> experiments/raw/exp-b-scaled/$name" >> "$CMDLOG"
}
cp_local $R/target/pipeline-runs/run-ab9f209b-09f7-4383-abf9-47d4af360146-spark.json run-record-ab9f209b.json
cp_local $R/target/terraform-plans/course-c6a431d99f8d91b4e5e71d52d310a4c58c7da0db-20261120T034000Z.tfplan.meta tfplan-c6a431d-20261120T034000Z.meta

# derive account id from captured ARNs (never written to a file)
ACCT=$(cat "$ORIG"/*.json | grep -oE 'arn:aws[a-z-]*:[a-z0-9-]*:[a-z0-9-]*:[0-9]{12}:' | head -1 | sed -E 's/.*:([0-9]{12}):$/\1/')
echo "account id derived: $([ -n "$ACCT" ] && echo yes || echo no)"

for f in "$ORIG"/*.json "$ORIG"/*.meta; do
  [ -f "$f" ] || continue
  b=$(basename "$f")
  dst=$O/$b
  [ -e "$dst" ] && { echo "EXISTS archived $b"; continue; }
  h=$(shasum -a 256 "$f" | cut -d' ' -f1)
  if [ -n "$ACCT" ] && grep -q "$ACCT" "$f"; then
    n=$(grep -o "$ACCT" "$f" | wc -l | tr -d ' ')
    sed "s/$ACCT/<account>/g" "$f" > "$dst"
    echo "experiments/raw/exp-b-scaled/$b original_sha256=$h replacements=$n" >> "$RED"
  else
    cp "$f" "$dst"
  fi
done
# stderr files, if any (kept)
for f in "$ORIG"/*.stderr; do [ -f "$f" ] && { echo "STDERR present: $f"; }; done

# residual scan for any 12-digit run in the ARN position or the derived id
if [ -n "$ACCT" ]; then grep -rl "$ACCT" "$O" && echo "RESIDUAL ACCOUNT ID FOUND" || echo "scan: no residual account id in $O"; fi

# checksums into a NEW file
( cd $R/experiments/raw && find exp-b-scaled -type f ! -name 'ANALYSIS-NOTE.txt' | sort | xargs shasum -a 256 > checksums-scaled.sha256 )
wc -l $R/experiments/raw/checksums-scaled.sha256
