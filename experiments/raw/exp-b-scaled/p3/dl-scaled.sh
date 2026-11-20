#!/bin/bash
export AWS_PROFILE=scholarchain-admin
D=/Users/roserobot456/Projects/scholar_chain/target/phase15-runs/exp-b-scaled-cloud-out/out
mkdir -p "$D"
aws s3 sync s3://scholarchain-course-curated-tnguy387/experiments/elasticity-v1/out/10000/run=run-ab9f209b-09f7-4383-abf9-47d4af360146/ "$D" --only-show-errors
echo "SYNC_EXIT=$?"
echo "OBJECTS:"
find "$D" -type f | wc -l
echo "BYTES:"
find "$D" -type f -exec stat -f %z {} + | awk '{s+=$1} END {print s}'
echo "SUCCESS:"
find "$D" -name _SUCCESS | wc -l
echo EXIT=0
