# Entity resolution (Phase 5, stage S05)

Written 2026-11-05 by documentation-engineer (stage S19, Phase 5 work order 6). It describes the uncommitted working tree on top of repository HEAD `8ba50e6`, so the code can still change before the Phase 5 commit. Every statement was read from code or a committed resource, except where a row or sentence says AGENT-REPORTED (taken from a stage report, not replayed) or UNVERIFIED. The author did not run `sbt`. The orchestrator observed `sbt -batch check` exit 0 after the review fixes (including the over-cap audit file, the human-review bucket and the sensitivity warning), with these test counts: core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43. That is the orchestrator's run, not replayed by the author.

Revision 2 (2026-11-05, Phase 6 stage S19 part 3): the Phase 6 "Cluster assignments" part of section 9 is updated with the text entity-resolution-engineer handed over after code review 1, for findings **review-1 F2** (researcher id of a one-mention identity), F7 (the confidence caveat) and F10 (the duplicate-input counter). The findings are recorded in [`agent-runs/phase-06/review-findings.md`](agent-runs/phase-06/review-findings.md) and the repairs in [`agent-runs/phase-06/repairs.md`](agent-runs/phase-06/repairs.md). The author re-read `Assignments.scala` and `ResolutionRun.scala` in the current working tree before writing each claim and ran no `sbt` command.

Revision 3 (2026-11-05, Phase 6 stage S19 part 4): finding-label disambiguation only, no new claim about the code. Code review 2 found that this document used the bare label "F2" for TWO DIFFERENT findings (review-2 finding N11, `review-findings.md`). They are now distinguished everywhere:

| Label used here | Finding | Where |
|---|---|---|
| **Phase 5 F2** | non-finite feature values or weights in `PolicyStore.score` (NaN, infinity) could make a score NaN; fixed in Phase 5 | section 7 (scoring), section 14 |
| **review-1 F2** | a one-mention identity took `orcid:<id>` even when another unmerged mention asserted the same ORCID, so Spark re-merged what ER had refused to merge; fixed in Phase 6 after code review 1 | section 9 (cluster assignments), section 14 |

The two are unrelated: Phase 5 F2 is in the scoring function, review-1 F2 is in the assignment function. Nothing else in this revision changed.

**Phase 11 update (2026-11-11, documentation-engineer, step g).** Sections 7, 9, 13 and 14 were updated for the Phase 11 entity-resolution repairs A-2 (disputed ORCID) and A-3 (chained members flagged) ([report 14](agent-runs/phase-11/reports/14-entity-resolution-engineer-a2-a3.md)), the repair review ([report 17](agent-runs/phase-11/reports/17-code-reviewer-repair-review-G2.md)), the proving tests ([report 15](agent-runs/phase-11/reports/15-test-engineer-proving-tests.md)) and human decision 14 ([Phase 11 STATE.md](agent-runs/phase-11/STATE.md)). Text marked "*Phase 11*" is new: read by the author in the current source (SRC), or quoted from those reports (REPORT), or from logs in `target/phase11-logs/` (LOG). The Phase 11 changes are still UNCOMMITTED (base commit `5a6f4cc`), and the human gate is open. *Updated 2026-11-11 (step g2):* **the phase's one full `sbt check` has passed**: LOG `check.log` line 3818 `EXIT=0`, line 3816 "Total time: 1611 s (0:26:51.0)"; nine `Tests:` lines, all `failed 0`, 2990 succeeded, 4 canceled. Its entityResolution line is line 1641 "Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0" and its `crossModuleTests` line is line 3761 "Tests: succeeded 738, failed 0, canceled 0, ignored 0, pending 0" (projects inferred from the `build.sbt` run order; [adversarial-testing.md](adversarial-testing.md) section 3.3). No review verdict is final: the repair review G2 was APPROVE WITH FINDINGS by reading, and the step e2 test tightening ([report 18](agent-runs/phase-11/reports/18-test-engineer-low-test-items.md)), which added the `CLUSTER_CHAINED_PAIR_UNRESOLVED` test, was not reviewed. The author ran no sbt and no test. Latest `entityResolution/test`: LOG `er-repair.log` line 131 "Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0", line 134 `EXIT=0` (104 equals the earlier count, so no module test covers A-2 or A-3; the proving tests are in `crossModuleTests`, LOG `crossmodule-step-e.log` line 1068, 731 succeeded, 0 failed). No gold evaluation and no cohort run was made (REPORT 14), so the effect on real data is NOT observed. Test and coverage report: [adversarial-testing.md](adversarial-testing.md).

Related: `hadoop-jobs.md` (J05 blocking and J06 candidates), [`spark-jobs.md`](spark-jobs.md) (the Spark run that consumes the cluster assignments), `agent-runs/phase-05/reports/01..04` (stage summaries), `../CLAUDE.md` and `agents.md` (rules, not restated here).

## 1. Result in one paragraph

A Phase 16 evaluation exists (updated 2026-11-23): it used 168 labels, n 165 after excluding 3 CANNOT_DETERMINE, and its numbers are in `reports/experiments/phase-16-er-gold-results-v1.md`. Read them with these limits. The labels were suggested by the orchestrating model and reviewed by the human; they are not independent annotation. The sample is stratified, so the figures are stratum-weighted and not population rates. n is below the spec's 200. Adjudication was a no-model stub. The result is agreement with reviewed suggestions, not an accuracy claim for the resolver. The match policy `er-researcher-v1` is expert-set and untuned. The 420-item review queue file itself carries no labels and is ready for a human to label (section 9); the 168 EVALUATION items have model-suggested, human-reviewed labels held separately (`labeling/gold-labels.jsonl`). The converter's `labellerRole` and `transformationId` values are a documented waiver (human decision 2026-11-23, work order item 17, `docs/agent-runs/phase-16/work-order.md`).

## 2. Scope

- In scope: researcher identity. Author mentions (records `AuthorMention` inside works) are linked to researcher identities. The link kind is `MENTION_TO_RESEARCHER`; `PolicyStore.check` rejects every other link kind with "only MENTION_TO_RESEARCHER is implemented".
- Phase 6 addition: `ResolveMain` also emits one core `ClusterAssignment` per distinct mention (section 9), so every mention, including singletons and anchors, has a researcher id. Source: `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/matching/Assignments.scala` and `ResolutionRun.scala`, read by the author; the run results are AGENT-REPORTED (`docs/agent-runs/phase-06/reports/03-er-cluster-assignments.md`). The author did not run `sbt`.
- Not implemented: work resolution (deciding that two work records are one work). Only the exact-identifier outputs of Hadoop J03 and J04 exist for works. `EvalMain` states this in its report: `"workResolution": "NOT IMPLEMENTED: ..."`.
- Not implemented: institution, venue or topic resolution. Other `LinkKind` values exist in core but have no resolver here.
- Code locations: records and validators in `modules/core/src/main/scala/scholarchain/core/model/EntityResolution.scala`; logic in `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/` (`normalize/`, `features/`, `matching/`, `review/`, `eval/`, `io/`, `ResolveMain.scala`); policy and feature configuration in `modules/entity-resolution/src/main/resources/scholarchain/er/`; blocking jobs in `modules/hadoop/.../blocking/`. A legacy `BoundedLinkageRunner.scala` and `DoiAuthorLinkage.scala` also exist in the module; they are older code and are not described here.
- The module depends on core only. Hadoop does not import it; the two compute blocking keys independently and agree through golden vectors (section 4).

## 3. Inputs

`ResolveMain` and `ReviewQueueMain` read mentions from three adapters in `io/Inputs.scala`:

- Phase 4 Hadoop outputs (`Phase4Inputs.load`): `works`, J04 `matches` and `conflicts`, `teams`, `pairs`.
- DBLP scale cohort files (`CohortInput`, `datasets/scale-cohorts/dblp-<version>/dblp-N.jsonl.gz`), built with the same mention identifiers as Hadoop J01. It exists so that the review queue could be generated before J05 and J06 existed.
- OpenAlex and Crossref bounded samples under `datasets/samples` (`ApiSampleInput`), used only to obtain cross-source pairs.

