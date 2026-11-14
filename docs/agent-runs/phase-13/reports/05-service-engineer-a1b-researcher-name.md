# Report 05: service-engineer, step a1b (answering researcher name)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 05: service-engineer, step a1b (Phase 13): a known-answering researcher name for the local smoke test". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE. OWNER: service-engineer. No hook block reported; no SubagentStop block seen when the report was written.

## Files
Created: launch script `target/phase13-logs/a1b-services-test.sh`, logs `a1b-services-test-run1.log` (one E175 warning at line 408, fixed with `val _ =`) and `a1b-services-test.log` (run 2, clean).
Modified: `modules/services/src/test/scala/scholarchain/services/BindAndStartSpec.scala` only (still untracked from a1). The fixture-export test was replaced by "answer the same first candidate name in two independent starts, the second with the container recipe, with evidence and provenance". Candidates: 2015-2018 metric with more than 0 distinct coauthors, unique display name, sorted by researcherId, first five; question template at line 318. Run 1 loopback arguments; run 2 `--bind-host 0.0.0.0 --allow-non-loopback-bind`, port 0; both with `modules/services/container/scholarchain-local.conf`. One `SMOKE-CANDIDATE` line per question (names only in run 1) and a `SMOKE-NAME` line. Asserts same outcomes in order and same first ANSWERED name in both runs; for every ANSWERED result checks claims with evidenceIds, provenance sources, `run-*` pipelineRunId; `evidence[0].href` matches `/v1/evidence/ev:[0-9a-f]{64}`; every evidence href returns 200 with non-null provenance; replay with same key and body returns 200, `Idempotent-Replayed: true`, same queryId and jobId. Cancels when the export is absent. No main sources changed in this step.

## Test results (agent-reported; orchestrator re-observed, see below)
Run 2: 92 tests, 0 failed, 0 canceled, `EXIT=0`, 0 warn/error. Count stays 92 because a test was replaced.

## Answer
- Name to use: `Mustafa Bilgic 0001` (the ` 0001` is the DBLP disambiguation suffix, part of the display name in the fixture).
- Question: `How many coauthors does Mustafa Bilgic 0001 have?`; body `{"question":"How many coauthors does Mustafa Bilgic 0001 have?"}`.
- Outcomes: candidates 1-4 ANSWERED (Mustafa Bilgic 0001, Kirill Kogan, Robin Kothari, Fahad Panolan), candidate 5 `Yasmine N. El-Glaly` REJECTED_PLAN (probably the "N." in the name; not investigated; planner is rag-engineer's).

## Smoke script request shape against docs/services.md (agent comparison, all matched)
POST `/v1/query` (services.md s2 line 65; smoke-test.sh 608); Bearer token 64-hex fits 32..512 b64token (s7 line 253; smoke 318, 344); one lowercase UUID `Idempotency-Key` (s6 line 239, s8 line 265; smoke 329, 606); `Content-Type: application/json` with Content-Length via `--data-binary @file` (smoke 330); body `{question}` only, mode defaults to AUTO (s6 232-235; smoke 605); evidence fetch with read token (s10; smoke 648); 401 expects `UNAUTHENTICATED` with Bearer challenge (s3.1 line 83; smoke 685-687); 404 expects `EVIDENCE_NOT_FOUND` (s3.1 line 98; smoke 694).
Mismatches for infra-engineer: (1) `smoke-test.sh` line 55 cites `BindAndStartSpec.scala` line 345 (now 318); (2) lines 59-63 say the names are in no log (now in `a1b-services-test.log` lines 82-92); required `--researcher-name` (lines 412-413) could default to `Mustafa Bilgic 0001`.

## Assumptions and risks
The container gives the same outcome as the in-process run (UNVERIFIED, no Docker run); determinism rests on no model provider (LocalRuleModel) and sorted candidates, two samples not a proof. The name depends on the git-ignored Phase 8 export; if regenerated differently the `SMOKE-NAME` line shows the change. The smoke script's own run is unobserved.

NEXT GATE: infra-engineer updates `smoke-test.sh`; code-reviewer reviews `BindAndStartSpec.scala`; a human-authorised local Docker smoke run; the phase's one full `sbt check` clears the marker.

## Orchestrator observation (2026-11-13)
Read `target/phase13-logs/a1b-services-test.log`: `SMOKE-CANDIDATE run=1` lines 1-5 as quoted above (four ANSWERED, `Yasmine N. El-Glaly` REJECTED_PLAN), `SMOKE-NAME ... name=[Mustafa Bilgic 0001] ... stable-across-runs=true`, `Tests: succeeded 92, failed 0, canceled 0`, `EXIT=0`, warn/error count 0; no sbt JVM running afterwards. Not observed: the test code, the smoke script request shape comparison, any container run.
