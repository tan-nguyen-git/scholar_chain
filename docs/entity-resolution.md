# Entity resolution (Phase 5, stage S05)

Written 2026-11-05 by documentation-engineer (stage S19, Phase 5 work order 6). It describes the uncommitted working tree on top of repository HEAD `8ba50e6`, so the code can still change before the Phase 5 commit. Every statement was read from code or a committed resource, except where a row or sentence says AGENT-REPORTED (taken from a stage report, not replayed) or UNVERIFIED. The author did not run `sbt`. The orchestrator observed `sbt -batch check` exit 0 after the review fixes (including the over-cap audit file, the human-review bucket and the sensitivity warning), with these test counts: core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43. That is the orchestrator's run, not replayed by the author.

Related: `hadoop-jobs.md` (J05 blocking and J06 candidates), `agent-runs/phase-05/reports/01..04` (stage summaries), `../CLAUDE.md` and `agents.md` (rules, not restated here).

## 1. Result in one paragraph

No evaluation number exists. There are no human gold labels, so precision, recall, F1, coverage and every other metric are NOT MEASURED. The tooling that computes them exists (section 11) and has not been run on real labels. The match policy `er-researcher-v1` is expert-set and untuned. A label-free review queue of 420 items is ready for a human to label (section 9).

## 2. Scope

- In scope: researcher identity. Author mentions (records `AuthorMention` inside works) are linked to researcher identities. The link kind is `MENTION_TO_RESEARCHER`; `PolicyStore.check` rejects every other link kind with "only MENTION_TO_RESEARCHER is implemented".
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

Scoring (`PolicyStore.score`): the weighted sum of the available features, clamped to [0, 1], omitted features count 0. After fix F2, a non-finite feature value or weight (NaN, infinity) is ignored and contributes 0, so a score is never NaN and a bad value cannot by itself cause ACCEPTED. Classification is core `MatchPolicy.classify`. For a PROBABILISTIC decision the confidence is the score; the top three weighted contributions are recorded as reason codes `FEATURE_<NAME>`.

Run flow (`ResolutionRun`): candidates (exact-identifier pairs first, then blocking pairs not already present) are evaluated in order; pairs eligible for adjudication are held; every other non-ACCEPTED pair is written as a decision at once; ACCEPTED pairs are written after clustering.

Clustering (`Clusterer`): union-find over ACCEPTED pairs. A connected component is not merged, and is reported as contradicted, when it contains (a) a pair evaluated REJECTED or CONFLICT, (b) two mentions asserting different ORCIDs, or (c) two mentions of one work. Every mention of a contradicted component stays its own identity and its ACCEPTED pair decisions are replaced by CONFLICT decisions with reason `TRANSITIVE_CONTRADICTION`. A merged cluster's researcher id is `orcid:<iD>` when its members assert exactly one ORCID, otherwise the hypothesis id (below) of its smallest mention id. Singletons are their own one-mention identity.

## 8. Adjudication (no model was called)

- Port: `ModelPort` receives a validated core `AdjudicationRequest` and returns raw JSON text that is parsed strictly with core `AdjudicationModelOutput` (unknown keys rejected). The model returns verdicts `ACCEPT`, `REJECT` or `ABSTAIN` per supplied candidate id, never identifiers; the decided pair is always the supplied pair.
- Eligible: PROBABILISTIC pairs that are UNRESOLVED and inside the band [0.45, 0.70). Exact-rule decisions and CONFLICT decisions are never sent. At most `maxItemsPerRun` (500) are sent, smallest candidate ids first; the rest are marked `ADJUDICATION_CAP_REACHED`. Requests are chunked by source mention, 20 candidates per request.
- Request content: features and short display facts (names, titles, years, venues, each at most `MaxFactChars`).
- Cache: key `sha256:` of the input hash plus prompt version, model version and policy version (core `AdjudicationRequest`); `InMemoryAdjudicationCache` and `FileAdjudicationCache` (one canonical-JSON file per response, named by the hash digits). A cached response is re-validated against the request; an invalid one counts as a cache miss. `adjudication=replay` uses `ReplayOnlyModel`, which never answers, so only cached responses decide.
- Stubs: `AbstainStubModel` (default, abstains on everything), `ScriptedStubModel` (tests). Source comment: "No implementation in this repository calls a network service ... a real model needs a written cost approval." No real model call has been made and none can be made with this code.
- Effect: under the default `stub-abstain`, every band pair stays UNRESOLVED (reason `LLM_ABSTAINED`). AGENT-REPORTED, not replayed: in the bounded 10k resolution run (28,967 mentions, 79,189 pairs) 55% were UNRESOLVED under the abstain stub. The report does not say whether 55% is of pairs or of decisions, and the command and output of that run are not committed. Treat it as an indication that the probabilistic band is wide, not as a quality number. Local timings are not scaling evidence.

## 9. Output: `MatchDecision`

`ResolveMain` writes `decisions.jsonl` (core `MatchDecision`, canonical JSON, one per line), `oversize-blocks.jsonl`, `exact-identifier-groups-over-cap.jsonl` (section 4), `input-rejects.jsonl` and `run-summary.json` (counters, policy version and digest, adjudication stats).

A core `MatchDecision` links a mention to a researcher id, but a pair decision is about two mentions. The design (comment in `matching/Decisions.scala`; the core limitation was routed to domain-engineer):