Dataset versions for these adapters are default parameters in code: cohort `2026-11-01`, OpenAlex samples `2026-10-14`, Crossref samples `api-2026-11-04`. They were taken from the legacy runner and are not read from a manifest. UNVERIFIED against the dataset manifests (the entity-resolution engineer flagged this too).

Input lines that cannot be used are reported in `input-rejects.jsonl`, not dropped.

## 4. Normalization and blocking

Normalization (`normalize/Normalize.scala`, pure and deterministic):

- Unicode: NFKD, combining marks removed, a fixed transliteration table for letters NFKD does not decompose (for example `ß` to `ss`, `ø` to `o`, `ł` to `l`), lower case. A second, German-expanded fold (`ü` to `ue`, `ä` to `ae`, `ö` to `oe`) is kept as a name variant, so `Müller` yields both `muller` and `mueller` keys.
- Punctuation and spaces: every non-letter, non-digit is a separator. Initials `J.K.` become tokens `j k`.
- Name order: `Surname, Given` is repaired to `Given Surname`. Generational suffixes (`jr sr ii iii iv`) are dropped. Particles (`van von de der den del della di da dos das du le la bin ibn al el ter ten`) stay with the surname. After the F1 fix, a trailing particle in the given part of the comma form stays with the surname as well (at least one given token remains).
- DBLP homonym suffix: a trailing four-digit number (`Wei Zhang 0003`) is split off into `dblpSuffix`, never discarded.
- Titles: XML/HTML tags and LaTeX commands removed, folded, stop words (from `feature-config-v1.json`) removed. DOI: delegated to core.

Blocking keys (`Blocking.keysFor` in the module; `Member.keysFor` in Hadoop). Policy `er-researcher-v1` uses primary `SURNAME_INITIAL` and fallback `SURNAME_COAUTHOR` and `SURNAME_VENUE_YEAR`:

- `SURNAME_INITIAL`: `surnameKey|firstInitial` for the plain and the German-expanded name, plus a swapped variant `firstGivenName|firstLetterOfSurname` when the first given name is longer than one letter.
- `SURNAME_COAUTHOR`: `surnameKey|<coauthor surname key>` for each other mention on the work.
- `SURNAME_VENUE_YEAR`: `surnameKey|venue|year`; the DBLP venue is the record key without its last segment.
- Other kinds exist in the code (`SURNAME_INITIALS`, `FULL_NAME_NORMALIZED`, `SURNAME_AFFILIATION`); title kinds return no keys.
- A block larger than `maxBlockSize` (300) emits no pairs. Under `FALLBACK_KEYS` its members are re-blocked with the fallback kinds; a fallback block that is still too large is recorded and emits nothing. Every oversize block is written as a core `OversizeBlock` record (`oversize-blocks.jsonl`). Pairs of two mentions on the same work are never candidates.
- Exact-identifier candidates: pairs that share an ORCID, OpenAlex author id or Semantic Scholar author id become candidates even if their names do not block together (`Blocking.exactIdentifierPairs`). A group larger than 300 emits no pairs and is counted in `exact_identifier_groups_over_cap` (0 in the 50k review-queue run, per its report). Each such group is also written to the run output `exact-identifier-groups-over-cap.jsonl` (`Blocking.exactIdentifierPairsAudited`, `ExactGroupOverCap.toJson`, read from code; not run by the author). Fields: `identifierScheme`, `identifierValue`, `groupSize`, `cap`, `sampleMentionIds` (up to 5, `OverCapSampleSize`), `reason` ("group over cap: no pairs expanded, identifier conflicts inside not evaluated"), `policyVersion`, `provenance`. Over-cap groups still produce no pairs, so identifier conflicts inside them are NOT evaluated; the file only makes the gap visible. Decisions are unchanged.
- Parity with Hadoop: `tests/contracts/ErBlockingParityContractSpec.scala` and the golden vectors `modules/hadoop/src/test/resources/golden/er-blocking-vectors-v2.jsonl` (630 lines, replayed with `wc -l`; sha256 `060d4c8c24405764d1919dda8ce784735db805efefc2768cbe6b044f2258f9fa`). Hadoop `NameKeys.parseName` now mirrors the F1 particle step, so the two agree on the comma form (verified by the module and Hadoop tests per hadoop-engineer; not run by the author). The cross-module spec reads the v2 file (`ErBlockingParityContractSpec.scala` line 21, verified with grep); the repoint is done.

## 5. Exact rules and conflict semantics

`ExactRules` (in `matching/Resolver.scala`) runs before scoring. The first rule that applies decides. Outcomes are `ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT` (core `MatchOutcome`).

| Order | Rule id | Condition | Outcome |
|---|---|---|---|
| 1 | `EXACT_ID_OWNER_MULTIPLE_VALUES` | one mention asserts two or more values of one person-identifier scheme (ORCID, OpenAlex author, Semantic Scholar author) | CONFLICT |
| 2 | `EXACT_ID_CROSS_SCHEME_DISAGREEMENT` | the pair shares an identifier of one scheme and the person identifiers of another scheme differ | CONFLICT |
| 3a | `EXACT_ID_NAME_INCOMPATIBLE` | shared ORCID, but `surname_match` is 0 | CONFLICT |
| 3b | `EXACT_ID_ORCID_LABEL_DISAGREES` | shared ORCID, but the DBLP labels have the same base name and different homonym suffixes | CONFLICT |
| 3c | `EXACT_ID_ORCID` | shared ORCID, none of the above | ACCEPTED |
| 3d | `EXACT_ID_LABEL_EQUAL_ORCID_DIFFERENT` | both mentions assert an ORCID, the ORCIDs differ, and the DBLP person labels are equal (same dataset) | CONFLICT |
| 3e | `EXACT_ID_ORCID_DIFFERENT` | both assert an ORCID and the ORCIDs differ (no equal label) | REJECTED |
| 4 | `EXACT_ID_OPENALEX_AUTHOR`, `EXACT_ID_S2_AUTHOR` | shared OpenAlex or Semantic Scholar author id | ACCEPTED, or CONFLICT (`EXACT_ID_NAME_INCOMPATIBLE`) when surnames are incompatible. Different OpenAlex or Semantic Scholar ids decide nothing, because those sources split one person across ids |
| 5a | `DBLP_PERSON_LABEL_EQUAL` | equal DBLP person labels (case-sensitive, suffix included) inside one DBLP dataset | ACCEPTED |
| 5b | `DBLP_PERSON_LABEL_DIFFERENT_SUFFIX` | equal base names, both with a homonym suffix, suffixes differ | REJECTED |
| 6 | `BIBLIO_ALIGNED_POSITION_NAME` (path `DETERMINISTIC_BIBLIOGRAPHIC`) | two datasets, the works share an exact work identifier, equal team size and byline position, `surname_match` 1.0, given-name and initials compatibility not 0 | ACCEPTED |

Conflict semantics, stated as the code comment states them:

- Plain different ORCIDs give REJECTED, not CONFLICT: "ORCID names one person, so two ORCIDs name two people". A CONFLICT means authoritative evidence contradicts itself (rules 1, 2, 3a, 3b, 3d, and a cluster that contradicts its members, section 7). Test-engineer finding F3 asks whether plain ORCID disagreement should be CONFLICT; that is a human or entity-resolution decision and is open. The current behaviour is pinned by a test.
- Exact-rule decisions have confidence 1.0, CONFLICT has 0.0.
- J04 conflicts for author-mention owners are turned into CONFLICT decisions (`Decisions.fromJ04Conflict`): `OWNER_MULTIPLE_VALUES` (no target, competing researcher ids) and `CROSS_SCHEME_DISAGREEMENT`. Work-owner conflicts and `SAME_SOURCE_DUPLICATE_KEY` on mentions are not person disagreements and produce no decision. Since the Phase 5 J04 change, J04 no longer writes `SAME_SOURCE_DUPLICATE_KEY` for mention owners at all (`hadoop-jobs.md`, J04).

