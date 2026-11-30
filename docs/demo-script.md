# ScholarChain demonstration script

Stage S19, documentation-engineer, 2026-11-23. Repository HEAD: `7c7e0b5b59b93519def624a00c9556a135b1b7b4`, branch `phase-13`.

**Note 2026-11-30: the human recorded a video, "ScholarChain demo final", at https://www.youtube.com/watch?v=dB-O5cd6D6s ; it follows this script (link only; audio UNVERIFIED by any agent). The text below is the earlier text of 2026-11-23 and is unchanged.**

**No demonstration video exists.** Deliverable D19 (narrated video) is NOT MET. The human's emulator video and the D19 questions are still pending (`docs/agent-runs/phase-15/human-decision.md`, item b). This file is a script for a live demonstration by the human, or a source for a video. I did not record, narrate or rehearse it.

Rules for the presenter:

- Every command below exists in the repository. Each is marked with how it was checked: REPLAYED (I ran it on 2026-11-23, output quoted), RECORDED (a committed or archived record shows it ran, source named), or NOT REPLAYED.
- Steps that need AWS, Docker or sbt are marked OPTIONAL, NOT RUN. Phase 17 is offline only (`docs/agent-runs/phase-17/work-order.md`, decision 2). Do not run a cloud step without the human's approval and the cost estimate (`docs/agents.md` section 7).
- Show the limits as well as the results: the section "Say this out loud" lists them.
- Secrets: never display a token, an account number or a `.env*` file. Names of variables are fine.

## Part A. Offline, no cloud (about 10 minutes)

### A1. The constitution and the one-writer rule (talking points, no command)

Show `CLAUDE.md` and `docs/agents.md` (sections 3 and 6: ownership map, stages S00 to S21). State that the main session is the orchestrator and 18 subagents each own one artifact class. Say that the files are quoted, not restated, in the documentation. Source: [`agents.md`](agents.md).

### A2. Evidence trail

```bash
ls docs/agent-runs
```

Shows phase 00 to phase 17 directories. NOT REPLAYED as a command, but the directory listing was read during this batch and holds `phase-00` to `phase-17`, `README.md`, `evidence-audit.md`, `provenance-ledger.md`, `tool-versions.md`. Open [`agent-runs/phase-15/human-decision.md`](agent-runs/phase-15/human-decision.md) and [`agent-runs/phase-16/human-decision.md`](agent-runs/phase-16/human-decision.md) as examples of human gates.

### A3. Frozen evidence verifies (REPLAYED)

```bash
cd datasets/benchmarks/retrieval-answer-v1 && shasum -a 256 -c checksums.sha256
cd experiments/raw/phase-16-er-gold-v3 && shasum -a 256 -c SHA256SUMS
cd experiments/raw/phase-16-factory-metrics-v3 && shasum -a 256 -c SHA256SUMS
```

Observed on 2026-11-23: every line shown ended `OK` (tails of the outputs: `questions.jsonl: OK`, `evaluation-report.json: OK`, `filter-proof.json: OK`; for the factory directory the count of non-OK lines was 0). Run each from the repository root in its own shell, because the commands above change directory.

### A4. The entity-resolution result and why it is not an accuracy claim (REPLAYED)

```bash
jq -c '.researcherIdentity.overall' experiments/raw/phase-16-er-gold-v3/evaluation-report.json
```

Observed: `tp` 59, `fp` 0, `fn` 15, `tn` 42, `n` 165, `precision` 1, `recall` 0.7972972972972973, `f1` 0.8872180451127819, `coverage` 0.6121212121212121, `cannotDetermineExcluded` 3. Explain with [`evaluation.md`](evaluation.md) section 2: labels are model-suggested and human-reviewed, the sample is stratified and below 200, adjudication was a stub.

### A5. Script hygiene (REPLAYED)

```bash
bash -n scripts/check.sh
shellcheck scripts/check.sh
shasum -a 256 scripts/check.sh
```

Observed: `bash -n` and `shellcheck` (version 0.11.0) exit 0 for all ten scripts; the `check.sh` hash is `ddbbaddadd33a6be6ac7bbb5a719e0f53e5e5a144d8be650715ef30ee4c364d7`, equal to the registered value in `docs/agents.md` section 8. Show the usage blocks in [`runbook.md`](runbook.md) section 1.

### A6. Factory metrics regenerate (RECORDED, optional replay)

```bash
python3 -I experiments/analysis/phase-16-factory-metrics.py <new empty scratch directory>
```

Do not point the output at the frozen raw directory: it refuses (`REFUSED: ... exists and is not empty. Raw results are written once.`). Recorded in Phase 16: it printed `{"head": "2f268b0f56ac8793e43b9bd01a19c5d90d0208ef", "reports": 204, "reviewer_reports": 59, "review_items": 448, "annotations": 58, "annotations_quote_missing": 0}` where `reviewer_reports` is `len(revfiles)`: 54 `code-reviewer` reports plus 5 `review-findings.md` fallback files, so it is not the 54 verdict count used in the evaluation and final report; and the 13 outputs matched the frozen checksums ([`phase-16-evaluation.md`](phase-16-evaluation.md) section 6.1). NOT REPLAYED by me in this batch.

