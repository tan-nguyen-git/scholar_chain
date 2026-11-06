# Report 05: hadoop-engineer, local J09 export of the DBLP 1k cohort

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE. No source, test, doc or build file changed; `sbt check` not run by that agent.

## Observed

- Output root (gitignored): `modules/hadoop/target/phase6-runs/dblp-1000/`, Hadoop run id `run-6a1b2c3d-0002-4000-8000-000000000002`, dataset dblp, version 2026-11-01, `large=30 max=500`, 4 partitions.
- J01 1000 accepted, 0 rejected. J07 1000 teams. J08 1996 pairs emitted of 1996 expected. J09 6398 records = 1000 work + 2402 mention + 1000 team + 1996 pair; topics and institutions 0 (DBLP carries none). Six `_manifest.json` files passed the job's own validation.
- Mention-id set equals the ER run's 2402 mention ids (both directions empty). The ER file has no workId or position, so (workId, position) pairs were not compared directly.
- Largest team 9; 0 oversize teams; the oversize paths were not exercised by this cohort.
- SHA-256 of each concatenated family is in the agent's report; computed by a scratch script, not a repository tool.

## Launch (scratch, not a repository recipe)

`sbt hadoop/runMain` cannot run `JobMain`: Provided-scope Hadoop is missing from the run classpath (NoClassDefFoundError). The agent exported `hadoop/Test/fullClasspath` and ran plain `java -cp ... scholarchain.hadoop.runtime.JobMain job=dblp-extract|team|pairs|export ...`. Scratch helper script is in the session scratchpad, not in the repo. A reproducible launch recipe is a build-engineer follow-up.

## Open

- Determinism not re-checked in this run.
- Guard D8 false positive on a redirect whose text mentioned a build file; not bypassed.
- Docs text for `docs/hadoop-jobs.md` sections 9 and 10 is in the agent's report (stale Spark-gap bullet, run recipe).
- Pair and team records carry `exact-v1`; Spark remaps.