UNVERIFIED assumption (rule 5): that DBLP's numeric homonym suffix convention holds, that is, equal person labels are one person and different suffixes of one base name are different people. The review queue samples these strata so a human can test it. Finding F4: equal suffix-less labels (a very common case in the data, for example two mentions both written `Wei Zhang`) are ACCEPTED by this rule; the entity-resolution engineer flagged this as their own unverified assumption and a test pins it.

## 6. Features

All features are in `FeatureCatalog` (`features/Features.scala`), feature set `er-features-v1`, with parameters in `feature-config-v1.json` (`yearWindow` 10, `coauthorSaturation` 2, `citationSaturation` 3, source reliability: DBLP 1.0, ORCID 0.95, OpenAlex 0.8, Semantic Scholar 0.8, Crossref 0.7, arXiv 0.7). Values are in [0, 1] unless stated. A feature whose evidence is missing is omitted from the map and contributes 0 to the score; the omission is visible in the decision's features. Nothing computing features reads a label, score or decision.

| Feature | Definition (from `FeatureCatalog`) | Scored | Hadoop raw |
|---|---|---|---|
| `name_similarity` | max over name variants (plain, German-expanded) of Jaro-Winkler of the folded full names and of their sorted tokens | yes | no |
| `surname_match` | 1.0 equal folded surname keys; 0.7 one surname is among the other name's tokens; else 0.0 | yes | no |
| `given_name_compat` | first given tokens: 1.0 equal full; 0.6 equal single letters or an initial against a full name with the same letter; 0.8 two full names, same first letter, Jaro-Winkler >= 0.9; else 0.0; omitted if either has no given name | yes | no |
| `initials_compat` | 1.0 equal initials strings; 0.7 one a prefix of the other; 0.3 same first letter only; else 0.0; omitted if either empty | yes | no |
| `name_rarity` | 1 / (1 + log2(n)), n = larger count in the working universe of mentions with the same folded full name | yes | no |
| `author_order_agreement` | 1 - abs(ra - rb), r = (position - 1) / (teamSize - 1) | yes | no |
| `shared_coauthor_count` | number of shared `surnameKey|firstInitial` coauthor keys; omitted if either work has one author | no | no |
| `coauthor_overlap` | min(shared_coauthor_count, 2) / 2 | yes | no |
| `affiliation_compat` | 1.0 institution id sets intersect, 0.0 both non-empty and disjoint; omitted if either empty | yes | no |
| `shared_external_id` | over ORCID, OpenAlex author, Semantic Scholar author asserted on both: 1.0 if any value shared, 0.0 if all common schemes differ | yes | no |
| `title_similarity` | Jaccard of title token sets | yes | no |
| `year_distance` | abs(yearA - yearB) in years | no | yes |
| `year_proximity` | 1 - min(year_distance, 10) / 10 | yes | no |
| `venue_compat` | 1.0 equal venue keys, 0.0 both exist and differ | yes | no |
| `citation_evidence` | min(shared cited works, 3) / 3; omitted when citation data are missing, which the catalog says is true for every current input | yes | no |
| `source_reliability` | min over the two sources of the trust value; recorded for audit, weight 0 | yes | no |
| `same_venue`, `same_orcid`, `relative_position_distance`, `shared_affiliation_count`, `same_dataset` | policy-free raw versions computed by J06 (`MatchCandidate.rawFeatures`): see `FeatureCatalog` for each (`same_orcid` is 1.0 same normalized ORCID, 0.0 both assert and differ) | no | yes |

The six Hadoop raw features are `year_distance`, `same_venue`, `same_orcid`, `relative_position_distance`, `shared_affiliation_count`, `same_dataset`. Core forbids names such as `score`, `decision`, `threshold`, `weight`, `label*`, `gold*`, `split*` in candidate feature maps.

## 7. Policy `er-researcher-v1`, scoring, clustering

The policy is data: `match-policy-researcher-v1.json`, canonical JSON of a core `MatchPolicy`, validated by core. Digest (`PolicyStore.digest`, SHA-256 of the canonical JSON): `sha256:f521e83fdfa5aeaead327cd8cffcab50c87f7918c0c3362b31f236ff3287db25` (as recorded in `modules/entity-resolution/review-queue/er-researcher-v1/review-queue-report.json`; the author did not recompute it).

| Parameter | Value |
|---|---|
| accept threshold | 0.70 (score >= 0.70 is ACCEPTED) |
| reject threshold | 0.35 (score <= 0.35 is REJECTED) |
| unresolved region | 0.35 < score < 0.70 |
| adjudication band | enabled, `lowerBound` 0.45, `upperBound` 0.70 (exclusive), `maxItemsPerRun` 500 |
| `maxBlockSize` | 300 |
| oversize policy | `FALLBACK_KEYS` |
| primary / fallback key kinds | `SURNAME_INITIAL` / `SURNAME_COAUTHOR`, `SURNAME_VENUE_YEAR` |
| `tunedOnSplit` | `null` (untuned) |

Weights (sum 1.0, checked by core within 1e-9): `coauthor_overlap` 0.25, `given_name_compat` 0.20, `name_similarity` 0.10, `surname_match` 0.10, `name_rarity` 0.08, `venue_compat` 0.06, `initials_compat` 0.05, `affiliation_compat` 0.04, `title_similarity` 0.04, `shared_external_id` 0.03, `year_proximity` 0.03, `author_order_agreement` 0.02, `citation_evidence` 0, `source_reliability` 0.

**These weights and thresholds are expert-set and UNTUNED.** No label existed when they were chosen, `tunedOnSplit` is null, and nothing in this repository justifies any value empirically. Do not read the 0.35, 0.45 and 0.70 boundaries as calibrated probabilities. Changing any number without a new `policyVersion` fails the digest test (comment in `PolicyStore`).

Scoring (`PolicyStore.score`): the weighted sum of the available features, clamped to [0, 1], omitted features count 0. After the **Phase 5 F2** fix (not the review-1 F2 fix of section 9, which is a different finding), a non-finite feature value or weight (NaN, infinity) is ignored and contributes 0, so a score is never NaN and a bad value cannot by itself cause ACCEPTED. Classification is core `MatchPolicy.classify`. For a PROBABILISTIC decision the confidence is the score; the top three weighted contributions are recorded as reason codes `FEATURE_<NAME>`.

Run flow (`ResolutionRun`): candidates (exact-identifier pairs first, then blocking pairs not already present) are evaluated in order; pairs eligible for adjudication are held; every other non-ACCEPTED pair is written as a decision at once; ACCEPTED pairs are written after clustering.

Clustering (`Clusterer`): union-find over ACCEPTED pairs. A connected component is not merged, and is reported as contradicted, when it contains (a) a pair evaluated REJECTED or CONFLICT, (b) two mentions asserting different ORCIDs, or (c) two mentions of one work. Every mention of a contradicted component stays its own identity and its ACCEPTED pair decisions are replaced by CONFLICT decisions with reason `TRANSITIVE_CONTRADICTION`. A merged cluster's researcher id is `orcid:<iD>` when its members assert exactly one ORCID, otherwise the hypothesis id (below) of its smallest mention id. Singletons are their own one-mention identity.

