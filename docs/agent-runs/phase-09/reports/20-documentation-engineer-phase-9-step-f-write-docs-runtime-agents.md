# Report 20: documentation-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:45:33.354Z

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: Phase 9 step f. Write `docs/runtime-agents.md`, the Phase 9 report (spec lines 1484-1575, report contents at spec line 1561).

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/docs/runtime-agents.md

FILES MODIFIED: none. No source, prompt, test or constitutional file was changed. README.md was not touched: the repository has no README and no docs index, the same as in embeddings.md.

COMMANDS RUN (all read-only, no sbt):
- `ls` of docs, prompts, tests and `target/phase9-logs`.
- `wc -l` on the source files.
- `grep` and `sed -n` reads of the core, storage and rag sources and of the logs.
- `shasum -a 256` over the 5 prompt and schema files.
- `python3 -I` to count fields in the two benchmark JSON files.
- `find ... -newer <log>` to check log freshness.
- `git status --short docs README.md`.
- `ls` link checks.

TEST RESULTS (command replay): I replayed none. The work order forbids sbt, so the "How to rerun" section (section 14) marks all five commands UNVERIFIED by the author and quotes the last log the orchestrator read:
- `core-fix.log:1178`: "Tests: succeeded 1151, failed 0, canceled 0"; `:1185` EXIT=0
- `storage.log:390`: "Tests: succeeded 278, failed 0, canceled 4"; `:397` EXIT=0. This log is dated 2026-11-10 23:48, before the core D6 change. This is LOW-5.
- `rag-round5.log:266`: "Tests: succeeded 237, failed 0, canceled 0"; `:273` EXIT=0
- `cross-module-round6.log:821`: "Tests: succeeded 598, failed 0, canceled 0"; `:824` EXIT=0
- `sbt check`: there is no Phase 9 log yet.

Observed by the author:
- `shasum` output matches the registry exactly for all five hashes: 4187ecd5…, 054333d8…, a2fc43b8…, 344e7d10…, 36aee684….
- `find -newer` printed nothing for core, storage, rag/prompts and tests. No source is newer than its last log.

VALIDATION RESULTS (link check, quoted):
```
OK ../prompts/registry.json
OK ../tests/resources/benchmark/derive/README.md
OK ../tests/resources/benchmark/v1/dblp-1k.json
OK ../tests/resources/benchmark/v1/known-graph.json
OK agent-runs/phase-09/STATE.md
OK agent-runs/phase-09/prompt.md
OK agents.md
OK embeddings.md
OK entity-resolution.md
OK spark-jobs.md
OK storage.md
```
- Every repo-relative path in backticks resolved OK.
- The first pass found one MISSING path, the abbreviation `modules/rag/.../runtime/`. I replaced it with the full path `modules/rag/src/main/scala/scholarchain/rag/runtime/`, and `ls -d` confirms that path exists.
- A later `ls` confirmed the bare rag file names, NameSimilarity.scala, FakeNeptunedataClient.scala, the 4 cited logs and the 5 new goldens.
- I fixed off-by-one log line citations after a `grep -n` check (lines 619-620, 738, 750, 754).

ASSUMPTIONS:
- The DBLP log line "questions that reached the semantic stage=11, with relevance labels=0" means the stage ran and recorded the not-configured gap. This is labelled ASSUMPTION in section 10.1.
- My note on decision 14 ("superseded in effect by decision 16") is my reading of STATE, and the doc says so.

RISKS / WHAT I COULD NOT VERIFY (each is marked in the doc):
- Gate status. The doc states plainly that the gate is not met:
  - The full `sbt check` has not run.
  - The last recorded review (#3) is REJECT on B1. The planned narrow re-review of the B1 delta has no result in STATE, so no APPROVE is recorded.
  - Both suites are PENDING_HUMAN_APPROVAL.
- I did not find the numeric tolerance constant (5e-5) in the verifier source. It is stated only in prompt 1.1.0, and the doc marks it UNVERIFIED in code.
- The token counts that LocalRuleModel reports are UNVERIFIED.
- The empty `sources=` on the DBLP candidate log lines (287-289) is not explained. It is UNVERIFIED whether DBLP candidates carry source identifiers.
- That compiled PromptTexts matches the files depends on PromptRegistrySpec, which I did not run.
- Everything else marked agent-reported is quoted from STATE. Examples: the python rewrite, the 624-char metadata (this one is also observed in the log), and the empty APPROXIMATE_BETWEENNESS ranking.
- The spec file is outside the repo, so I cite it by line in text, not as a link.
- Possible code/doc disagreement for the orchestrator: decision 16 says the model's text is "kept only in the audit", but the persisted audit object holds neither the text nor its hash. The text is in memory only, and the hash is in the report. This is listed as a deviation in section 13 and is already a scheduled item in STATE.

MANUAL ACTION REQUIRED:
- The human approves or rejects the two benchmark suites.
- Record the B1 re-review verdict in STATE.
- Re-date the doc when Phase 9 is committed.
- The final sbt check runs after this docs step, so if it changes any figure, this doc needs a rerun.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: narrow re-review of the B1 delta (code-reviewer), then the one full `sbt check` (test-engineer, step g), then human gate review.
