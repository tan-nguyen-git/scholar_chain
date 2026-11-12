# Phase 4 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Phase 4 gate, from the specification

Evidence for each line is in `command-output.md`, `repairs.md`, `review-findings.md` and `../../hadoop-jobs.md`. Tick a box only after you have checked it.

- [x] At least two real MapReduce jobs execute (shuffle, partitioner, reducers). Evidence: J03, J04, J07, J08, J09 use `numReduceTasks`, a SHA-256 partitioner and reducers; `PipelineIntegrationSpec` asserts reducers and reduce input records. Reviewer note F8: the test checks the configured reducer count, not launched reducers.
- [x] The DBLP parser handles record boundaries correctly. Evidence: split-size sweeps 1 to 600 bytes, edges at record starts, CDATA/comment/PI handling (`DblpExtractSpec`, `AdversarialXmlSpec`, `RepairSpec`).
- [x] Pair generation passes hand-checkable papers with 1, 2, 3 and larger author lists. Evidence: 1, 2, 3, 5 authors give 0, 1, 3, 10 pairs; sizes 1 to 40 give n(n-1)/2 (`PairExpansionSpec`, `AdversarialTeamSpec`); checked expected file for the DBLP sample.
- [x] Counters and reject outputs are visible. Evidence: ten spec counters printed per stage; versioned `RejectedRecord` outputs.
- [x] Repeated runs on the same input produce equivalent logical output. Evidence: byte-identical for the same split layout, logically identical across layouts (`PipelineIntegrationSpec`, `AdversarialIdentitySpec`).
- [x] Sample results contain provenance. Evidence: provenance on pairs, teams, index rows, matches, conflicts, rejects and manifests; `HadoopExportContractSpec`.
- [x] Adversarial XML, Unicode, missing-field, duplicate-ID, common-name and giant-team cases added by test-engineer. Evidence: 78 new passing tests, 0 ignored; 7 defects found and fixed (H-01 to H-06, D-01).
- [x] Code reviewer verdict. Evidence: **APPROVE WITH FINDINGS** (not a plain APPROVE). The findings you accept are listed below.
- [x] `sbt check` passes on the working tree. Evidence: orchestrator run, exit 0; core 399, hadoop 84, entity-resolution 11, spark 2, cross-module 96 (0 ignored), dataset validation 43. Caveat: a fresh clone fails until the ORCID payload decision is resolved.

## 2. What was accepted or rejected

### From `human-decision.md`: Decisions made during the phase (2026-11-04)

1. Job scope: J01, J02, J03, J04, J07, J08, J09 in scope. J05 blocking and J06 candidate join deferred to Phase 5.
2. Compression codec: Gzip.
3. Core gained `positionA`/`positionB` on `CoauthorPairCandidate` at schemaVersion 1 without a bump (breaking wire change; no other producer or consumer exists). **Your decision needed, see below.**
4. Legacy `DblpMapReduce` kept because entity-resolution's `BoundedLinkageRunner` reads its output format.
5. No AWS resource, EMR run, paid service or full-corpus download was used. All runs are single-machine local runs of hadoop-engineer's own code, not scaling evidence.

### From `human-decision.md`: Open findings: accept, reject or route (edit as you see fit)

- [x] F1 (medium): a mistyped `in=` path gives a successful empty stage with no counter. Accept / fix before commit.
- [x] F2 (medium): the gate is met only for the reduced scope (no blocking, no max block size or fallback keys, no `MatchCandidate`; S3 prefixes only assumed; core lacks DBLP ee/url/venue fields). Accept the deferral to Phase 5.
- [x] F3 (medium): `CoauthorPairCandidate` change at v1. Choose: ratify in place / bump to v2.
- [x] F4 (low-medium): an unparsable year becomes absent without a reject at J01. Accept / fix.
- [x] F5 (low): reducers hold a whole key group in memory; all pairs of one work go to one reducer. Accept (max real team observed is 4).
- [x] F6 (low): `MISSING_KEY_RECORDS` counts legitimate works without an exact identifier in J03. Accept / fix.
- [x] F-A (low): `SKIPPED_UNKNOWN_ELEMENT` also counts child tags of unknown elements. Choose the intended meaning.
- [x] F7 (low): provisional `exact-v1` identity merges same-name, id-less authors until Phase 5. Accept.
- [x] F8 (low): reducer-count tests are shallow. Accept / route to test-engineer.
- [x] F9 (low): the ORCID payload exclusion exists only in local `.git/info/exclude`. Decide the payload rights question (carried from Phase 3) and whether build-engineer adds a `.gitignore` rule. Do not push the payloads.
- [x] F10 (low): stale lines in `docs/hadoop-jobs.md`, leftover "DEFECT H-0x" test-name prefixes, `format-scala.sh` path defect (constitutional, factory-engineer).
- [x] Spark's `CoauthorGraphBuilder` reads S05 envelopes, not bare J09 export lines. Accept as a Phase 6 item.

### From `human-decision.md`: Decision

Decision:  Approved

Ratification statement: approved

## 3. Manual changes

The phase records have no separate manual-changes section. Edits by the human to agent output, if any, are not itemised here; see the provenance ledger planned in Phase 11 (`docs/agent-runs/provenance-ledger.md`) for the cross-phase classification.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open findings: accept, reject or route (edit as you see fit)

- [x] F1 (medium): a mistyped `in=` path gives a successful empty stage with no counter. Accept / fix before commit.
- [x] F2 (medium): the gate is met only for the reduced scope (no blocking, no max block size or fallback keys, no `MatchCandidate`; S3 prefixes only assumed; core lacks DBLP ee/url/venue fields). Accept the deferral to Phase 5.
- [x] F3 (medium): `CoauthorPairCandidate` change at v1. Choose: ratify in place / bump to v2.
- [x] F4 (low-medium): an unparsable year becomes absent without a reject at J01. Accept / fix.
- [x] F5 (low): reducers hold a whole key group in memory; all pairs of one work go to one reducer. Accept (max real team observed is 4).
- [x] F6 (low): `MISSING_KEY_RECORDS` counts legitimate works without an exact identifier in J03. Accept / fix.
- [x] F-A (low): `SKIPPED_UNKNOWN_ELEMENT` also counts child tags of unknown elements. Choose the intended meaning.
- [x] F7 (low): provisional `exact-v1` identity merges same-name, id-less authors until Phase 5. Accept.
- [x] F8 (low): reducer-count tests are shallow. Accept / route to test-engineer.
- [x] F9 (low): the ORCID payload exclusion exists only in local `.git/info/exclude`. Decide the payload rights question (carried from Phase 3) and whether build-engineer adds a `.gitignore` rule. Do not push the payloads.
- [x] F10 (low): stale lines in `docs/hadoop-jobs.md`, leftover "DEFECT H-0x" test-name prefixes, `format-scala.sh` path defect (constitutional, factory-engineer).
- [x] Spark's `CoauthorGraphBuilder` reads S05 envelopes, not bare J09 export lines. Accept as a Phase 6 item.

### From `human-decision.md / commit.md`: Carried forward from earlier phases

- ORCID payload redistribution rights unresolved (Phase 3).
- Distributed and multi-stage runs not done; a registered script and human approval are needed.
- Constitutional items for factory-engineer: `format-scala.sh` path defect, CLAUDE.md project table rows for `crossModuleTests` and `datasetValidation`, guard text-match false positives (seen again this phase: D7 matched prose that only mentioned the test marker path).

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