*Phase 11 (2026-11-11), finding A-2: the ORCID rule for a merged cluster* (SRC `matching/Decisions.scala` lines 347 and 372 to 399). A merged cluster takes `orcid:<o>` only if its members assert exactly one ORCID o AND every mention in the run that asserts o is inside the cluster (`orcidHolders` is built over all mentions, including singletons and members of contradicted components). If any mention outside the cluster also asserts o, the cluster keeps its members, takes the hypothesis id of its smallest mention (`scr:v1:...`) and records `disputedOrcid`; every `CLUSTER_ASSIGNMENT` decision of a non-anchor member carries the reason code `CLUSTER_ORCID_DISPUTED` (SRC line 200). Before Phase 11, two separate clusters that each asserted only o both took `orcid:o`, and `Assignments.build` then threw, aborting the whole run (review [report 08](agent-runs/phase-11/reports/08-code-reviewer-pass-A.md), A-2). REPORT 14: this also removes the abort for same-ORCID mentions split by the exact-identifier group cap. Proving tests (REPORT 15, `DisputedOrcidAndChainedClusterAdversarialSpec`, PASS in the 731 run): :84 (the reviewer's exact input: no throw, two distinct `scr:v1` ids, both flagged, `clusters_orcid_disputed` 2, `orcids_split_across_identities` 1) and :123 (a cluster versus a singleton asserting the same ORCID: the cluster is disputed).

*Phase 11 (2026-11-11), finding A-3: chained members are flagged, not prevented (option (b)).* Union-find over ACCEPTED pairs is single-link. In a common-name block that is oversize and re-blocked into fallback blocks, M1~M2 and M1~M3 can be accepted while M2 and M3 are never compared (or are compared UNRESOLVED), and all three are merged (review report 08, A-3). Phase 11 does NOT prevent this. For each member m of a merged cluster of size n, `unresolved` is the number of m's pairs inside the cluster evaluated UNRESOLVED, and `notEvaluated` = (n - 1) - (m's ACCEPTED pairs inside the cluster) - `unresolved` (SRC `matching/ResolutionRun.scala` lines 202 to 238; REPORT 14). A member with a count above 0 gets, on its `CLUSTER_ASSIGNMENT` decision, the reason code `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` with the feature `cluster_pairs_not_evaluated`, and/or `CLUSTER_CHAINED_PAIR_UNRESOLVED` with `cluster_pairs_unresolved` (SRC `Decisions.scala` lines 161 to 200, 332 to 335). Members with zero counts are unchanged. No ACCEPTED, REJECTED, UNRESOLVED or CONFLICT outcome changes, and cluster membership is unchanged (REPORT 14). Confidence is still the strongest incident pair and does NOT reflect the chain (REPORT 14; report 17). Why not option (a), evaluating or refusing chained merges: it would turn single-link into complete-link clustering, a match-policy change on the untuned `er-researcher-v1` that changes outcomes on all existing outputs (REPORT 14). **Whether to refuse chained merges (complete-link) under a new policy version is an architect decision for later** (STATE row d6; human decision 14 kept the limit). Proving test (REPORT 15): `DisputedOrcidAndChainedClusterAdversarialSpec` :204 (seven "Wei Zhang" mentions, `maxBlockSize` 5, `FALLBACK_KEYS`: the chained cluster is still merged, M2 and M3 flagged with `cluster_pairs_not_evaluated` = 1.0, counters as the rule says), premise :190, control :241. Not asserted positively (report 17, G2-3): `CLUSTER_CHAINED_PAIR_UNRESOLVED`, `cluster_pairs_unresolved` and a nonzero `cluster_member_pairs_unresolved`.

## 8. Adjudication (no model was called)

- Port: `ModelPort` receives a validated core `AdjudicationRequest` and returns raw JSON text that is parsed strictly with core `AdjudicationModelOutput` (unknown keys rejected). The model returns verdicts `ACCEPT`, `REJECT` or `ABSTAIN` per supplied candidate id, never identifiers; the decided pair is always the supplied pair.
- Eligible: PROBABILISTIC pairs that are UNRESOLVED and inside the band [0.45, 0.70). Exact-rule decisions and CONFLICT decisions are never sent. At most `maxItemsPerRun` (500) are sent, smallest candidate ids first; the rest are marked `ADJUDICATION_CAP_REACHED`. Requests are chunked by source mention, 20 candidates per request.
- Request content: features and short display facts (names, titles, years, venues, each at most `MaxFactChars`).
- Cache: key `sha256:` of the input hash plus prompt version, model version and policy version (core `AdjudicationRequest`); `InMemoryAdjudicationCache` and `FileAdjudicationCache` (one canonical-JSON file per response, named by the hash digits). A cached response is re-validated against the request; an invalid one counts as a cache miss. `adjudication=replay` uses `ReplayOnlyModel`, which never answers, so only cached responses decide.
- Stubs: `AbstainStubModel` (default, abstains on everything), `ScriptedStubModel` (tests). Source comment: "No implementation in this repository calls a network service ... a real model needs a written cost approval." No real model call has been made and none can be made with this code.
- Effect: under the default `stub-abstain`, every band pair stays UNRESOLVED (reason `LLM_ABSTAINED`). AGENT-REPORTED, not replayed: in the bounded 10k resolution run (28,967 mentions, 79,189 pairs) 55% were UNRESOLVED under the abstain stub. The report does not say whether 55% is of pairs or of decisions, and the command and output of that run are not committed. Treat it as an indication that the probabilistic band is wide, not as a quality number. Local timings are not scaling evidence.

## 9. Output: `MatchDecision`

`ResolveMain` writes `decisions.jsonl` (core `MatchDecision`, canonical JSON, one per line), `cluster-assignments.jsonl` (Phase 6, see "Cluster assignments" below), `oversize-blocks.jsonl`, `exact-identifier-groups-over-cap.jsonl` (section 4), `input-rejects.jsonl` and `run-summary.json` (counters, policy version and digest, adjudication stats).

A core `MatchDecision` links a mention to a researcher id, but a pair decision is about two mentions. The design (comment in `matching/Decisions.scala`; the core limitation was routed to domain-engineer):

- Hypothesis target: for a pair (s, t), the decision's `targetId` is the hypothesis researcher of t, `StableIds.scholarChainResearcherId(policyVersion, t.mentionId)`, the id t would have as a one-mention identity. ACCEPTED means "s is the researcher that t is". `sourceRecordId` is s (the smaller mention id).
- Cluster decisions: after clustering, each member of a merged cluster gets an ACCEPTED decision to the cluster's researcher id (`CLUSTER_ASSIGNMENT`, features plus `cluster_size`), carrying the strongest incident ACCEPTED pair as evidence. The anchor member, whose hypothesis id equals the cluster id, gets no decision.
- Every decision carries: method (exact identifier, exact bibliographic, probabilistic, LLM adjudication), features, rules fired, model and prompt version when adjudicated, confidence, outcome, reason codes, `decidedAt`, run id, policy version, and provenance with the two source references, run id, transformation `er.resolve-researcher` and version. J04-derived conflicts use transformation `er.j04-conflict`; adjudication requests use `er.adjudication`.
- Provenance is checked across the module boundary by `tests/contracts/ErDecisionProvenanceContractSpec.scala` (exists; not run by the author).

### Cluster assignments (Phase 6, closes the Phase 5 gap)

The Phase 5 gap was that a singleton, an anchor of a merged cluster, or a mention never in a candidate pair had no decision, so nothing in the decision file linked it to its researcher id. Phase 6 closes it with a second output. Status: working tree, uncommitted. Code read by the author (`Assignments.scala`, `ResolutionRun.scala`, core `Analytics.scala`); the delivery and the counts below are AGENT-REPORTED in `docs/agent-runs/phase-06/reports/03-er-cluster-assignments.md`, not replayed.

`ResolveMain` also writes `cluster-assignments.jsonl`: one core `ClusterAssignment` per distinct mention, including singletons, anchors, mentions of contradicted components, and mentions in no candidate pair. Transformation id `er.cluster-assignment`. Field rules (from the `Assignments` scaladoc and `build`):

