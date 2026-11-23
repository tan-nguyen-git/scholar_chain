#!/bin/bash
# Phase 16 group 1 v2: resolve (-Xmx8g), then evaluate (-Xmx12g). One sbt JVM at a time. 90 minute bound per invocation.
cd /Users/roserobot456/Projects/scholar_chain || exit 99
LOGD=/Users/roserobot456/Projects/scholar_chain/target/phase16-logs
OUTD=/Users/roserobot456/Projects/scholar_chain/target/phase16-er-gold-v2
V=$LOGD/er-gold-v2-verdict.txt
date -u +%Y-%m-%dT%H:%M:%SZ > $LOGD/er-gold-v2-start.txt

run_bounded() {
  # $1 = log file, $2 = xmx, $3 = sbt command
  sbt -J-Xmx$2 --batch "$3" > "$1" 2>&1 &
  PID=$!
  T=0
  while kill -0 $PID 2>/dev/null; do
    if [ $T -ge 5400 ]; then
      echo "TIMEOUT after 5400 s: killing sbt launcher $PID and its java children" >> "$1"
      pkill -P $PID 2>/dev/null
      kill $PID 2>/dev/null
      sleep 5
      echo "EXIT=TIMEOUT" >> "$1"
      return 124
    fi
    sleep 5
    T=$((T+5))
  done
  wait $PID
  RC=$?
  echo "EXIT=$RC" >> "$1"
  return $RC
}

run_bounded $LOGD/er-gold-v2-resolve.log 8g "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=datasets/scale-cohorts/dblp-2026-11-01/dblp-50000.jsonl.gz samples=datasets/samples adjudication=stub-abstain out=target/phase16-er-gold-v2/er-researcher-v1 run=run-16e60000-0002-4000-8000-000000000002 decided=2026-11-23T12:00:00Z code=2f268b0f56ac8793e43b9bd01a19c5d90d0208ef"
RRC=$?
date -u +%Y-%m-%dT%H:%M:%SZ > $LOGD/er-gold-v2-resolve-end.txt

OK=1
if grep -q "OutOfMemoryError" $LOGD/er-gold-v2-resolve.log; then echo "RESOLVE CHECK FAIL: OutOfMemoryError in log" >> $V; OK=0; fi
if grep -q "^Exception in thread" $LOGD/er-gold-v2-resolve.log; then echo "RESOLVE CHECK FAIL: uncaught exception trace in log" >> $V; OK=0; fi
if [ ! -s $OUTD/er-researcher-v1/cluster-assignments.jsonl ]; then echo "RESOLVE CHECK FAIL: cluster-assignments.jsonl missing or empty" >> $V; OK=0; fi
if [ ! -f $OUTD/er-researcher-v1/run-summary.json ]; then echo "RESOLVE CHECK FAIL: run-summary.json missing" >> $V; OK=0; fi
if [ -f $OUTD/er-researcher-v1/decisions.jsonl ]; then
  if [ "$(tail -c 1 $OUTD/er-researcher-v1/decisions.jsonl | od -An -c | tr -d ' ')" != '\n' ]; then echo "RESOLVE CHECK FAIL: decisions.jsonl does not end with a newline" >> $V; OK=0; fi
else
  echo "RESOLVE CHECK FAIL: decisions.jsonl missing" >> $V; OK=0
fi
echo "RESOLVE sbt rc=$RRC verdict_ok=$OK" >> $V

if [ "$OK" = "1" ]; then
  run_bounded $LOGD/er-gold-v2-eval.log 12g "entityResolution/runMain scholarchain.entityresolution.eval.EvalMain items=modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl labels=modules/entity-resolution/review-queue/er-researcher-v1/labeling/gold-labels.jsonl decisions=target/phase16-er-gold-v2/er-researcher-v1/decisions.jsonl split=EVALUATION out=target/phase16-er-gold-v2/eval seed=review-v1 tuning=30"
  ERC=$?
  EOK=1
  if grep -q "OutOfMemoryError" $LOGD/er-gold-v2-eval.log; then echo "EVAL CHECK FAIL: OutOfMemoryError in log" >> $V; EOK=0; fi
  if grep -q "EVALUATION REFUSED" $LOGD/er-gold-v2-eval.log; then echo "EVAL CHECK FAIL: EVALUATION REFUSED in log" >> $V; EOK=0; fi
  if [ ! -f $OUTD/eval/evaluation-report.json ]; then echo "EVAL CHECK FAIL: evaluation-report.json missing" >> $V; EOK=0; fi
  echo "EVAL sbt rc=$ERC verdict_ok=$EOK" >> $V
else
  echo "SKIPPED: resolve checks failed" > $LOGD/er-gold-v2-eval.log
  echo "EXIT=SKIPPED" >> $LOGD/er-gold-v2-eval.log
  echo "EVAL skipped" >> $V
fi
date -u +%Y-%m-%dT%H:%M:%SZ > $LOGD/er-gold-v2-end.txt
echo DONE > $LOGD/er-gold-v2-done.txt
