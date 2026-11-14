#!/usr/bin/env bash
# Launch script for the one full check of Phase 13 (brief 28). Runs scripts/check.sh in place.
cd /Users/roserobot456/Projects/scholar_chain || exit 1
scripts/check.sh --log-dir /Users/roserobot456/Projects/scholar_chain/target/phase13-logs/check-full-gates
echo "EXIT=$?"