- `decisionId`: the `CLUSTER_ASSIGNMENT` decision id for a non-anchor member of a merged cluster; absent for anchors and singletons. `clusterSize` is at least 2 whenever `decisionId` is present.
- `researcherId` (REVISED by the **review-1 F2** repair; SOURCE: `Assignments.scala` lines 55-92, re-read by the author): a MERGED cluster keeps the Clusterer's own cluster id. A ONE-MENTION identity (a singleton, or a mention of a contradicted component, which is not merged) gets `orcid:<id>` only if it asserts EXACTLY ONE ORCID **and** NO OTHER DISTINCT MENTION IN THE RUN asserts that ORCID; otherwise it keeps its own hypothesis id (`scr:...`). So a mention that entity resolution did not merge never shares a researcherId with another mention. Before the repair, every one-mention identity with an ORCID took `orcid:<id>`, so two mentions with the same ORCID that ER had REFUSED to merge received the same researcherId and Spark merged them (review-1 finding F2).
- Cross-check in the same function: `Assignments.build` THROWS `IllegalStateException` ("assignments share researcherId with a clusterSize that disagrees with the mentions assigned") if two assignments share a researcherId while some `clusterSize` disagrees with the number of mentions assigned to that id (`Assignments.scala` lines 114-128). An inconsistent researcherId now fails the run instead of reaching Spark.
- `confidence`: the linked `CLUSTER_ASSIGNMENT` decision's confidence for a non-anchor member of a merged cluster, taken from that pair's evidence; 1.0 for a one-mention identity; for an anchor, the strongest confidence among its incident ACCEPTED pairs. READ THE CAVEAT BELOW BEFORE USING THIS FIELD.
- `AuthorshipRecord.matchDecisionId` is meant to equal `ClusterAssignment.referenceId`, which is `decisionId` when present, otherwise the `asg:` assignment id (core `ClusterAssignment.referenceId`, read from code; the use on the Spark side was not examined here).

**CONFIDENCE CAVEAT (review-1 finding F7). `confidence` is not a probability, and rows with and without a decision are not comparable.** SOURCE: the `Assignments` scaladoc lines 25-31 and `build`, re-read by the author.

- For a row WITH a decision, the value is that `CLUSTER_ASSIGNMENT` decision's confidence, which comes from the pair evidence that decided the merge.
- For a row WITHOUT a decision, the value is a POLICY CONSTANT or a RULE CONFIDENCE, NOT a calibrated probability:
  - a singleton, and a member of a contradicted component, gets 1.0 because NOTHING WAS MERGED. The 1.0 expresses "this identity holds one mention", not "this identity is 100 % correct".
  - an anchor gets the strongest confidence among its incident ACCEPTED pairs, and can therefore INHERIT THE F-C RULE CONFIDENCE 1.0 (rule `DBLP_PERSON_LABEL_EQUAL`, which accepts equal suffix-less DBLP person labels without verification; finding F-C, open, section 5). That is a rule confidence, not evidence of correctness and not P(correct).
- Consequence for consumers, including the Spark side: do NOT read these values as probabilities, and do NOT compare a row that has a decision with a row that does not. Spark carries the value through as `AuthorshipRecord.matchConfidence` per mention, and `CanonicalResearcher.resolutionConfidence` is the MINIMUM `matchConfidence` over the researcher's mentions (`modules/spark/.../CanonicalTables.scala` lines 240 and 284, read by the author), which `GraphExport` then writes as a `resolutionConfidence` property of the researcher graph node (`GraphExport.scala` line 135). Core documents that field as "confidence in [0, 1] that all linked mentions are this one person" (`Bibliographic.scala`), and for a one-mention identity that number is the policy constant 1.0, so a researcher node with `resolutionConfidence` 1.0 may simply be a mention nobody merged. A mention with no assignment at all gets `matchConfidence = 0.0` in Spark (invariant `MENTION_WITHOUT_ASSIGNMENT`, see [spark-jobs.md](spark-jobs.md) section 4.1), which is a third, different meaning. No calibration of any of these numbers exists: no calibration or tuning was done. Phase 16 labels exist (n 165, section 1) but were used only for evaluation.

Run-summary counters added (`run-summary.json`): `assignments_emitted`, `assignments_with_decision`, `assignments_without_decision_singleton`, `assignments_without_decision_anchor`, `assignments_orcid_identity`, `mentions_distinct`, `mentions_duplicate_inputs`, and `mentions_duplicate_inputs_conflicting` (added by the F10 repair; SOURCE: `ResolutionRun.scala` lines 112-120).

*Phase 11 (2026-11-11): new reason codes and counters* (SRC `Decisions.scala` lines 329 to 335; `ResolutionRun.scala` lines 229 to 239 and 301). Reason codes on `CLUSTER_ASSIGNMENT` decisions: `CLUSTER_ORCID_DISPUTED` (A-2), `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` and `CLUSTER_CHAINED_PAIR_UNRESOLVED` (A-3); features `cluster_pairs_not_evaluated` and `cluster_pairs_unresolved`. Six new `run-summary.json` counters:

| Counter | Meaning (REPORT 14) |
|---|---|
| `clusters_orcid_disputed` | merged clusters denied the ORCID identity (A-2) |
| `orcids_split_across_identities` | ORCID values whose asserting mentions ended under two or more researcher ids, including the earlier singleton case |
| `cluster_member_pairs_not_evaluated` | pairs inside merged clusters that were never evaluated (A-3) |
| `cluster_member_pairs_unresolved` | pairs inside merged clusters evaluated UNRESOLVED (A-3) |
| `mentions_chained_in_merged_clusters` | mentions with a chained pair (A-3) |
| `clusters_merged_chained` | merged clusters with at least one chained member (A-3) |

The codes and feature names match core's patterns (`[A-Z][A-Z0-9_]*` and `[a-z][a-z0-9_]{0,63}`), and no core contract enumerates them (report 17). Outcome changes for a disputed cluster (REPORT 14): its researcher id changes from `orcid:<o>` to `scr:v1:<smallest mention>`, so its decisions' `targetId` and `decisionId` change; its smallest member becomes an anchor with no decision, so `assignments_with_decision` and `cluster_assignment_decisions` drop by one per such cluster, and `assignments_orcid_identity` drops. Whether this happens on the 1k, 10k or 50k cohorts is NOT verified; no run was made, and the committed review-queue artifacts were not regenerated (REPORT 14).

*Phase 11 (2026-11-11), known limit G2-1 (human decision 14, "Document as a limit").* The A-2 and A-3 flags reach ONLY the ER `decisions.jsonl` (reason codes and features) and `run-summary.json` (counters). `ClusterAssignment`, the only ER record Spark reads, carries no flag, so the Spark researcher table, storage and the RAG runtime cannot see a chained or disputed identity, and `ClusterAssignment.confidence`, and from it `CanonicalResearcher.resolutionConfidence`, can still be up to 1.0 for a chained identity (report 17, G2-1, MEDIUM, by reading: `Assignments.scala` lines 66 to 93; Spark `CanonicalTables.scala` lines 157 to 158 and 240). When the never-compared mention is the anchor, its own row has no decision and the chain shows only on the other member's decision; for a disputed ORCID the anchor row carries nothing and the only trace downstream is `scr:` in place of `orcid:` (report 17). Carrying a flag would need a core contract change (domain-engineer) plus ER and Spark changes and a regenerated output; none is made in Phase 11. See [spark-jobs.md](spark-jobs.md).

Fail-loudly conditions (`IllegalStateException`, read from code): a non-anchor member of a merged cluster with no decision; an anchor with no incident accepted pair; two assignments sharing a researcherId while some `clusterSize` disagrees with the number of mentions assigned to it (added by the **review-1 F2** repair); and a failed run invariant, namely when the assignment count differs from `mentions_distinct`, the assignment mention-id set differs from the mention-id set, or `assignments_with_decision` differs from `cluster_assignment_decisions`.

Behaviour change, PENDING HUMAN CONFIRMATION: `ResolutionRun` now collapses duplicate input mention ids to the first occurrence and counts the rest in `mentions_duplicate_inputs`. The agent reported 0 duplicates in the real inputs. This was not in the literal order and the first `sbt check` run failed on a `tests/` adversarial duplicate-mention test until it was fixed (agent-reported).