## Part B. Local build and tests (OPTIONAL, NOT RUN, long)

One sbt JVM at a time (`docs/agents.md` section 16 rule 2). Check first: `ps -axo pid,command | grep "[j]ava.*sbt"`.

```bash
sbt check
scripts/check.sh
```

NOT REPLAYED. `sbt check` is the definition of done. Latest recorded result (2026-11-29): the third clean-clone check PASSED, `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=1ea04e3aa6def473ac6e5bac16d4362fa2dad725 tree=clean`, 3328 succeeded, 0 failed, 64 canceled ([`release-manifest.md`](release-manifest.md) section 12). Say plainly that it passes because data-dependent tests cancel in a clone (ORCID sample content and the ORCID DOI enrichment path are not verified there), and that two earlier clean-clone checks FAILED, `check.sh FAIL exit=5` at `7c3b067` and at `d4040740d0c3ee084a7c2b0541c70c29c454298a`. Do not claim the clone check covers the git-ignored data. The earlier green check is the dirty-tree Phase 17 full check, `check.sh OK exit=0 sha=7c7e0b5b59b93519def624a00c9556a135b1b7b4 tree=dirty`, 3388 succeeded (sum of nine `Tests:` lines), 0 failed, 4 canceled, script tests 96/0/0, tfsec 0 high; the project mapping is INFERRED ([`release-manifest.md`](release-manifest.md) sections 8 and 9). Earlier history, Phase 16: second `scripts/check.sh` exit 0 on a dirty tree (about 18.5 minutes for the sbt gate, `[success] Total time: 1111 s`); per-project test totals in [`evaluation.md`](evaluation.md) section 7. Say that the first Phase 16 run failed on one intermittent test, and that the first two clean-checkout runs failed before the third passed.

## Part C. Local service and query (OPTIONAL, NOT RUN, needs Docker and a built image)

```bash
sbt dockerLocal
scripts/smoke-test.sh --local
```

NOT REPLAYED (Docker and sbt are out of scope for Phase 17). Recorded: two local runs on 2026-11-13 ended `SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11`, from a dirty-tree image over a bounded fixture export, with the rule-based local model and in-memory stores ([`services.md`](services.md) section 14). The script's executor is deploy-engineer (`docs/agents.md` section 8), so the human or that agent runs it, not the documentation agent.

If the presenter has the service running, the query shape is the one in [`services.md`](services.md) section 15:

```bash
curl --noproxy '*' -s http://127.0.0.1:8080/healthz
```

Recorded expected body: `{"status":"ok"}` (observed on the 2026-11-18 cloud run, [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md); the local port mapping depends on how the container was started). A query is `POST /v1/query` with a bearer token in `Authorization`, a fresh lower-case UUID in `Idempotency-Key`, and body `{"question":"How many coauthors does Ada Lovelace have?","mode":"AUTO"}` (an example file; the local fixture's names differ, and the smoke script used "How many coauthors does Mustafa Bilgic 0001 have?"). Then `GET /v1/jobs/{jobId}/result`, `GET /v1/evidence/{evidenceId}` and `GET /v1/explain/{queryId}`. Never show the token. Tokens come from the environment names `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` (values never written down).

## Part D. Cloud evidence, shown from the archive, not rerun

Do not run these. Show the records.

1. The deployed query of 2026-11-18, observed by the orchestrator: [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md). Question "How many coauthors does Jiawei Han 0001 have?", outcome ANSWERED, 3 claims VERIFIED, provenance with dataset `dblp` version `2026-11-01`, 13,813 ms latency. Say that correctness against DBLP was not checked and that this is one request.
2. The elasticity windows: [`exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) (scale-out 1 to 3 and back, n = 1) and [`exp-b-scaled-window-results-v1.md`](../reports/experiments/exp-b-scaled-window-results-v1.md) (no scale-out).
3. The failures: [`emr-elasticity-attempt-2026-11.md`](emr-elasticity-attempt-2026-11.md) and [`runbook.md`](runbook.md) section 5.
4. Costs: [`agent-runs/phase-15/cost-ledger.md`](agent-runs/phase-15/cost-ledger.md): USD 5.64 combined reading on 2026-11-23 against the USD 25 cap, RELAYED, before-credits status unconfirmed.

Cloud commands that exist, for completeness, each needing the human's approval and each NOT RUN: `scripts/plan.sh`, `scripts/deploy.sh`, `scripts/smoke-test.sh`, `scripts/run-bounded-pipeline.sh`, `scripts/rollback.sh`, `scripts/cleanup.sh` (usage in [`runbook.md`](runbook.md)). Terraform apply and destroy are run only by the human.

## Say this out loud (limits)

- No video, no latency percentiles, no load test.
- Retrieval and answer quality were NOT RUN. The 63-question benchmark exists and is unreviewed.
- Entity resolution: labels are model-suggested and human-reviewed; precision 1.0 is not an accuracy claim.
- Cloud results are single windows. Neptune never ran on a real engine. OpenSearch was not implemented.
- Costs: computed values are not bills.
- Cleanup was not rehearsed, and no before-and-after inventory exists.

See [`final-report.md`](final-report.md) section 11 for the full list of spec gates not met.
