# ScholarChain retrieval and answer benchmark, version 1.0.0

Benchmark id `scholarchain-retrieval-answer-benchmark`, version `1.0.0`, generator version 1, seed `20261123`.
Owner: dataset-engineer (stage S03, Phase 16). Status: RULE-DERIVED, NOT YET HUMAN SPOT-CHECKED.
The spot-check sheet is empty. No conclusion may rest on this benchmark until the human fills it in.

No LLM and no network were used. Every question, answer, and label is computed by a fixed rule
(R1 to R5 below) from graph facts, and the graph facts are computed from committed inputs.

## Inputs (read only)

| Graph id | Source | Identity of a researcher |
|---|---|---|
| `dblp-10000` | `datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz`, SHA-256 `9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1`, verified by the script before use. Real DBLP release 2026-11-01 prefix, 10,000 works. | the exact DBLP author name string, including the DBLP homonym suffix such as `0004`. No entity resolution is applied. |
| `known-graph` | The 5-researcher graph of `tests/resources/benchmark/v1/known-graph.json` (derivation rules: edges R1-R2, R1-R3, R2-R3, R3-R4, R4-R5, one two-author work each, window range-2024-2025) and the names in `tests/end-to-end/RuntimeWorlds.scala`. Copied by hand into the script; nothing was executed from `tests/`. | the symbol R1..R5 stands for the names; questions use the names as written in that file's `Names` table. |

The Spark and Hadoop run outputs under `modules/*/target/phase6-runs` were NOT used: they are git-ignored
local outputs and the benchmark must be reproducible from committed files.

## Windows

`all` (every work), `yearly-2014`, `range-2015-2018` (inclusive, by the DBLP `year` field). The known graph has one window.
The coauthor graph of a window has an edge between two persons that share a work in the window; edge weight is the number of joint works.

## Files

| File | Content |
|---|---|
| `questions.jsonl` | one question per line: `id`, `template`, `graph`, `window`, `question`, `params`, `expected_outcome`, `answer`, `relevance` (`binary_relevant`, `graded`, `grading`), `relevant_works` (DBLP keys of the source works that evidence the answer), `rule`, `notes`, `benchmark_version`. Keys sorted. |
| `templates.json` | the five templates and their rules |
| `review-sample.jsonl` | the stratified 10 percent sample (7 of 63) for the human spot-check |
| `review-sheet-template.csv` | the review sheet. The human fills every column to the right of `dblp_keys_to_check`. It is blank and must stay blank in this version; a filled copy is a new file. |
| `build-summary.json` | counts, window graph statistics, input checksum, seed |
| `checksums.sha256` | SHA-256 of every file above and of the generator |

Generator: `datasets/scripts/build-retrieval-benchmark.py` (Python standard library only).

```sh
python3 -I datasets/scripts/build-retrieval-benchmark.py \
  --cohort datasets/scale-cohorts/dblp-2026-11-01 \
  --output-dir <EMPTY directory>
shasum -a 256 -c datasets/benchmarks/retrieval-answer-v1/checksums.sha256   # compare against the new directory's files
```

The script refuses to write into a directory that already holds `questions.jsonl`, so a published version is never overwritten.
A changed rule, window, count, or seed is a new version directory (`retrieval-answer-v2`), never an edit.

## Seed and selection rule

All selection orders candidates by `sha256("<seed>|<stream>|<candidate>")` and takes the first n; no `random` module.
Candidate filters: coauthor questions use researchers with at least 3 distinct coauthors in the window; path sources use researchers
with at least 2 coauthors in the largest component of the window graph; abstention questions use researchers with works in the cohort but none in the window; community questions use communities of 3 to 40 members.
The review sample takes `round(10 percent)` of each template's questions, at least 1 (7 of 63 = 11.1 percent), by hash order.

## Templates and rules

| Template | Question | Rule |
|---|---|---|
| `COAUTHORS_OF` | Who are the coauthors of X in window W? | R1. Answer = distinct persons sharing at least one work with X. Binary relevant = those persons. Graded = min(joint works, 3). `relevant_works` = X's works in W. Variant `R1-abstain`: X has no work in W, expected outcome `ABSTAIN_NO_EVIDENCE`, empty label set. |
| `SHORTEST_PATH` | What is the shortest collaboration path between X and Y in W? | R2. Unweighted BFS. Y is at hop distance 2 to 6 (cycled over the five questions of a window, capped at the farthest reachable node) from X, inside the largest component. Answer = hop count, shortest-path count, up to 20 paths. Relevant = intermediates on any shortest path; grade 2 if on all of them, 1 otherwise. |
| `COMMUNITY_OF` | Which researchers are in the same community as X in W? | R3. Deterministic asynchronous weighted label propagation (nodes in sorted order, ties to the smallest label, at most 50 sweeps; every run converged). Only communities of 3 to 40 members are asked. Relevant = other members; grade 2 for a direct coauthor, 1 otherwise. In the known graph, communities C1 and C2 are copied from its derivation rules. |
| `BRIDGE_RESEARCHERS` | Which researchers act as bridges that connect otherwise separate groups in W? | R4. Articulation points of the window graph. Value = researchers cut off from the largest remaining piece of the component. Top 10 by value, ties included. Grade 3 for value >= 10, 2 for >= 3, 1 otherwise (tier thresholds are an arbitrary rule choice). `relevant_works` is empty for this template. |
| `TOP_COLLABORATORS_WINDOW` | Which researchers had the most distinct coauthors in W? | R5. Rank by distinct coauthors, top 10 with ties included. Grade 3 for competition rank 1 to 3, 2 for 4 to 6, 1 for 7 and below (arbitrary tiers). |

