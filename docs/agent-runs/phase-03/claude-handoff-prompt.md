# Claude Code handoff prompt — continue Phase 3

Copy the prompt below into Claude Code from the repository root.

---

You are taking over the existing ScholarChain work from Codex. Continue the current **Phase 3** work; do not begin Phase 4. Preserve the working tree and every existing uncommitted change. Do not reset, clean, overwrite, or commit anything.

## Recover the current state first

Read `CLAUDE.md`, `docs/agents.md`, the relevant `.claude/agents/*.md` role definitions, the assignment/project specification at `../scholar_chain_spec.md`, and these current Phase 3 records:

- `docs/agent-runs/phase-03/professor-clarification-work-order.md`
- `docs/agent-runs/phase-03/review-findings.md`
- `docs/agent-runs/phase-03/repairs.md`
- `docs/agent-runs/phase-03/command-output.md`
- `docs/agent-runs/phase-03/reports/code-reviewer-04.md`
- `reports/experiments/scale-v1-plan.md`
- `experiments/manifests/scale-v1.yaml`

Inspect `git status` and the current files before making changes. The old Phase 3 `REJECT` reports are historical; invocation 04 is the current independent review verdict. An open editor tab for `phase-04/work-order.md` does not mean Phase 4 has started.

Follow the existing owner/delegation/review workflow. Claude-specific agents are available in `.claude/`; if any Claude mechanism is unavailable in your runtime, use an equivalent subagent capability and record that limitation. Reviewers must remain independent and read-only.

## Current decisions and completed work

- The assignment/spec does not require the five specific ORCID IDs or bulk-file XML. Those came from earlier internal sample/review choices. The professor clarified that bounded DOI-driven subsets of OpenAlex, Crossref, and ORCID are allowed, and that fewer than one million coauthor edges is acceptable when actual counts are reported.
- Do **not** say the professor approved a particular API method, API terms, or redistribution practice. The current ORCID subset uses official Public API records selected by DBLP's explicit author ORCID assertions. The files are authentic API data, not CC0 Public Data File excerpts.
- No full ORCID bulk archive was downloaded. Do not start the 57.29 GB archive download.
- Authentic nested DBLP cohorts of 1k/10k/50k DOI-bearing multi-author works were extracted from a bounded first 25 MiB of the pinned official release. Their exact acquisition provenance, checksums, and source counts are recorded under `datasets/scale-cohorts/dblp-2026-11-01/`.
- S04 Hadoop XML ingestion, S05 conservative person linkage, and S06 Spark graph construction are implemented. The authentic five-publication local integration passed: 5 works, 13 author mentions, 13 accepted identities (8 through stable OpenAlex author IDs with name/byline-position agreement, 5 through DBLP ORCID assertions), 5 complete teams, 3/5 ORCID profile work-list DOI corroborations, and 12 local coauthor edges. The integration test is `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala`.
- The final recorded `sbt -batch check` passed (322 core, 3 Hadoop, 11 entity-resolution, 2 Spark, 4 cross-module including source integration, and 43 dataset-validation tests). See Section I of `command-output.md`.
- S13 invocation 04 returned **APPROVE WITH FINDINGS**. Its MAJOR finding is that general redistribution rights for the API-derived ORCID JSON payloads remain unresolved. Do not commit or publish those payload files unless rights are confirmed or the payloads are excluded from distributed repository contents. Keep this limitation visible.
- These local timings are only a tiny functional smoke: S04 1,257 ms, S05 122 ms, S06 Spark `local[2]` 704 ms. They do not demonstrate distributed scaling.

## Continue the remaining Phase 3 work

1. Identify and correct any *current* status text that still calls the ORCID acquisition blocker unresolved or describes Hadoop JSONL ingestion as unfinished. Preserve old reports as history; append corrections rather than rewriting historical findings.
2. Continue the multi-size experiment work using the authentic 1k/10k/50k cohorts. Report actual publications, author occurrences, canonical researcher counts and edge counts only where matching evidence supports them, input/output sizes, runtime, configuration, and relevant metrics. Do not fabricate results, equate raw pair occurrences with distinct edges, or infer distributed performance from local runs. If a project rule blocks local runs, state the exact rule and what is needed to resume.
3. The latest user instruction is to set AWS cost work aside for now. Do not create AWS resources, start paid jobs, or spend time on the cost estimate unless the user asks again. Keep the distributed run as pending and respect all existing experiment/deployment approval gates.
4. Do not commit or publish. If work that is not blocked can continue, complete it first. At the end, report the one concrete human decision still needed for ORCID sample redistribution; do not ask prematurely while other work remains.
5. After changes, run relevant validation and `sbt -batch check`; capture exact commands, exit codes, and counts. Obtain an independent review of any changed implementation and repair/re-review findings before reporting completion.

## Handoff completion report

Finish with a concise status that distinguishes completed work, remaining local work, unresolved ORCID redistribution, and the still-pending distributed-scale task. State explicitly whether Phase 3 is complete. Leave all edits uncommitted and do not start Phase 4.

---
