# Phase 3 repair work order — professor clarification and revised acceptance

## Original human request (verbatim)

Update the ScholarChain implementation plan based on this clarification from my professor:

- Bounded, DOI-driven subsets of OpenAlex, Crossref, and ORCID are allowed.
- Document selection criteria, integration procedures, matching rules, and resulting coverage.
- Demonstrate enrichment of DBLP records and handle missing or inconsistent information.
- A DBLP subset producing fewer than one million coauthor edges is allowed. Report actual publication, author, and edge counts.
- Demonstrate distributed scalability through performance measurements at multiple dataset sizes, explaining the limitations of smaller datasets.
- Keep total AWS spending below $25. Configure billing alerts, monitor usage, and terminate unused resources. Alerts do not enforce a spending cap.

Read CLAUDE.md, docs/agents.md, the relevant .claude agent definitions, the assignment, project specification, and current Phase 3 findings. Preserve existing uncommitted work. Use the existing subagent implementation and independent review workflow.

Reassess the ORCID blocker before doing more acquisition:

1. Identify where the requirement for those five specific bulk-archive XML records originated. Distinguish assignment requirements from choices imposed by our own specification or review criteria.
2. Apply the professor’s clarification to our internal plan and acceptance criteria. Document the reason for each change. Do not claim the professor explicitly approved an acquisition method that the reply does not mention.
3. Do not start the 57.29 GB download. Investigate a small, authentic ORCID subset using official supported access methods compatible with the assignment. Verify current documentation, access requirements, and available formats.
4. Keep the subset tied to the selected DBLP DOI records. Explain how ORCID identities are discovered and matched; do not assume DOI matching alone identifies an author. Record unmatched, ambiguous, missing, and conflicting data.
5. If an external assignment requirement still specifically mandates bulk-file XML, identify the exact requirement and ask one targeted clarification. Otherwise, revise our internal bulk-file requirement and implement the permitted bounded enrichment approach.

Delegate implementation to the appropriate agents. Complete the enrichment integration, provenance documentation, coverage measurements, and meaningful validation. Have an independent reviewer reassess S13 against the revised, justified criteria. Resolve findings before marking the blocker closed.

Update the scale experiment plan to use multiple dataset sizes within the permitted subset. Measure actual distributed runs and report publication, author, and edge counts, runtime, resource configuration, and relevant performance metrics. Do not fabricate measurements or infer large-scale performance from small runs without stating the limitations.

Prepare an AWS cost estimate that accounts for spending already incurred and leaves headroom below $25. Use local validation first. Before launching paid resources, present the concrete configuration, estimated cost, runtime, and cleanup plan for approval.

Finish by reporting what requirements changed, what was implemented and tested, the independent review result, and any remaining blocker.

## Requirement provenance and criteria changes

The only in-repository course assignment located is `../scholar_chain_spec.md` (CS441 Course Project: ScholarChain). Its dataset portfolio (around lines 425–451) requires DBLP plus at least three enrichment datasets and recommends OpenAlex, ORCID, and Crossref/Semantic Scholar. It links to the ORCID Public Data File as an official source; it does **not** require bulk-file XML or particular ORCID record IDs. Its recommended scope (around lines 457–467) suggests 100,000 DBLP works and one million graph edges subject to course budget, and says a smaller final scale requires instructor approval and an explanation.

The five ORCID IDs and five linked DOIs were chosen by our internal deterministic rule in `datasets/scripts/lib/linked-set.sh`; they were not dictated by the assignment. The earlier S13 requirement that the five records specifically be excerpts from the CC0 Public Data File arose from our internal sample/licensing choice and review criteria, after a prior human selected that route. It is not an external assignment requirement. The older reports correctly document the failed route and archive size; they remain historical evidence and are not rewritten.

The professor has now clarified that bounded DOI-driven subsets of OpenAlex, Crossref, and ORCID are allowed and that fewer than one million coauthor edges are acceptable if actual counts are reported. This overrides the internal presumption that only Public Data File XML can satisfy ORCID enrichment and the one-million-edge minimum. It does not establish that the professor endorsed any particular API, API terms, or redistribution practice. The implementation must use documented official access and remain precise about each source's terms and format.

## Revised acceptance criteria