Duplicate inputs whose CONTENT differs (review-1 finding F10, repaired). The behaviour is UNCHANGED: the first occurrence is kept, the rest are counted, and the run does not fail. What is new is the audit counter `mentions_duplicate_inputs_conflicting`, which counts the duplicate input mention ids whose content DIFFERS from the kept first occurrence (SOURCE: `ResolutionRun.scala` lines 113-119, "Duplicates keep the first occurrence (unchanged behaviour). A duplicate whose content differs is counted, not fatal: the run stays deterministic and the count is the audit"). A silent content conflict is therefore visible in `run-summary.json` instead of invisible. Observed value, RUN-SUMMARY-READ (the author opened the gitignored `modules/entity-resolution/target/phase6-runs/dblp-1000/*/run-summary.json` with a read-only `python3 -I` script on 2026-11-05; this confirms what the file says, it is not a replay of the run): `mentions_duplicate_inputs_conflicting` = 0 in both **review-1 F2** reruns, alongside `mentions_duplicate_inputs` = 0, so the 1k cohort has no duplicate input mention id at all and the conflicting path was not exercised on real data. The counter is absent from the two earlier run summaries (`...-0001` and `...-0002`), which predate it.

Residual case after the **review-1 F2** repair, *closed in Phase 11 (2026-11-11, finding A-2)*. The Phase 6 text said: the Clusterer could still give TWO DIFFERENT MERGED CLUSTERS the same `orcid:<id>` when each asserts only that one ORCID and they are not in one component, and the `clusterSize` cross-check made the run FAIL LOUDLY. That no longer happens: under the Phase 11 rule (section 7) neither cluster takes `orcid:<id>`; both take their own `scr:v1:` hypothesis ids and are flagged `CLUSTER_ORCID_DISPUTED`, so the cross-check is not triggered (report 17, by reading; REPORT 15 test :84, executed). The cross-check is kept as a safety net (SRC `Assignments.scala`). Also not covered (AGENT-REPORTED): a REJECTED pair between two same-ORCID mentions, because no such path was found (the exact-identifier path accepts first).

Flagged in the report, not resolved: byte-identity of default decisions against Phase 5 HEAD output was not observed; all outputs depend on the unvalidated `er-researcher-v1` (findings F-B, F-C, F-F open).

**Review-1 F2** verification, AGENT-REPORTED (`repairs.md`), not replayed by the author: tests were written first and 4 of 16 `ClusterAssignmentSpec` tests failed on the old code (the same-ORCID contradicted component reproduced the bug); a clean pre-fix failure list for one rewritten test was not captured; after the fix `entityResolution/test` reported 104 passed, 0 failed. The 1k reruns (ER run ids 0012 default and 0013 noFC, output directories `...-F2`) compared assignments and decisions on semantic fields with "0 differences" against the earlier runs (2402 assignments; 207 and 195 `orcid:` ids; 3455 and 3306 decisions), so the Spark inputs did not need regeneration. The author did not repeat that record-by-record comparison, but did read the four run summaries (RUN-SUMMARY-READ, as above) and found the assignment counters of run 0012 identical to run 0001 and of run 0013 to run 0002: `assignments_emitted` 2402, `assignments_with_decision` 819 / 670, `assignments_without_decision_anchor` 347 / 322, `assignments_without_decision_singleton` 1236 / 1410, `assignments_orcid_identity` 207 / 195, `mentions_in_merged_clusters` 1166 / 992. Equal counters are weaker evidence than the agent's field-by-field comparison: they would not reveal a changed researcherId that kept the same counts. The current Spark runs 0016 and 0017 (and the earlier 0014 and 0015) consumed the ORIGINAL assignment files of ER runs `...-0001` and `...-0002`, not the review-1 F2 rerun outputs 0012 and 0013 ([spark-jobs.md](spark-jobs.md) section 11.1; MANIFEST-READ by the author on 2026-11-05: the `cluster-assignment` input of run 0016 holds `"producerRunId": "run-6a1b2c3d-0001-4000-8000-000000000001"` and of run 0017 `...-0002`).

## 10. Review queue and human labelling

Generation: `review/ReviewQueueMain` (usage in section 12). The committed artifacts are in `modules/entity-resolution/review-queue/er-researcher-v1/`:

- `review-queue.jsonl`: 420 core `ReviewItem` lines. An item has `itemId` (`ri:...`), `candidateId`, `sourceRecordId`, `targetId` (mention ids), `sourceRef`, `targetRef`, `matchPath`, `split`, `policyVersion`, provenance. It contains no label, no score, no decision and no rule name.
- `review-context.jsonl`: 420 lines of display facts for the reviewer, keyed by `itemId`: per side the mention id, name as written, position, team size, title, year, venue key, coauthors, source reference. No score, decision or label.
- `review-queue-report.json`: availability, quota and selection per stratum and split, counters, seed, policy digest.

Counts replayed by the author from `review-queue.jsonl` on 2026-11-05 with a short `python3 -I` script: 420 items, 420 distinct `itemId`; split EVALUATION 289, TUNING 131; by `matchPath` EXACT_ID 178, PROBABILISTIC 140, LLM_ADJUDICATED 80, DETERMINISTIC_BIBLIOGRAPHIC 22; 398 items with both sides in the same dataset (DBLP to DBLP) and 22 cross-source. These agree with the numbers in `review-queue-report.json` and in work order 2's summary.

Built from the 50k DBLP cohort plus the bounded OpenAlex and Crossref samples (`review-queue-report.json`: `cohortWorks` 50000, `mentions` 195026, `pairs_scored` 4804559, seed `review-v1`). The review-queue run's own timing field in that report is local and not scaling evidence.

How the sample is drawn (`review/ReviewQueue.scala`):

- Split rule: `Split.of(candidateId, seed, tuningPercent)` = the first 8 hex digits of SHA-256 over (tag `scholarchain/er/review-split/v1`, seed, candidate id), taken as a number, modulo 100; below 30 is TUNING, otherwise EVALUATION. It depends only on the candidate id and the seed and is fixed before the pair is scored, so no score, decision or label can influence it.
- Strata: the pair is scored only to find its stratum (match path plus a label, for example `EXACT_ID|ORCID_DIFFERENT`, `PROBABILISTIC|SCORE_REJECT/SURNAME_MATCH`, `LLM_ADJUDICATED|ADJUDICATION_BAND`, or `CONFLICT/<rule>`). Default quotas are in `QueuePlan.DefaultQuotas`; unlisted conflict strata get 5. Selection inside a bucket takes the pairs with the smallest hash of (select tag, seed, candidate id). A shortfall is refilled round-robin from strata with spare pairs up to the target of 420. The quotas are a sampling design, so the queue over-represents rare strata and is not a random sample of pairs: precision and recall on it are stratum-weighted and must not be read as population rates.
- The reviewer's context shows DBLP person labels with their numeric suffix (for example `Jun Zhou 0014`), because it shows the name as written. This is the same source property rule 5 trusts. Observation, not a defect report: a reviewer who trusts the suffix will agree with that rule by construction. The reviewer instructions (a human task) may want to say whether to rely on it.

**OPEN human decisions about labelling (no recommendation; none is decided).**

1. The DBLP numeric homonym suffix is visible in the context sheet, and rule 5 trusts it. Labels for the strata that depend on it (`DBLP_PERSON_LABEL_EQUAL`, `DBLP_PERSON_LABEL_DIFFERENT_SUFFIX`) are therefore not independent of the rule, and should be reported separately from the other strata.
2. Equal suffix-less DBLP labels are accepted by rule 5a at confidence 1.0. This is unverified.
3. Plain different ORCIDs give REJECTED, not CONFLICT (section 5, finding F3).