"Top collaborators in a window" is implemented as breadth ranking (R5). Top collaborators of one researcher by joint-work count is covered by the graded labels of `COAUTHORS_OF`.

## Observed counts (from `build-summary.json`)

63 questions: COAUTHORS_OF 24 (4 are `ABSTAIN_NO_EVIDENCE`), SHORTEST_PATH 17, COMMUNITY_OF 14, BRIDGE_RESEARCHERS 4, TOP_COLLABORATORS_WINDOW 4. 59 `ANSWERED`, 4 `ABSTAIN_NO_EVIDENCE`. 289 binary relevant labels in total.
Window graphs (researchers, edges, components, largest component): all 19,106 / 33,016 / 4,440 / 625; yearly-2014 1,882 / 2,360 / 580 / 27; range-2015-2018 6,093 / 9,376 / 1,607 / 128.
Two independent runs of the script produced byte-identical files (cmp on all five outputs, checksums equal).
The known-graph answers agree with the earlier hand-derived facts in `known-graph.json`: bridges R3 and R4 only, unique paths R1 to R5 (3 hops) and R2 to R4 (2 hops).

## Threats to validity

1. Circularity. The labels are computed by graph rules. If the retriever or the Spark analytics under test uses the same rule (the same coauthor definition, BFS, label propagation, or articulation points), a high score measures agreement with that rule, not usefulness. The benchmark checks graph fidelity and retrieval of rule-defined sets. It does not measure whether the rules match what a researcher means by community or bridge.
2. Not independent of the pipeline's source. The graph comes from DBLP records. The pipeline under test also reads DBLP records. Parsing mistakes shared by both cannot be seen.
3. Identity policy. Researchers are DBLP name strings, not entity-resolution clusters. The system under test uses resolved researcher IDs, so a name that ER splits or merges will differ from its benchmark identity. A question about an ORCID-bearing person whose name is also used by a namesake may score wrongly. Questions name the person by string only; resolving the name is part of what is tested, and an ambiguous name is a benchmark flaw, not a system flaw.
4. Community labels depend on label propagation, which is order and tie dependent and is not the algorithm in the Spark module. Treat community scores as agreement with this one rule and report them separately.
5. Graded relevance tiers (R1 grade cap 3, R3 direct versus indirect, R4 and R5 tiers) are the author's rule choices with no external justification. nDCG values depend on them and are not comparable to nDCG on human-graded labels.
6. Binary and graded labels list graph entities (researchers). Evidence retrieval is represented only by `relevant_works` (DBLP keys), which are the works the answer rests on; it is not empty only for R1, R2, R3, R5. Passage-level or semantic relevance is not labeled. Vector-only retrieval of text is not covered by this benchmark.
7. Coverage. 63 questions, five templates, one real cohort of 10,000 works (a bounded prefix of one DBLP release, in document order, not a random sample of DBLP) and one 5-node graph. Window graphs are sparse (largest component 27 researchers in 2014), so path and community questions are short. Confidence intervals on 4 to 24 questions per template are wide. No result generalizes to the full DBLP graph.
8. The cohort contains only works with at least two authors and a doi.org link. Single-author works and works without a DOI are absent, so degrees are underestimates of true DBLP degree.
9. Selection hash ordering is arbitrary; a different seed gives a different sample of questions and the metrics will vary.
10. The labels are unreviewed until the human fills the sheet. The sample covers 7 of 63 questions; an error rate from 7 reviews has a very wide interval.
11. Questions are templated sentences. They do not test paraphrase robustness or free-form intent.

## Spot-check instructions for the human

Open `review-sheet-template.csv` (7 rows), look up each question in `review-sample.jsonl`, and check the answer against the DBLP records named in `dblp_keys_to_check` (cohort file `dblp-10000.jsonl.gz`, field `dblp_key`). Record the result in a copy of the sheet, not in the template. Do not edit `questions.jsonl`; report wrong labels, and a corrected benchmark becomes version 1.0.1 or 2.