- Hypothesis target: for a pair (s, t), the decision's `targetId` is the hypothesis researcher of t, `StableIds.scholarChainResearcherId(policyVersion, t.mentionId)`, the id t would have as a one-mention identity. ACCEPTED means "s is the researcher that t is". `sourceRecordId` is s (the smaller mention id).
- Cluster decisions: after clustering, each member of a merged cluster gets an ACCEPTED decision to the cluster's researcher id (`CLUSTER_ASSIGNMENT`, features plus `cluster_size`), carrying the strongest incident ACCEPTED pair as evidence. The anchor member, whose hypothesis id equals the cluster id, gets no decision.
- Every decision carries: method (exact identifier, exact bibliographic, probabilistic, LLM adjudication), features, rules fired, model and prompt version when adjudicated, confidence, outcome, reason codes, `decidedAt`, run id, policy version, and provenance with the two source references, run id, transformation `er.resolve-researcher` and version. J04-derived conflicts use transformation `er.j04-conflict`; adjudication requests use `er.adjudication`.
- Provenance is checked across the module boundary by `tests/contracts/ErDecisionProvenanceContractSpec.scala` (exists; not run by the author).

Open gap (Phase 6): a mention that is a singleton, an anchor of a merged cluster, or never a candidate has NO decision, so nothing links it to its researcher id in the decision file. Core `AuthorshipRecord` has no `matchDecisionId`-style field that could point at one. The entity-resolution engineer routed this to domain-engineer as a Phase 6 contract question. Phase 6 must decide how Spark learns the researcher id of such mentions (for example, from a cluster-assignment file that does not yet exist).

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

**How a human labels.** Agents create no labels (`GoldLabel.labellerRole` has only `HUMAN_ANNOTATOR`, `HUMAN_ADJUDICATOR`, `DOMAIN_EXPERT`, and the validator requires `provenance.transformationId` to start with `human.`). The human writes a JSONL file, one core `GoldLabel` per line, in any location outside the matching code:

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

ReviewQueueMain cohort=<dblp-N.jsonl.gz> out=<dir> [samples=<datasets/samples>] [seed=review-v1]
  [target=420] [tuning=30] [run=<run id>] [decided=<ISO instant>] [code=<revision>]

EvalMain items=<review-queue.jsonl> labels=<gold-labels.jsonl> decisions=<decisions.jsonl>
  split=<EVALUATION|TUNING> out=<dir> [policy=<policy.json>] [policy-new=<policy.json>]
  [seed=<split seed> tuning=<percent>] [max-errors=25]
```

The main classes are `scholarchain.entityresolution.ResolveMain`, `scholarchain.entityresolution.review.ReviewQueueMain` and `scholarchain.entityresolution.eval.EvalMain`. How to launch them (an sbt `runMain` invocation or a packaged classpath) is not documented in the reports and was not determined here. To evaluate, `decisions.jsonl` must come from a `ResolveMain` run over the same mentions as the queue, under the same policy version, or `EvalMain` refuses with "labelled item(s) have no decision for their pair".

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
- The `TUNING` split holds 131 items; no tuning has been done. With 289 items on EVALUATION, per-stratum counts are small (some strata have under 10 items in a split, see the report buckets), so per-path metrics will have wide uncertainty. No interval method is implemented.

## 14. Known limits and open items

- No evaluation numbers: no labels exist (section 1).
- Weights and thresholds untuned (section 7).
- Work resolution not implemented (section 2).
- The DBLP numeric-suffix convention and the equal-suffix-less-label rule are unverified assumptions (section 5); how to label them is an open human decision (section 10).
- Plain different ORCIDs are REJECTED rather than CONFLICT (finding F3, open decision).
- Sample dataset versions are hard-coded defaults (section 3).
- 55% UNRESOLVED in the 10k run under the abstain stub; AGENT-REPORTED (section 8). A real model would change this; none was called.
- F1 (comma-form particles) and F2 (non-finite scores) were reported fixed in the module by the coordinator; the coordinator's `sbt` result is not an author observation. Hadoop `NameKeys` now mirrors the F1 step (hadoop-engineer); the cross-module repoint is done: `tests/contracts/ErBlockingParityContractSpec.scala` reads `modules/hadoop/src/test/resources/golden/er-blocking-vectors-v2.jsonl` (line 21, verified with grep) and passes in the orchestrator's `sbt -batch check`.
- `citation_evidence` is always omitted because no input has citation data; its weight is 0 anyway.
- Phase 6 gap: no decision or contract links singleton and anchor mentions to researcher ids (section 9).
- Pair counts differ between the in-process ER blocking (review-queue report: 4,804,559 pairs scored over 195,026 mentions including samples) and the Hadoop scratch run (4,801,557 candidates over the 50k cohort); the two inputs are not identical and the reports do not reconcile them. Not an observed defect.
- Hadoop J05/J06 counter-count limit (F-R2) is UNVERIFIED (`hadoop-jobs.md`).
- Local timings are not scaling evidence. No EMR, S3 or AWS run took place in Phase 5.
- Junk empty directories from the `format-scala.sh` path defect exist under `modules/` (reported by the orchestrator; for example `modules/entity-resolution/modules/hadoop/src/...`, seen by the author). They hold no files that the author saw; removal belongs to the human or factory-engineer.