**How a human labels.** Dated Phase 16 note (2026-11-23): the 168 labels in `modules/entity-resolution/review-queue/er-researcher-v1/labeling/gold-labels.jsonl` were produced by model suggestion at the human architect's request and human-reviewed. The converter `csv_to_gold_labels.py` hard-codes `labellerRole` `HUMAN_ANNOTATOR` (line 87) and `transformationId` `human.gold-label` (line 95), which overstates this; the human decided on 2026-11-23 (work order item 17) to document it as a waiver, with the fields unchanged and the real provenance in the `notes` field, the reports and these docs. The validator requires a human role. The design rule below is unchanged, and the Phase 16 labels departed from it (see the dated note above): agents are meant to create no labels (`GoldLabel.labellerRole` has only `HUMAN_ANNOTATOR`, `HUMAN_ADJUDICATOR`, `DOMAIN_EXPERT`, and the validator requires `provenance.transformationId` to start with `human.`). The human writes a JSONL file, one core `GoldLabel` per line, in any location outside the matching code:

```json
{"schemaVersion":1,"itemId":"ri:<from review-queue.jsonl>","label":"SAME","labellerRole":"HUMAN_ANNOTATOR","labelledAt":"2026-11-05T10:00:00Z","notes":"free text, may be empty","provenance":{"codeVersion":null,"pipelineRunId":"run-<uuid>","schemaVersion":1,"sources":[<the item's sourceRef and targetRef>],"transformationId":"human.gold-label","transformationVersion":"1.0.0"}}
```

This line is the field list of the committed fixture `modules/core/src/test/resources/golden/v1/GoldLabel.json` written on one line; its `itemId` and values are an illustration of the format, not a label of this queue. Rules from the validator:

- `label` is one of `SAME`, `DIFFERENT`, `CANNOT_DETERMINE`. `CANNOT_DETERMINE` labels are kept but excluded from the metrics and only counted.
- `labelledAt` is an ISO-8601 UTC instant (`...Z`).
- `provenance.transformationId` must start with `human.` (for example `human.gold-label`). `pipelineRunId` has the form `run-<uuid>` as in the fixture; `sources` are the item's two source references (the same as `sourceRef` and `targetRef` in the item).
- Labels refer to items only by `itemId`. Two labels with different verdicts for one item make `EvalMain` refuse and ask for a human resolution.
- The spec minimum for the evaluation set is checked in the report field `meetsSpecMinimumOf200Labelled` (200 labelled pairs on the EVALUATION split, a threshold in `EvalMain`; the spec line was not re-read for this document).

## 11. Evaluation tooling and metrics

`eval/EvalMain` (usage in section 12) joins items, labels and decisions and writes `evaluation-report.json` (also printed). It has not been run on real labels: there are none. Its code paths are exercised by `EvaluationSpec` (module test, exists) and by adversarial and leakage tests under `tests/adversarial/` (not run by the author).

It refuses to run (exit code 2, message `EVALUATION REFUSED:`) when: the tuning and evaluation sets overlap (an item id in both splits, or a candidate pair under items of different splits); a label names an unknown item; two labels of one item disagree; a labelled pair has no decision; decisions come from more than one policy version; a line cannot be decoded. With `seed=` and `tuning=` it also checks every item's split against the deterministic assignment. It never writes a label.

Metric definitions (comment on `Metrics`; gold `SAME` is the positive class; `CANNOT_DETERMINE` excluded):

