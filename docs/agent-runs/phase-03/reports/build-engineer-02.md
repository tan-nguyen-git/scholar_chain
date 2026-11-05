# Build engineer report — cross-module test classpath

STATUS: COMPLETE  
OWNER: build-engineer  
WORK ORDER: Add only the dependencies needed for the local Hadoop/Spark enrichment integration test to the `crossModuleTests` classpath, without changing production dependency or assembly scopes.  
FILES CREATED: `docs/agent-runs/phase-03/reports/build-engineer-02.md`  
FILES MODIFIED: `build.sbt`  
COMMANDS RUN: `sbt -batch "crossModuleTests/Test/compile"` — exit 0; two Scala test sources compiled.  
TEST RESULTS: The cross-module integration test compiled. The orchestrator reports the final full `sbt -batch check` passed with exit 0: 322 core, 3 Hadoop, 11 entity-resolution, 2 Spark, 4 cross-module (including the source-derived enrichment integration), and 43 dataset-validation tests passed.  
VALIDATION RESULTS: Formatting and dependency-ledger verification passed in the full check. Added direct ledger-pinned Hadoop client API/runtime `3.4.2` and Spark SQL `4.1.1` dependencies to `crossModuleTests` at `% Test` scope, plus the `scala-xml_3` exclusion already required for the Spark 2.13 artifact. The dependencies are only on the test-only, nonpublished `crossModuleTests` project. Production module declarations and assembly scopes were not changed by this repair.  
ASSUMPTIONS: The dependency versions continue to come from `project/dependency-ledger.properties` through the existing ledger helper.  
RISKS: None identified for production or packaged jobs; integration tests require the test-scoped local Hadoop/Spark runtime dependencies.  
MANUAL ACTION REQUIRED: None for this build change.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: None.  
NEXT GATE: Independent S13 review of the integrated changes.
