# DBLP 1k benchmark label derivation (review finding F10)

These two scripts are the stand-alone derivation behind the labels in `../v1/dblp-1k.json`
(see its `derivationRules`). The committed files in this directory are the reference: the labels
are re-derivable by running them on the inputs below and reading their output. They were first
written and run on 2026-11-11 in a session scratchpad that no longer exists, so the committed
copies cannot be compared with those originals, and no recorded run replays the committed copies
against the labels. No label was changed when the scripts were committed. They are test material
only: nothing runs them during `sbt check`.

They read the UPSTREAM inputs of Spark run `run-8d1e2f3a-0301-4000-8000-000000000301`, never the
Spark parquet that the runtime under test reads. Both inputs are git-ignored local run outputs:

- the Hadoop export `work` table (JSONL, gzip, `part-*.jsonl.gz`), Hadoop run
  `run-6a1b2c3d-0002-4000-8000-000000000002`:
  `modules/hadoop/target/phase6-runs/dblp-1000/hadoop/v1/export/dataset=dblp/snapshot=2026-11-01/run=run-6a1b2c3d-0002-4000-8000-000000000002/export/v1/work`
  (fields read: `workId`, `year`, `authors[].mentionId`, `authors[].rawName`);
- the entity-resolution cluster assignments (JSONL):
  `modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl`
  (fields read: `mentionId`, `researcherId`).

Run from the repository root, with the Python standard library only:

```
python3 -I tests/resources/benchmark/derive/derive.py "<work dir above>" modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl
python3 -I tests/resources/benchmark/derive/names.py "<work dir above>" modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1/cluster-assignments.jsonl
```

`derive.py` prints, per window (yearly-2014, range-2015-2018, yearly-2010): researchers with a
work, coauthor pairs, the top distinct-coauthor counts, the largest team sizes, the heaviest
pairs, the connected components, and unique shortest paths from the top-breadth researcher; and
the namesake checks. `names.py` prints the directory candidates of a few name terms under the
documented `name-token-dice-v1` rule (floor 0.75). A question's `derivation` text is read off this
output by hand.
