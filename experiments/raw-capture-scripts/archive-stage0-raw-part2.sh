#!/bin/bash
# Part 2: describe-step of the failed windows (read-only), then copy local files with account-id redaction,
# scan, and checksum. Refuses to overwrite existing archived files.
set -u
R=/Users/roserobot456/Projects/scholar_chain
O=$R/experiments/raw/exp-b-stage0
C=$R/experiments/raw/exp-c
CMDLOG=$R/experiments/raw/CAPTURE-COMMANDS.txt
ORIG=/private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-mX4bk9/6f59b3a0-7d42-4990-a2ef-31d8b83454a2/scratchpad/orig
: "${AWS_PROFILE:?set AWS_PROFILE in the environment before running (read-only describe and list calls only)}"
export AWS_PROFILE
REG=us-east-2
mkdir -p "$ORIG"
: "${SC_ACCOUNT_ID:?set SC_ACCOUNT_ID (the 12-digit account id) in the environment; it is never written in this file}"
ACCT=$SC_ACCOUNT_ID

cap_aws() {
  out=$1; shift
  [ -e "$out" ] && { echo "EXISTS $out"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  aws "$@" --region $REG --output json > "$out" 2> "$out.stderr"
  rc=$?
  [ -s "$out.stderr" ] || rm -f "$out.stderr"
  echo "$now rc=$rc aws $* --region $REG --output json -> ${out#$R/}" >> "$CMDLOG"
}
cap_aws $O/failed-j-0053892HHLSQS3T5P8A-describe-step.json emr describe-step --cluster-id j-0053892HHLSQS3T5P8A --step-id s-09573161G4OY6UZPMC6W
cap_aws $O/failed-j-04685881TJKWBI79ZAX0-describe-step.json emr describe-step --cluster-id j-04685881TJKWBI79ZAX0 --step-id s-06466922H4JUW1BLZUO2

# local copies: src dest
cp_local() {
  src=$1; dst=$2
  [ -e "$dst" ] && { echo "EXISTS $dst"; return; }
  now=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  cp "$src" "$dst"
  echo "$now cp ${src#$R/} -> ${dst#$R/}" >> "$CMDLOG"
}
cp_local $R/target/pipeline-runs/run-05975a28-ccf7-475d-b915-054d499298c6-spark.json $O/run-record-window3-05975a28.json
cp_local $R/target/pipeline-runs/run-0f9efa89-d342-4de4-9650-45b52b58b6c8-spark.json $O/run-record-failed-0f9efa89.json
cp_local $R/target/pipeline-runs/run-3eebc980-3ca8-420b-a67a-d1d085d6072f-spark.json $O/run-record-failed-3eebc980.json
cp_local $R/target/phase15-logs/exp-b-cloud-diag/cmp/cmp.log $O/cloud-vs-local-cmp.log
cp_local $R/experiments/analysis/exp-b-plan-event-sizes.out $O/exp-b-plan-event-sizes.out
cp_local $R/target/phase15-logs/check-final/gates/check-summary.txt $O/check-summary.txt
for f in run-records.jsonl campaign-records.jsonl cmp-all.log cmp-tool-sha256.txt; do
  cp_local $R/target/phase15-logs/exp-c/$f $C/$f
done

# redact account id in every archived text/json file that contains it; keep original hash
RED=$R/experiments/raw/REDACTION-LOG.txt
for f in $O/*.json $O/*.log $O/*.out $O/*.txt $C/*; do
  [ -f "$f" ] || continue
  if grep -q "$ACCT" "$f"; then
    h=$(shasum -a 256 "$f" | cut -d' ' -f1)
    cp "$f" "$ORIG/$(basename $f)"
    n=$(grep -o "$ACCT" "$f" | wc -l | tr -d ' ')
    sed -i '' "s/$ACCT/<account>/g" "$f"
    echo "${f#$R/} original_sha256=$h replacements=$n" >> "$RED"
  fi
done
