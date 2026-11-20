#!/bin/bash
# Archive Stage 0 baseline raw data (S18, experiment-engineer). Read-only AWS calls only.
# Raw files are written once; the script refuses to overwrite.
set -u
R=/Users/roserobot456/Projects/scholar_chain
O=$R/experiments/raw/exp-b-stage0
C=$R/experiments/raw/exp-c
CMDLOG=$R/experiments/raw/CAPTURE-COMMANDS.txt
: "${AWS_PROFILE:?set AWS_PROFILE in the environment before running (read-only describe and list calls only)}"
export AWS_PROFILE
REG=us-east-2
mkdir -p "$O" "$C"
: > /dev/null

cap_aws() { # outfile, args...
  out=$1; shift
  [ -e "$out" ] && { echo "EXISTS $out"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$out" 2> "$out.stderr"
  rc=$?
  [ -s "$out.stderr" ] || rm -f "$out.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> ${out#$R/}" >> "$CMDLOG"
}

W3=j-04672041CTG0LNKRG4LZ
S3STEP=s-06139932DXT336JLP62U
cap_aws $O/window3-describe-step.json emr describe-step --cluster-id $W3 --step-id $S3STEP
cap_aws $O/window3-list-steps.json emr list-steps --cluster-id $W3
cap_aws $O/window3-describe-cluster.json emr describe-cluster --cluster-id $W3
cap_aws $O/window3-list-instances-CORE.json emr list-instances --cluster-id $W3 --instance-group-types CORE
cap_aws $O/window3-list-instances-MASTER.json emr list-instances --cluster-id $W3 --instance-group-types MASTER
for cl in j-04685881TJKWBI79ZAX0 j-0053892HHLSQS3T5P8A; do
  cap_aws $O/failed-$cl-describe-cluster.json emr describe-cluster --cluster-id $cl
  cap_aws $O/failed-$cl-list-steps.json emr list-steps --cluster-id $cl
done
