# Group 1 gold labelling, er-researcher-v1 (Phase 16 labels: model-suggested, human-reviewed)

History of the labels (corrected in the Phase 16 repair of code-reviewer finding 2). The 168 labels in `packet.filled.csv` and `gold-labels.jsonl` were SUGGESTED BY THE ORCHESTRATING MODEL at the human architect's request (work-order item 13), applied to a copy of `packet.csv` by `merge_suggested_labels.py`, and then human-reviewed by the human architect. The review depth is relayed, not recorded per pair. Rows 6, 27 and 58 were confirmed CANNOT_DETERMINE by the human. The notes column reads 'model-assisted, human-reviewed'. These are not independent human annotations.

Caveats on `gold-labels.jsonl`:

- `labelledAt` 2026-11-23T20:57:04Z is the converter run time. It is not a labelling time.
- `csv_to_gold_labels.py` hard-codes `labellerRole` HUMAN_ANNOTATOR and `transformationId` human.gold-label. Both overstate who annotated the pairs. Human decision 2026-11-23 (work order item 17): documented as a waiver, fields not changed. The real provenance (model-suggested, human-reviewed) is recorded in the notes field of `packet.filled.csv`, in the Phase 16 reports (`reports/experiments/phase-16-er-gold-results-v1.md`), in `docs/entity-resolution.md`, and in the work order.

Recorded sha256 values at this repair: `packet.filled.csv` cadb0bd2b64a89403488c315290c85921ce5bf580c27fa9b1b34ed043e4ff041, `gold-labels.jsonl` dac8395c6f08276216efc40a55e2d69a0e4726af98ed03a9532a4db9e5be9c72.

For the evaluation outcome see `reports/experiments/phase-16-er-gold-results-v1.md`.

The other files here are a selection, a display sheet, or converters.

## Files

| File | What it is |
|---|---|
| `build_packet.py` | Deterministic selection of 168 EVALUATION items and the packet builder. Rule is in its docstring. Rerun: `python3 -I build_packet.py` (outputs are byte-identical). |
| `packet.csv` | The blank sheet. Per item: names as written, position, team size, title, year, venue, coauthors, source reference, blank `label`, blank `notes`. Unchanged. sha256 19a5aa1274f7f67e592d5e336986be40ed1eb15f03185d2d351ea386f8185bea (verified with shasum on 2026-11-23). |
| `packet.filled.csv` | Copy of `packet.csv` with the 168 labels filled by `merge_suggested_labels.py`, notes column later rewritten by `set_notes.py` to 'model-assisted, human-reviewed'. This is the file that was converted. |
| `merge_suggested_labels.py` | Applies the model-suggested labels to a copy of `packet.csv`. Its NOTE constant ('model-suggested; human review pending') was replaced afterwards by `set_notes.py`. |
| `set_notes.py` | Rewrites the notes column of `packet.filled.csv` to 'model-assisted, human-reviewed' after the human review. |
| `gold-labels.jsonl` | The 168 `GoldLabel` records produced by `csv_to_gold_labels.py` from `packet.filled.csv`. Provenance of the labels: model-suggested by the orchestrating model, human-reviewed by the human architect; the review depth is relayed, not recorded per pair. Not independent human annotation. See the caveats above on `labellerRole` and `transformationId`: human decision 2026-11-23 (work order item 17), documented as a waiver, fields not changed. |
| `packet.md` | The same 168 pairs as a reading view. |
| `selection-manifest.csv` | Sampling path, name pattern and `suffix_dependent` flag per item, for the later report. |
| `csv_to_gold_labels.py` | Converter from a filled CSV to `GoldLabel` JSONL. |

## Selection rule (selection-rule-v1) and what it means

Candidates are the 289 EVALUATION items. Items carry no stratum field, and the true stratum depends on the resolver's score and rule, which this packet must not use. So the cells are (queue `matchPath`) x (name pattern computed only from the two displayed names). Quota is integer water-filling to 168: equal share per cell, small cells taken whole, remainder to the largest cells. Inside a cell the smallest `sha256("scholarchain/er/gold-select/v1|" + itemId)` is taken. Observed result of `python3 -I build_packet.py`:

| matchPath | name pattern | available | selected |
|---|---|---|---|
| DETERMINISTIC_BIBLIOGRAPHIC | NO_SUF_DIFF | 2 | 2 |
| DETERMINISTIC_BIBLIOGRAPHIC | NO_SUF_EQ | 13 | 13 |
| EXACT_ID | BOTH_SUF_DIFFBASE | 3 | 3 |
| EXACT_ID | BOTH_SUF_EQ | 17 | 16 |
| EXACT_ID | BOTH_SUF_SAMEBASE_DIFFNUM | 16 | 16 |
| EXACT_ID | NO_SUF_DIFF | 43 | 16 |
| EXACT_ID | NO_SUF_EQ | 34 | 16 |
| EXACT_ID | ONE_SUF | 7 | 7 |
| LLM_ADJUDICATED | BOTH_SUF_DIFFBASE | 4 | 4 |
| LLM_ADJUDICATED | NO_SUF_DIFF | 27 | 16 |
| LLM_ADJUDICATED | ONE_SUF | 25 | 16 |
| PROBABILISTIC | BOTH_SUF_DIFFBASE | 10 | 10 |
| PROBABILISTIC | NO_SUF_DIFF | 61 | 17 |
| PROBABILISTIC | ONE_SUF | 27 | 16 |
| total | | 289 | 168 |

By matchPath: DETERMINISTIC_BIBLIOGRAPHIC 15, EXACT_ID 74, LLM_ADJUDICATED 36, PROBABILISTIC 43.

