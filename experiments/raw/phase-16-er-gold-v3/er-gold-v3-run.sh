#!/bin/bash
# Phase 16 group 1 v3: EvalMain on the filtered decisions, -Xmx4g, 30 minute bound. One sbt JVM.
cd /Users/roserobot456/Projects/scholar_chain || exit 99
LOGD=/Users/roserobot456/Projects/scholar_chain/target/phase16-logs
OUTD=/Users/roserobot456/Projects/scholar_chain/target/phase16-er-gold-v3
V=$LOGD/er-gold-v3-verdict.txt
date -u +%Y-%m-%dT%H:%M:%SZ > $LOGD/er-gold-v3-start.txt
sbt -J-Xmx4g --batch "entityResolution/runMain scholarchain.entityresolution.eval.EvalMain items=modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl labels=modules/entity-resolution/review-queue/er-researcher-v1/labeling/gold-labels.jsonl decisions=target/phase16-er-gold-v3/decisions-filtered.jsonl split=EVALUATION out=target/phase16-er-gold-v3/eval seed=review-v1 tuning=30" > $LOGD/er-gold-v3-eval.log 2>&1 &
PID=$!
T=0
RC=
while kill -0 $PID 2>/dev/null; do
  if [ $T -ge 1800 ]; then
    echo "TIMEOUT after 1800 s: killing sbt launcher $PID and children" >> $LOGD/er-gold-v3-eval.log
    pkill -P $PID 2>/dev/null
    kill $PID 2>/dev/null
    sleep 5
    RC=TIMEOUT
    break
  fi
  sleep 3
  T=$((T+3))
done
if [ -z "$RC" ]; then wait $PID; RC=$?; fi
echo "EXIT=$RC" >> $LOGD/er-gold-v3-eval.log
EOK=1
if grep -q "OutOfMemoryError" $LOGD/er-gold-v3-eval.log; then echo "EVAL CHECK FAIL: OutOfMemoryError in log" >> $V; EOK=0; fi
if grep -q "EVALUATION REFUSED" $LOGD/er-gold-v3-eval.log; then echo "EVAL CHECK FAIL: EVALUATION REFUSED in log" >> $V; EOK=0; fi
if [ ! -f $OUTD/eval/evaluation-report.json ]; then echo "EVAL CHECK FAIL: evaluation-report.json missing" >> $V; EOK=0; fi
echo "EVAL sbt rc=$RC verdict_ok=$EOK" >> $V
date -u +%Y-%m-%dT%H:%M:%SZ > $LOGD/er-gold-v3-end.txt
echo DONE > $LOGD/er-gold-v3-done.txt
