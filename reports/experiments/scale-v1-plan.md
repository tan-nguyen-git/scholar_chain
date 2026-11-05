# Scale experiment plan v1

Status: authentic inputs acquired and the five-work local integration smoke
passed; multi-size and distributed measurements remain pending.

## Input selection and observed dataset counts

The scale inputs are three nested cohorts derived from the first 25 MiB of the
pinned official DBLP release `2026-11-01` using a bounded HTTP Range retrieval.
The full 1,116,142,729-byte release was not downloaded. The source prefix is
26,214,400 bytes with SHA-256
`fdfcc5608b44a6138b1def1bd4dfcbd86fb0230dee8f3f7911957f8968cb126`. The
dataset engineer's extraction criteria, exact retrieval evidence, and derived
file checksums are recorded in
[`datasets/scale-cohorts/dblp-2026-11-01/README.md`](/Users/roserobot456/Projects/scholar_chain/datasets/scale-cohorts/dblp-2026-11-01/README.md)
and `checksums.sha256`.

| Cohort | Publications | Author occurrences | Raw publication pair occurrences | ORCID-bearing author occurrences | Distinct canonical authors | Distinct canonical edges |
|---:|---:|---:|---:|---:|---|---|
| 1k | 1,000 | 2,402 | 1,996 | 176 | Not measured | Not measured |
| 10k | 10,000 | 28,941 | 38,938 | 5,533 | Not measured | Not measured |
| 50k | 50,000 | 195,000 | 413,585 | 39,022 | Not measured | Not measured |

“Author occurrences” count byline positions, including repeat authors in
different works. Raw pair occurrences are the sum of `n*(n-1)/2` for each
publication. They are neither unique people nor distinct coauthor edges. These
cohorts are DBLP-only; the bounded OpenAlex/Crossref/ORCID enrichment is
limited to the separate five-publication linkage cohort. No scale-cohort person
identity or edge coverage is inferred from that sample.

## Passed local integration smoke

The authentic five-publication DBLP sample passed the full local S04 → S05 →
S06 path using the bounded OpenAlex, Crossref, and ORCID samples. The run
accepted 5 publications and 13 author mentions, resolved all 13 identities
(8 through stable OpenAlex author IDs and 5 through DBLP ORCID assertions),
emitted 5 complete publication teams, and produced 12 coauthor edges from
those resolved identities. ORCID profile work lists corroborated 3/5 selected
DOIs; 2 lacked that corroboration and remain recorded as missing evidence.
There were no rejected teams.

One observed local run recorded S04 Hadoop at 1,257 ms, S05 linkage at 122 ms,
and S06 Spark `local[2]` at 704 ms. These are tiny-sample local functional
timings, not distributed measurements. The exact integration assertions and
output hashes are recorded in
`docs/agent-runs/phase-03/command-output.md` (Section I). These 12 edges belong
only to the five-work enriched sample; they do not describe the larger,
unenriched DBLP-only cohorts below.

## Measurement design

The intended local comparison runs the same deterministic ingestion and graph
construction on 1k, 10k, and 50k cohorts, with identical code revision,
serialization, algorithms, and fixed local resources. The collected record
must include run start/end time, wall time by stage and end-to-end, input/output
bytes, publications accepted, author mentions, rejected records, unresolved
mentions, raw pair occurrences, distinct authors/edges only when identity
resolution supports them, throughput, executor/partition configuration,
shuffle bytes, available CPU/memory metrics, retries, and deterministic output
hashes. Keep raw results immutable and summarize only retained runs. The five-
publication sample remains a functional smoke test, not a scale point.

The S04, S05, and S06 implementations now exist and the five-work local
integration path passes. Multi-size measurements are still blocked under the
declared experiment rules: `docs/agents.md` section 8 lists no approved
scripts; `.claude/agents/experiment-engineer.md` requires a registered script
and a recorded commit whose `sbt check` passed. The current changes are
uncommitted. Hadoop JSONL cohort ingestion is implemented in
`modules/hadoop` and has a local test using authentic cohort JSONL, but it is
not a registered experiment runner. No 1k/10k/50k distributed runtimes or
canonical edge counts are claimed.

The graph component's separate Spark unit tests use `local[2]` and synthetic
test teams. They validate graph behavior only; the five-work integration smoke
uses authentic source records, but neither test type is a multi-size or
distributed scale measurement.

## Distributed run and AWS gate

No AWS resources were created or used. Any distributed run requires (a) a
passing `sbt check` on a recorded revision, (b) an approved and registered
execution script/environment, and (c) explicit human approval of a concrete
costed AWS configuration. The infra estimate proposes transient EMR on EC2
because this workload combines Hadoop MapReduce and Spark. It estimates $10
incremental spend for a four-hour maximum cluster lifetime, with a $24 budget
and alerts, conditional on verified previous project spend of at most $14.
Previously incurred account/project spend is not available from this workspace
and must be verified by the human before approval. Alerts can be delayed and do
not enforce a spending cap. The exact region, node shapes, runtime, itemized
costs, and cleanup terms belong in the approval request; this plan does not
authorize provisioning.

## Limits on conclusions

The professor clarified that a DBLP subset below one million edges is allowed
when actual publication, author, and edge counts are reported. The three
bounded sizes therefore replace the former million-edge expectation for this
experiment. Do not present raw pair occurrences as canonical graph edges.

Future local measurements on these subsets could show whether the
implementation's runtime changes across these input sizes on one machine. The
existing five-work smoke establishes only functional integration. Neither it
nor future local timing can demonstrate cluster distribution, full-corpus
performance, high-load behavior, or elasticity. If approved cluster runs
happen later, report their measured resource configuration and stage metrics;
do not extrapolate beyond the tested cohorts and cluster.