Limits, stated plainly:

- The queue itself is stratified by quotas (`review-queue-report.json`), and this selection stratifies it again. Precision, recall and the confusion counts on these 168 pairs are stratum-weighted, not population rates. Do not read them as rates over all pairs.
- The rare label-based strata (the three EXACT_ID conflict strata, with 3, 4 and 4 EVALUATION items, and `ORCID_LABEL_DISAGREES`) cannot be seen from an item. They are covered only because the small cells are taken whole or nearly whole. Coverage of each of them is NOT guaranteed and was not checked.
- `suffix_dependent = 1` is set for EXACT_ID items in the cells BOTH_SUF_EQ and BOTH_SUF_SAMEBASE_DIFFNUM: 32 of the 168. This is a superset of the strata DBLP_PERSON_LABEL_EQUAL (suffixed) and DBLP_PERSON_LABEL_DIFFERENT_SUFFIX (the report shows 15 and 15 EVALUATION items in those strata, so a few flagged items are ORCID-based items whose names happen to be suffixed). Equal suffix-less DBLP labels (open decision 2, section 10 of `docs/entity-resolution.md`) cannot be told apart from ORCID items by name alone and are not flagged. Report suffix-dependent items separately.
- If you label pairs that depend on the suffix by relying on the suffix, those labels are not independent of rule 5. For the Phase 16 labels this applied: the labeller saw the DBLP suffix, so the 32 suffix_dependent rows are not independent evidence.

## How to label (independent-annotation path, NOT used for the Phase 16 labels)

The Phase 16 labels were not made this way (see the history above). The instructions below are kept as the way to finish if someone labels independently. Do not open `selection-manifest.csv` before you finish labelling: it names the sampling path.

Open `packet.csv` in a spreadsheet or editor, keep the columns and `item_id` unchanged, and write in `label` exactly `SAME`, `DIFFERENT` or `CANNOT_DETERMINE` (upper case). `CANNOT_DETERMINE` labels are kept but excluded from the metrics. Save as a new file, for example `packet-filled.csv`, in a location you do not commit by accident. Do not edit other columns.

## Commands to run afterwards (independent-annotation path, NOT what was run for Phase 16)

For the Phase 16 outcome see the report named above. The commands below are the generic shape for a new, independently filled sheet; they were not rerun for this update.

Run from the repository root. Check first that no other sbt JVM runs: `ps -axo pid,command | grep "[j]ava.*sbt"` (nothing printed).

1. Convert (the labelled-at time is yours to state, the tool does not read the clock):

```text
python3 -I modules/entity-resolution/review-queue/er-researcher-v1/labeling/csv_to_gold_labels.py \
  --csv <your filled csv> \
  --queue modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl \
  --out <dir>/gold-labels.jsonl --labelled-at 2026-11-24T10:00:00Z
```

It prints the count per label and the `pipelineRunId`. It refuses (exit 2, nothing written) on an unknown or duplicate itemId, a label outside the three values, a blank label, or a malformed time.

2. Produce `decisions.jsonl` over the same mentions as the queue (cohort 50000 plus the samples, per `review-queue-report.json`), same policy version. The Phase 5 launch line of the queue run is not recorded, so the adjudication mode is a choice: `stub-abstain` makes no model call and leaves the adjudication-band pairs UNRESOLVED. `replay` needs a cache that is not in the repository. This command shape is copied from section 12 and was NOT run by me:

```text
sbt --batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=datasets/scale-cohorts/dblp-2026-11-01/dblp-50000.jsonl.gz samples=datasets/samples adjudication=stub-abstain out=<dir>/er-researcher-v1 run=run-<uuid> decided=<ISO instant>"
```

3. Evaluate (usage from `EvalMain` header and section 11; `seed` and `tuning` make it recheck each item's split; values are the queue's `seed` and `tuningPercent`):

```text
sbt --batch "entityResolution/runMain scholarchain.entityresolution.eval.EvalMain items=modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl labels=<dir>/gold-labels.jsonl decisions=<dir>/er-researcher-v1/decisions.jsonl split=EVALUATION out=<dir>/eval seed=review-v1 tuning=30"
```

`EvalMain` writes `evaluation-report.json` and refuses with `EVALUATION REFUSED:` (exit 2) on the conditions in section 11. Report precision, recall, the confusion counts, `byDecisionPath` and by sampling path, the exact command and its output. The threshold grid is REPORT ONLY on EVALUATION: do not pick thresholds from it. Report the `suffix_dependent` items separately using `selection-manifest.csv` (join on `item_id`; the evaluator has no such column, so that join is a separate step).

## If fewer than 168 are labelled (independent-annotation path only; all 168 are labelled in `packet.filled.csv`)

- Do not fill blanks and do not ask an agent to label. Leave unlabelled rows blank.
- Run the converter with `--allow-partial`. It drops only blank rows, prints how many, and still refuses bad values and unknown ids. Nothing is invented.
- `EvalMain` then runs on the labelled subset. Report the labelled n, the dropped n, and that the subset is not the selected sample: the packet is in hash order, so the first k labelled rows are a neutral subset, but the stratum weights change. Report counts per matchPath of what was labelled.
- `meetsSpecMinimumOf200Labelled` will read false (200 on EVALUATION is the evaluator's threshold; the human approved 168). Say so; do not change the threshold.
- Per work order item 11c, group 1 is rerun only if labels are complete; otherwise it stays NOT RUN and the partial result is labelled exploratory.
- A pair you cannot judge is `CANNOT_DETERMINE`, not blank. Ambiguous cases may be raised to the human architect for a decision; no agent resolves them.