1. Select a bounded, reproducible DBLP seed set, then retrieve only matching DOI works from OpenAlex and Crossref and only ORCID public records associated through explicit author identity evidence. Record snapshots/access date, URLs, subset rule, file format, terms/license, checksums, and transformations.
2. A DOI matches a work, not a person. Link an author only when an explicit ORCID assertion/identifier is supported by compatible person-name and linked-work evidence. Use DBLP ORCID assertions and cross-source identifiers as evidence; do not derive an author identity from DOI alone. Keep unmatched, ambiguous, missing, and conflicting fields/outcomes visible and counted.
3. Demonstrate an actual integration path from DBLP publications/authors through DOI enrichment to normalized work/author facts with provenance. Report actual unique publication and author counts, linked and unlinked counts, per-source field coverage, and coauthor edges computed from observed records.
4. Keep DBLP publication/author/edge counts truthful. No minimum of one million edges is imposed by the professor's clarification. The prior spec recommendation for 100,000 DBLP works is also not to be represented as achieved by the small linked sample.
5. Plan at least three progressively sized inputs that fit the approved subset and local resources. For each actual run, capture dataset size, publications, authors, edges, worker/partition configuration, elapsed time, throughput and relevant resource metrics. Label local single-machine execution accurately; do not call it a distributed cluster run. Any AWS distributed run must report measured cluster configuration and metrics. Explain that small subsets test execution mechanics but do not establish large-corpus scaling behavior.
6. AWS total spend must stay below $25, including prior account/project spending. Configure budget alerts at conservative thresholds, monitor actual usage, and tear down unused resources. State that alerts notify but do not enforce a cap. The current environment exposes no read-only AWS billing connector; prior charges must be verified in the billing console/export before launch, and an estimate must include a safety reserve below $25.
7. Local validation and independent S13 review precede any paid run. Before a paid run, present exact region, services/instance sizes/counts, storage/logging/budget-alert setup, runtime limit, itemized estimate, known-to-date spend, remaining headroom, and cleanup procedure to the human for approval. Do not create resources before that approval.

## Work routed

- Dataset engineer: bounded official source retrieval, sample/provenance/terms, deterministic validation and coverage accounting (`datasets/**`).
- Entity-resolution engineer: explainable person linkage and ambiguity handling (`modules/entity-resolution/**`).
- Experiment engineer: multi-size experiment plan and local-only measurements where available (`experiments/**`, `reports/experiments/**`).
- Infra engineer: after the local design stabilizes, propose a bounded AWS configuration, budget alerts, monitoring, estimate, and cleanup plan (`infra/terraform/**`, `scripts/**`); never apply or deploy.
- Test engineer: add cross-module/integration validation under `tests/**` after implementation contracts are known.
- Independent code reviewer: reassess S13 using the revised criteria, exact diffs, run output, and owner reports. Review remains read-only.

## Gates

1. Confirm official API access, authentication, formats, and source terms. No full Public Data File download.
2. Finish local enrichment, matching, count/coverage reporting, tests, and reproducible scale measurements.
3. Run `sbt check` on the changed tree.
4. Obtain independent S13 review, repair findings, rerun affected validation, and re-review.
5. Present paid AWS proposal for approval. No paid launch is part of this work order without that approval.

## Known source references to verify and record

- ORCID Public API documentation and terms: https://info.orcid.org/documentation/integration-guide/ and https://info.orcid.org/public-client-terms-of-service/
- OpenAlex API: https://help.openalex.org/api/
- Crossref REST API: https://www.crossref.org/documentation/retrieve-metadata/rest-api/
- Assignment/spec: `../scholar_chain_spec.md`

## Local implementation and review status (2026-11-04)

- **ORCID method requirement revised:** the course assignment does not require bulk-file XML or the five selected IDs. Those came from prior internal selection/review criteria. Per the professor's bounded-subset clarification, the local implementation uses official, bounded ORCID Public API records selected from DBLP's explicit ORCID author assertions. This is our implementation choice, not a method explicitly approved by the professor.
- **ORCID access and integration:** complete for local validation. Five DOI-linked publications and 13 author mentions flow through S04, S05, and S06. All 13 mentions resolved under the explicit policy (8 stable OpenAlex author IDs with name and byline-position agreement; 5 DBLP ORCID assertions with compatible profiles and confirmed DOI works); 5 complete publication teams and 12 local coauthor edges were produced. ORCID profile DOI corroboration is 3/5; the other 2 are recorded as missing corroboration.
- **Validation/review:** final `sbt -batch check` passes (322 core, 3 Hadoop, 11 entity-resolution, 2 Spark, 4 cross-module including real-source integration, and 43 dataset-validation tests). S13 invocation 04 is **APPROVE WITH FINDINGS**.
- **Unresolved distribution condition:** the ORCID JSON payloads are API-derived, not CC0 PFD records. Their terms and provenance are documented, but general redistribution rights are not established. Do not commit or publish these payloads until rights are confirmed or the payloads are excluded from distributed repository contents. This finding does not block local implementation review; see `reports/code-reviewer-04.md`.
- **Scale/performance:** the nested 1k/10k/50k authentic DBLP cohort inputs and their source-level counts are prepared. Actual distributed measurements have not been run; small local integration timings are not scaling evidence. AWS work is not part of the current local ORCID task.

