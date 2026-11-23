#!/bin/bash
# Phase 16 groups 1 and 2: sequential, one sbt JVM at a time. Each step logs to its own file with a final EXIT= line.
cd /Users/roserobot456/Projects/scholar_chain || exit 99
L=/Users/roserobot456/Projects/scholar_chain/target/phase16-logs
date -u +%Y-%m-%dT%H:%M:%SZ > $L/er-graph-start.txt
sbt --batch "entityResolution/test" > $L/er-graph-g1-entityResolution-test.log 2>&1
echo "EXIT=$?" >> $L/er-graph-g1-entityResolution-test.log
sbt --batch "sparkAnalytics/test" > $L/er-graph-g2-sparkAnalytics-test.log 2>&1
echo "EXIT=$?" >> $L/er-graph-g2-sparkAnalytics-test.log
sbt --batch "crossModuleTests/testOnly scholarchain.endtoend.KnownGraphBenchmarkSpec scholarchain.endtoend.DblpBenchmarkSpec scholarchain.adversarial.SparkAlgorithmOracleSpec scholarchain.adversarial.AdversarialSparkInputSpec scholarchain.contracts.ErToSparkContractSpec scholarchain.contracts.HadoopExportContractSpec" > $L/er-graph-g2-crossModule-testOnly.log 2>&1
echo "EXIT=$?" >> $L/er-graph-g2-crossModule-testOnly.log
date -u +%Y-%m-%dT%H:%M:%SZ > $L/er-graph-end.txt
echo DONE > $L/er-graph-done.txt
