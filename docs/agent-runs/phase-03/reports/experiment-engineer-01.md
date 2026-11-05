```text
STATUS: BLOCKED-ON  
OWNER: experiment-engineer  
WORK ORDER: Prepare a reproducible multi-size scale experiment plan; run local measurements only if the required implementation and gates are available. No paid resources.  
FILES CREATED: [scale-v1.yaml](/Users/roserobot456/Projects/scholar_chain/experiments/manifests/scale-v1.yaml), [scale-v1-plan.md](/Users/roserobot456/Projects/scholar_chain/reports/experiments/scale-v1-plan.md)  
FILES MODIFIED: None  
COMMANDS RUN: Parsed the checked-in DBLP XML with Python’s standard XML parser after resolving its named entities; calculated counts for records with a DOI and at least two authors. Checked Hadoop/Spark source directories and the approved script registry.  
TEST RESULTS: No experiment ran, so there are no raw run files or performance measurements.  
VALIDATION RESULTS: The sample contains 7 records; 5 meet the DOI-plus-two-authors criterion, with 13 author mentions and 12 raw coauthor pairs before identity resolution or edge deduplication. The Hadoop and Spark source directories are empty, and the approved script registry is empty.  
ASSUMPTIONS: Planned nested cohort sizes are 1,000, 10,000, and 50,000 qualifying DBLP publications from one pinned snapshot; the existing 5-publication sample is only a smoke baseline.  
RISKS: Those small cohorts cannot establish full-corpus performance or elasticity. The current working tree is uncommitted, and the experiment rules require a recorded production revision with passing `sbt check`.  
MANUAL ACTION REQUIRED: None for this planning work. Paid execution requires a concrete costed AWS plan and human approval.  
BLOCKED-ON OWNER: Hadoop/Spark implementation owners, infra-engineer, and human architect for the required script registration, approved environment, and costed approval.  
BLOCKED-ON EVIDENCE: Empty Hadoop/Spark source directories; `docs/agents.md` section 8 says the script registry is empty; no qualifying production revision is available to measure.  
NEXT GATE: Implement and validate the distributed pipeline, register its approved execution script, acquire the authentic bounded DBLP cohorts, then obtain approval for any paid run.
```