- tp: gold SAME and ACCEPTED. fp: gold DIFFERENT and ACCEPTED. tn: gold DIFFERENT and REJECTED.
- fn: gold SAME and not ACCEPTED, that is REJECTED, UNRESOLVED or CONFLICT. Every abstention on a true match counts as a miss for recall. `fnRejected` counts only the wrong rejections.
- precision = tp / (tp + fp). recall = tp / (tp + fn). f1 = harmonic mean. `recallDecided` = tp / (tp + fnRejected).
- coverage = (ACCEPTED + REJECTED) / n. `unresolvedRate` = UNRESOLVED / n. `conflictRate` = CONFLICT / n. A ratio with a zero denominator is null.
- Human-review decisions (method `HumanReview`) have no rung path. They get their own bucket `researcherIdentity.humanReviewDecisions` (null when none), are excluded from every `byDecisionPath` row, and are counted in `overall` only (`Evaluation.scala` line 136; `EvalMain` note "human-review decisions are in overall only; never in a byDecisionPath row").
- Reported overall, by decision path (the rung that decided), by sampling path (the item's `matchPath`), with the full confusion matrix. Because the queue is stratified, the by-path rows are the meaningful ones.
- Error analysis lists false positives (highest confidence first) and false negatives, up to `max-errors` (default 25); the report states when fewer than ten of either exist.
- Threshold sensitivity: a grid of accept thresholds 0.55 to 0.90 and reject thresholds 0.20 to 0.45, step 0.05, with `reject < accept`, rescoring PROBABILISTIC decisions from their recorded features; exact-rule and LLM decisions stay fixed. The report has a sibling key `thresholdSensitivityWarning`: on the EVALUATION split it reads "REPORT ONLY: the sensitivity grid was computed on the EVALUATION split; thresholds must not be selected from it"; on TUNING, "computed on the TUNING split".
- Threshold-change reporting: `policy-new=<policy.json>` adds old and new metrics, the list of policy differences (`PolicyStore.diff`), and every item whose outcome flips. On the EVALUATION split the report carries the warning "REPORT ONLY: this effect was computed on the EVALUATION split; thresholds must not be selected from it". Any new policy also needs a new `policyVersion`.

## 12. Commands

Usage shapes below are copied from the scaladoc of each entry point. The reports of Phase 5 do not record the exact command lines of the runs that produced the committed review queue or the 10k run, and these commands were NOT replayed by the author (they need `sbt`; the cohort files `dblp-1000.jsonl.gz`, `dblp-10000.jsonl.gz` and `dblp-50000.jsonl.gz` are present under `datasets/scale-cohorts/dblp-2026-11-01/`). Argument syntax is `key=value` (`Args.parse`).

```text
ResolveMain (works=<dir[,dir]> | cohort=<dblp-N.jsonl.gz> [samples=<datasets/samples>]) out=<dir>
  [matches=<dir>] [conflicts=<dir>] [teams=<dir>] [pairs=<dir>]
  [adjudication=none|stub-abstain|replay] [cache=<dir>] [run=<run id>]
  [decided=<ISO instant>] [code=<revision>] [model=<model version for replay>]
  [variant=default|noFC]

ReviewQueueMain cohort=<dblp-N.jsonl.gz> out=<dir> [samples=<datasets/samples>] [seed=review-v1]
  [target=420] [tuning=30] [run=<run id>] [decided=<ISO instant>] [code=<revision>]

EvalMain items=<review-queue.jsonl> labels=<gold-labels.jsonl> decisions=<decisions.jsonl>
  split=<EVALUATION|TUNING> out=<dir> [policy=<policy.json>] [policy-new=<policy.json>]
  [seed=<split seed> tuning=<percent>] [max-errors=25]
```

The main classes are `scholarchain.entityresolution.ResolveMain`, `scholarchain.entityresolution.review.ReviewQueueMain` and `scholarchain.entityresolution.eval.EvalMain`. How to launch them (an sbt `runMain` invocation or a packaged classpath) is not documented in the reports and was not determined here. To evaluate, `decisions.jsonl` must come from a `ResolveMain` run over the same mentions as the queue, under the same policy version, or `EvalMain` refuses with "labelled item(s) have no decision for their pair".

### Phase 6 option `variant` and recorded 1k runs

`variant=default|noFC` (Phase 6; the usage line above was extended from the agent's report, the option was not read in `ResolveMain` by the author). `noFC` is a COMPARISON RUN ONLY and is never the default. It uses policy label `er-researcher-v1-noFC` and skips only the rule that accepts equal DBLP person labels without a homonym suffix (finding F-C, section 5 rule 5a for suffix-less labels). Thresholds, weights and the policy JSON are unchanged. The two variants produce different ids, so compare them by `mentionId`, never by `researcherId` or `decisionId`.

Two launch commands, AGENT-REPORTED (entity-resolution-engineer, both exit 0; not replayed by the author, who did not run `sbt`). The orchestrator's record of them, with the arguments unabbreviated, is in [`agent-runs/phase-06/command-output.md`](agent-runs/phase-06/command-output.md), section "ER local runs"; it is agent-reported there too. Inputs: cohort `datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz`, `decided=2026-11-05T00:00:00Z`, `code=working-tree-on-ac129cb`, stub-abstain adjudication. `...` stands for the cohort path above:

```text
sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=... decided=... code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1 run=run-6a1b2c3d-0001-4000-8000-000000000001"

sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=... decided=... code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1-noFC variant=noFC run=run-6a1b2c3d-0002-4000-8000-000000000002"
```

Output is under the gitignored `target/` (confirmed with `git check-ignore`), so it is reproducible from the working tree plus the command, not from a commit. `cohort=...`, `decided=...` in the commands are abbreviated here; the report abbreviates them the same way.

Observed counts on the DBLP 1k cohort (2402 mentions). AGENT-REPORTED, and every row below was also re-read by the author from the two `run-summary.json` files on disk on 2026-11-05 (RUN-SUMMARY-READ, section 9; the counter names are `assignments_emitted`, `assignments_with_decision`, `assignments_without_decision_anchor`, `clusters_singleton` and `clusters_merged`), with the same values:

| | default | noFC |
|---|---|---|
| assignments | 2402 | 2402 |
| with decision | 819 | 670 |
| anchors | 347 | 322 |
| singletons | 1236 | 1410 |
| clusters merged | 378 | 352 |

The report also lists mentions in merged clusters (1166 and 992) and pair outcomes (default: ACCEPTED EXACT_ID 2239, ACCEPTED PROBABILISTIC 4, UNRESOLVED 313, REJECTED 80; noFC: 491, 857, 1208, 80). The report says noFC removes 1748 EXACT_ID accepts, of which 853 return as probabilistic accepts. These are conditional on the unvalidated policy and are not quality numbers.

## 13. Leakage controls and their limits

Controls in place (all read from code unless marked):

1. The review item and context carry no label, score or decision (core `ReviewItem` has no such field; the core leakage test checks field names).
2. The split is a function of candidate id and seed alone, fixed before scoring.
3. `GoldLabel` is structurally separate: no matching record references it, labels reference items by id only, and `Evaluation` is the only code that reads labels (comment in `Evaluation.scala`: "no matching code imports it").
4. `MatchPolicy.tunedOnSplit` may never be `EVALUATION` (core validation: "thresholds must not be tuned on the EVALUATION split"). It is currently null.
5. `EvalMain` refuses split overlap and labels that cannot be joined, and warns that evaluation-split effects are report-only.
6. Test coverage: `tests/adversarial/ErLabelLeakageSpec.scala` and `LeakageAndInputsSpec` in the module (exist; not run by the author). Per the test-engineer report they prove the code and inputs carry no labels.

Limits, stated plainly:

- The tests cannot prove that nobody hand-tuned a threshold or weight after looking at EVALUATION labels. That discipline is procedural. The report's `policyTunedOnSplit` field records only what a policy claims.
- Strata are chosen from the system's own output (match path and rule), so the queue is conditioned on the current policy. A new policy version needs a new queue, or its evaluation covers only items the old policy surfaced.
- *Phase 11 (2026-11-11), finding A-7 (review report 08, LOW, recorded as a limit): split leak by shared mention.* The split is computed per candidate pair (`review/ReviewQueue.scala` lines 26 to 32, per the reviewer), so pairs (M,X) and (M,Y) that share mention M can fall in TUNING and EVALUATION respectively, and tuning on one would leak into the evaluation of the other. `Evaluation.checkSplits` catches only the same candidate in both splits. The reviewer checked 2 sampled mentions and found no shared mention, so this is structural, not observed; no tuning has happened yet. Fix (split by name group or mention) is entity-resolution-engineer's and not made.
- The `TUNING` split holds 131 items; no tuning has been done. With 289 items on EVALUATION, per-stratum counts are small (some strata have under 10 items in a split, see the report buckets), so per-path metrics will have wide uncertainty. No interval method is implemented.

## 14. Known limits and open items

- Evaluation numbers exist only from the Phase 16 evaluation (updated 2026-11-23): n 165, in `reports/experiments/phase-16-er-gold-results-v1.md`. The labels are model-suggested and human-reviewed, the sample is stratified and below the spec's 200, and adjudication was a stub. They are not an accuracy claim for the resolver (section 1).
- Weights and thresholds untuned (section 7).
- Work resolution not implemented (section 2).
- The DBLP numeric-suffix convention and the equal-suffix-less-label rule are unverified assumptions (section 5); how to label them is an open human decision (section 10).
- Plain different ORCIDs are REJECTED rather than CONFLICT (finding F3, open decision).
- Sample dataset versions are hard-coded defaults (section 3).
- 55% UNRESOLVED in the 10k run under the abstain stub; AGENT-REPORTED (section 8). A real model would change this; none was called.
- Phase 5 F1 (comma-form particles) and **Phase 5 F2** (non-finite scores) were reported fixed in the module by the coordinator; the coordinator's `sbt` result is not an author observation. Hadoop `NameKeys` now mirrors the F1 step (hadoop-engineer); the cross-module repoint is done: `tests/contracts/ErBlockingParityContractSpec.scala` reads `modules/hadoop/src/test/resources/golden/er-blocking-vectors-v2.jsonl` (line 21, verified with grep) and passes in the orchestrator's `sbt -batch check`.
- `citation_evidence` is always omitted because no input has citation data; its weight is 0 anyway.
- Phase 6 gap closed in the working tree by `cluster-assignments.jsonl` (section 9); the duplicate-mention-id collapse is pending human confirmation.
- `ClusterAssignment.confidence` is not a probability, and rows with and without a decision are not comparable (the confidence caveat in section 9, review-1 finding F7). Nothing in the pipeline is calibrated: no calibration or tuning was done, and the Phase 16 labels (n 165, section 1) were used only for evaluation.
- Residual **review-1 F2** case: *closed in Phase 11 by A-2* (section 9); such clusters now take hypothesis ids and are flagged `CLUSTER_ORCID_DISPUTED` instead of failing the run.
- *Phase 11 (2026-11-11), A-3 (option (b)):* single-link chaining is flagged, not prevented (section 7). Whether to refuse chained merges (complete-link) under a new policy version is an architect decision for later.
- *Phase 11 (2026-11-11), G2-1 (human decision 14):* the A-2 and A-3 flags reach only `decisions.jsonl` and `run-summary.json`; `ClusterAssignment`, Spark, storage and the RAG runtime do not carry them, and `resolutionConfidence` can still be up to 1.0 (section 9).
- *Phase 11 (2026-11-11), A-7:* split leak by shared mention, structural, not observed (section 13).
- *Phase 11 (2026-11-11), F-C:* `DBLP_PERSON_LABEL_EQUAL` accepting suffix-less equal DBLP labels at confidence 1.0 is already disclosed (section 5). Review pass A grades it MAJOR for over-merging while `er-researcher-v1` is unvalidated, and notes that A-2 and A-3 make it worse because F-C accepts feed the union-find chains ([report 08](agent-runs/phase-11/reports/08-code-reviewer-pass-A.md)). It stays open.
- `mentions_duplicate_inputs_conflicting` records that a duplicate input mention id carried different content; the run still keeps the first occurrence and does not fail (section 9, finding F10). No observed value for this counter is recorded here.
- Pair counts differ between the in-process ER blocking (review-queue report: 4,804,559 pairs scored over 195,026 mentions including samples) and the Hadoop scratch run (4,801,557 candidates over the 50k cohort); the two inputs are not identical and the reports do not reconcile them. Not an observed defect.
- Hadoop J05/J06 counter-count limit (F-R2) is UNVERIFIED (`hadoop-jobs.md`).
- Local timings are not scaling evidence. No EMR, S3 or AWS run took place in Phase 5.
- Junk empty directories from the `format-scala.sh` path defect exist under `modules/` (reported by the orchestrator; for example `modules/entity-resolution/modules/hadoop/src/...`, seen by the author). They hold no files that the author saw; removal belongs to the human or factory-engineer.
