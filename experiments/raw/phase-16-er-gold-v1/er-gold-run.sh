#!/bin/bash
# Phase 16 group 1 (gold set): resolve, then evaluate. One sbt JVM at a time. Each step logs with a final EXIT= line.
cd /Users/roserobot456/Projects/scholar_chain || exit 99
date -u +%Y-%m-%dT%H:%M:%SZ > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-start.txt
sbt --batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=datasets/scale-cohorts/dblp-2026-11-01/dblp-50000.jsonl.gz samples=datasets/samples adjudication=stub-abstain out=target/phase16-er-gold/er-researcher-v1 run=run-16e60000-0001-4000-8000-000000000001 decided=2026-11-23T12:00:00Z code=2f268b0f56ac8793e43b9bd01a19c5d90d0208ef" > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-resolve.log 2>&1
RC=$?
echo "EXIT=$RC" >> /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-resolve.log
if [ "$RC" = "0" ]; then
  sbt --batch "entityResolution/runMain scholarchain.entityresolution.eval.EvalMain items=modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl labels=modules/entity-resolution/review-queue/er-researcher-v1/labeling/gold-labels.jsonl decisions=target/phase16-er-gold/er-researcher-v1/decisions.jsonl split=EVALUATION out=target/phase16-er-gold/eval seed=review-v1 tuning=30" > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-eval.log 2>&1
  echo "EXIT=$?" >> /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-eval.log
else
  echo "SKIPPED: resolve exit $RC" > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-eval.log
  echo "EXIT=SKIPPED" >> /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-eval.log
fi
date -u +%Y-%m-%dT%H:%M:%SZ > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-end.txt
echo DONE > /Users/roserobot456/Projects/scholar_chain/target/phase16-logs/er-gold-done.txt
