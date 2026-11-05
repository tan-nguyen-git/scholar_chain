# domain-engineer, invocation 02 (Phase 3)

Work order: the saved invocation 01 work order (`domain-engineer-01-work-order.md`), plus resume instructions: treat the invocation 01 files as unreviewed drafts, recompute any known-answer vectors, fix the format failure, complete deliverables 1-9, run `core/test` and `sbt check`, and report which files came from invocation 01 and what changed in each (see `../repairs.md`, Interruption 1).

Orchestrator check after the report (2026-11-04):

```text
$ sbt -batch check > <scratchpad>/p3-after-domain-check.log 2>&1; echo "CHECK_EXIT=$?"
CHECK_EXIT=0
[info] Tests: succeeded 322, failed 0, canceled 0, ignored 0, pending 0
[info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run
$ git status --short --untracked-files=all   (excluding modules/core)
only pre-existing Phase 3 files; no file outside modules/core was created or changed by domain-engineer
$ find modules/core -type f | wc -l
41
$ ls modules/core/src/test/resources/golden/v1 | wc -l
22
```

Final report (verbatim):

```text
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 3, domain-engineer invocation 02 (stage S02), resuming after Interruption 1, 2026-11-04. I treated invocation 01's partial files as unreviewed drafts, then finished deliverables 1-9 of docs/agent-runs/phase-03/reports/domain-engineer-01-work-order.md: the module contract tests, the golden JSON files, the independently computed known-answer vectors, the config fixtures, and the fixes below.

FILES CREATED (all mine, invocation 02):
- Tests in /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/:
  - TestSupport.scala: table of 22 wire cases, golden-file loader, JSON edit helpers
  - WireFormatSpec.scala: golden files, round trips, canonical form, schema versions, strict decoding, missing provenance, per record
  - StableIdsSpec.scala: known-answer vectors, pair ordering, ORCID, malformed IDs, work-ID precedence
  - ValidationSpec.scala: confidence, time windows, pair order, ID mismatch, metric invariants, match decisions, claims and answers
  - RunIdsSpec.scala: uniqueness over 10,000 IDs, version 4 only (v1 and v7 refused), reproducibility key
  - ConfigSpec.scala: precedence, missing keys, configVersion, ranges, unknown keys, .env refusal, digest vector
- Golden files: /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/golden/v1/*.json, 22 files. One per record: Provenance, WorkRecord, AuthorMention, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, MatchDecision, GraphNode, GraphEdge, EvidenceItem-text, EvidenceItem-path, EvidenceBundle, QueryPlan, AnswerClaim, AnswerResponse, RunManifest. I reviewed each against the formulas before freezing it.
- Config fixtures, marked TEST FIXTURE ONLY with dummy values, in /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/config/: scholarchain-test.conf, scholarchain-partial.conf, scholarchain-unknown-key.conf
- A temporary probe, TmpProbe.scala, was created and then deleted. It is not in the tree.

FILES MODIFIED (all from invocation 01). Main sources are under /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/:
- json/Json.scala
  - DEFECT FIXED: uPickle's default Int/Long readers truncate fractions. I observed `"schemaVersion":1.5` decoding as 1. Added strict `given` codecs (`Codecs.strictInt`, `Codecs.strictLong`) that reject any fraction or exponent. They also read back the quoted form ujson writes for a Long above 2^53.
  - `DecodeError` is now `DecodeError(errors: ValidationErrors)`. Shape errors carry the JSON path and the code MISSING or MALFORMED_JSON. Before this change the message was just "$".
  - Rewrote the documentation of the wire conventions.
- validation/Validation.scala: added `ErrorCode.MalformedJson` ("MALFORMED_JSON"). Nothing else changed.
- model/Provenance.scala, model/Bibliographic.scala, model/Graph.scala, model/Runtime.scala
  - Added `@allowUnknownKeys(false)` to every wire case class. Before this, unknown keys were silently accepted (observed).
  - Added `import Codecs.given` so the strict integer codecs are used.
  - Record logic is unchanged.
- ids/StableIds.scala: `graphEdgeId` sorted before checking for nulls, which could throw a NullPointerException. It now checks for null and blank first, and checks for a null edge type.
- config/ScholarChainConfig.scala: `render` was `private[config]` and is now public and documented. Nothing else changed.
- Test fixtures, /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/Fixtures.scala (from invocation 01):
  - ResearcherB was an unexplained hash literal. It is now `scholarChainResearcherId("er-v1", "fixture:ada-example")`.
  - Graph-stage provenance now cites both DBLP records the edge spans.
- I kept the remaining draft logic after review. Its formulas agree with my independent Python implementation (see TEST RESULTS).

COMMANDS RUN (exit code taken with `$?` right after each sbt command):
- `sbt -batch "core/scalafmtAll" "core/Test/compile"`: EXIT=0. The draft compiled with no [warn] lines.
- `sbt -batch "core/Test/runMain scholarchain.core.TmpProbe"`, several runs: EXIT=0. This is where I observed the behaviour above:
  - `"schemaVersion":1.5` decoded as `Right(Provenance(1,...))` before the fix, and as `Left(...MalformedJson, expected a JSON integer (Int), got 1.5)` after.
  - An unknown key was accepted before the fix and gives `Unknown Key: zzz` after.
- `python3 -I .../scratchpad/vectors.py`: an independent hashlib implementation of every formula. Its vectors are pinned in the tests.
- Mutation check: I changed the coauthor-edge hash tag from v1 to v9, ran `sbt -batch "core/test"`, and got EXIT=1, "Tests: succeeded 315, failed 7". The failures were the vector test plus the CoauthorEdge and GraphEdge golden tests. I restored the file and confirmed it with `cmp`: IDENTICAL.
- `sbt -batch "core/test"`: CORE_TEST_EXIT=0
- `sbt -batch check`: CHECK_EXIT=0
- `sbt -batch "core/scalafmtCheckAll"`: FMT_EXIT=0

TEST RESULTS:
- core/test:
  [info] Suites: completed 5, aborted 0
  [info] Tests: succeeded 322, failed 0, canceled 0, ignored 0, pending 0
  [info] All tests passed.
- check:
  [info] Tests: succeeded 322, failed 0, canceled 0, ignored 0, pending 0
  [info] markTestRun: wrote /Users/roserobot456/Projects/scholar_chain/.claude/.last-test-run
  [success]
  The marker says utc=2026-11-04T21:34:03Z. Only core has tests, so the 322 are all core's.
- No [warn] lines appeared in the compile or test logs.

VALIDATION RESULTS:
- Every record except RunManifest carries Provenance, and so do the reference records Venue, Institution and Topic. RunManifest has none on purpose: it is the root that `Provenance.pipelineRunId` points to.
- For each of the 20 records with provenance, tests check that a removed, null or empty-sources provenance is rejected.
- Embedded value types carry no schemaVersion or provenance of their own: SourceRef, SnapshotRef, BridgeScore, QueryConstraints. They are validated as part of their parent record.

(a) Sample records, exactly as frozen. WorkRecord and AnswerResponse are shown in canonical compact form; the test asserts compact == ujson.write(golden). The golden files have the same content with 2-space indentation.
- CoauthorEdge.json:
{
  "edgeId": "cae:361e98bde75cd15164a6f3c669bbfa2198eff5c69e8f9a33fabfff62121e642c",
  "firstCollaborationYear": 2024,
  "jointPublicationCount": 2,
  "lastCollaborationYear": 2025,
  "policyVersion": "graph-v1",
  "provenance": {
    "codeVersion": "git-0123abc",
    "pipelineRunId": "run-1b4e28ba-2fa1-4d3b-a3f5-ef19b5a7633b",
    "schemaVersion": 1,
    "sources": [
      {"datasetId": "dblp", "datasetVersion": "2026-10-01", "recordId": "conf/example/CarberryE24", "source": "DBLP"},
      {"datasetId": "dblp", "datasetVersion": "2026-10-01", "recordId": "journals/example/CarberryE25", "source": "DBLP"}
    ],
    "transformationId": "spark.build-graph",
    "transformationVersion": "1.0.0"
  },
  "representativeWorkIds": ["dblp:conf/example/CarberryE24", "dblp:journals/example/CarberryE25"],
  "researcherA": "orcid:0000-0002-1825-0097",
  "researcherB": "scr:v1:b2e8e463e64e01efa219441f469328dfd439ebe60f8a0ff20d1a57c7953efc4b",
  "schemaVersion": 1,
  "supportingWorksRef": null,
  "windowEndYear": 2025,
  "windowStartYear": 2024
}
  (In the file each source object and each array item is on its own lines. sha256 of the file: 11e28d19...23db3.)
- WorkRecord.json and AnswerResponse.json: see modules/core/src/test/resources/golden/v1/ (the report quoted both in compact form with repeated provenance objects elided).

(b) Stable ID formulas. The hash construction used by every hashed ID:
- enc(s) = ASCII decimal UTF-8 byte length, then ":", then the UTF-8 bytes.
- H(tag, f1..fn) = lowercase hex SHA-256 of enc(tag) ++ enc(f1) ++ ... ++ enc(fn).
- A list field is enc(count) followed by enc(each item).
- An absent optional field is "".
- Integers are written as decimal.
- The length prefix makes the encoding injective, so no input needs escaping.

The formulas:
- Work ID: `dblp:<key>` | `doi:<lowercased DOI, resolver prefix stripped>` | `openalex:W<n>` | `arxiv:<id without version>`. Precedence is DBLP > DOI > OpenAlex > arXiv. A present but malformed identifier is an error, never skipped.
- Researcher ID: `orcid:<iD>` when an accepted ORCID passes ISO 7064 MOD 11-2. Otherwise `scr:v1:` + H("scholarchain/researcher/v1", identityPolicyVersion, clusterKey). The cluster key's derivation is entity-resolution policy.
- Author mention ID: `mnt:` + H("scholarchain/author-mention/v1", workId, position).
- Pair canonicalization: `CanonicalPair` (private constructor). a < b by unsigned UTF-8 byte order, which is code-point order and not UTF-16; a test pins the difference. Both must be valid researcher IDs. Self-pairs are rejected. `of(x, y)` gives the same pair for either argument order; `ordered(a, b)` rejects pairs that are out of order.
- Coauthor edge ID: `cae:` + H("scholarchain/coauthor-edge/v1", a, b, windowStartYear, windowEndYear, policyVersion).
- Graph edge ID: `ge:` + H("scholarchain/graph-edge/v1", edgeType.wire, from, to, policyVersion, list(sorted distinct supporting record IDs)). Endpoints are canonicalized only for undirected types (COAUTHORED_WITH).
- Chunk and profile IDs: `chk:` or `prf:` + H("scholarchain/chunk/v1" or "scholarchain/profile/v1", entityId, sourceVersion, documentType, ordinal or "", textHash).
- textHash = `sha256:` + SHA-256 of the UTF-8 text.
- Evidence ID: `ev:` + H("scholarchain/evidence/v1", anchorId, sourceVersion, evidenceType.wire, ordinal or "", contentHash).
- pathHash = `sha256:` + H("scholarchain/graph-path/v1", list(nodeIds)).
- Bundle ID: `evb:` + H("scholarchain/evidence-bundle/v1", queryId, fusionPolicyVersion, list(evidenceIds)).
- Claim ID: `clm:` + H("scholarchain/claim/v1", queryId, ordinal).
- Decision ID: `md:` + H("scholarchain/match-decision/v1", linkKind, sourceRecordId, targetId or "", policyVersion, runId). The timestamp is excluded; a test checks this.
- Snapshot ID: `snap:` + H("scholarchain/dataset-snapshot/v1", datasetId, datasetVersion).
- Run and query IDs: `run-` or `qry-` + a lowercase random UUIDv4. Versions 1 and 7 are refused, so there is no time component. Uniqueness comes from 122 random bits.
- RunManifest.reproducibilityKey = `sha256:` + H("scholarchain/run-manifest/v1", codeVersion, configDigest, snapshot count, each snapshot as (source, datasetId, datasetVersion) sorted, list(sorted distinct transformationIds)). The run ID is excluded, so two runs over the same inputs share a key.
- Every hashed ID has a shape validator; malformed IDs fail with MALFORMED_ID. A stored derived ID that differs from its recomputed value fails with ID_MISMATCH.

(c) Configuration
- Precedence, highest first:
  1. JVM system properties `scholarchain.<key>`
  2. Environment variables `SCHOLARCHAIN_<UPPER_SNAKE>`, for example SCHOLARCHAIN_STORAGE_RAW_BUCKET
  3. The HOCON file named by `SCHOLARCHAIN_CONFIG_FILE`. Its `${...}` substitutions resolve only against the injected environment map.
  4. Nothing else: there is no reference.conf and no built-in default.
- Rules:
  - All 40 keys are required, and missing keys are listed together.
  - Unknown keys, unknown SCHOLARCHAIN_* variables and unknown scholarchain.* properties are rejected.
  - A `.env*` file is refused without being read.
  - Ranges are checked: thresholds in [0,1], reject < llmBandMin <= llmBandMax <= accept, window start <= end, positive limits, port range, bucket, region and host shapes.
  - The env and properties are injected, so tests never touch the real process environment.
- Config schema: configVersion current = 1, supported = {1}.
- digest = `sha256:` over the sorted `key=value` lines. The test fixture's vector was computed in Python and pinned.

(d) Record schema versions: all 21 families have current = 1 and supported = {1}. The families are the 20 records plus RunManifest. Versions 0, 2, -1, 999 and non-integers are rejected on read, for every record and for its nested provenance.

(e) Metric definitions, in Scaladoc and in each `CollaborationMetric` definition string. All metrics are taken over works with a year in the closed window, using canonical researcher IDs.
- PUBLICATION_COUNT: distinct works.
- DISTINCT_COAUTHOR_COUNT: distinct other researchers sharing at least one work.
- TOTAL_COAUTHOR_OCCURRENCES: sum over the researcher's works of (teamSize - 1). A coauthor on k shared works counts k times.
- WEIGHTED_DEGREE: sum of jointPublicationCount over the researcher's COAUTHORED_WITH edges. It is never larger than total occurrences, and equal when no work is excluded.
- TEAM_SIZE: distinct canonical researchers on one work. Coauthors per paper = teamSize - 1.
- AVERAGE_COAUTHORS_PER_PAPER: total occurrences / publications, or 0 when there are none.
- MAXIMUM_COAUTHORS_ON_ONE_PAPER: max of (teamSize - 1).
- JOINT_PUBLICATION_COUNT: distinct works shared by a pair.
- BRIDGE_SCORE and CORENESS are also defined.
- Validated invariants:
  - ResearcherMetrics: max <= distinct <= total <= max * publications; average within 1e-9; weighted degree <= total; counts >= 0.
  - PublicationTeam: teamSize == researcherIds.size.
  - CoauthorEdge: jointPublicationCount >= 1; first <= last, both inside the window.
- A worked example is in the tests: works {A,B,C} and {A,B} give distinct = 2, total = 3, average = 1.5, max = 2.

(f) Downstream modules affected: hadoop, entityResolution, sparkAnalytics, storage, rag, services, plus crossModuleTests and datasetValidation, all of which depend on core. This is a NEW contract, additive with nothing pre-existing, so it is not a breaking change. Before this phase no Scala sources existed in core.

(g) Spec deviations:
- Field names differ from the spec sketch, as the spec allows:
  - MatchDecision uses `sourceRecordId` and an optional `targetId` (needed for UNRESOLVED abstention), and adds linkKind, method, competing candidates, rulesFired, model and prompt versions, and decidedAt.
  - EvidenceItem uses `anchorId`, `workIds` and `contentHash` instead of `workId`, `sourceUri` and `chunkId`.
  - ResearcherMetrics.bridgeScore is a `BridgeScore` with the algorithm name and version, not a bare Double.
  - AnswerClaim.verificationStatus is an enum.
- RunManifest has no Provenance (justified above).
- The config adds `graph` (window and policy version) and `bridge` (algorithm parameters) sections beyond the spec's example YAML. This follows the work order.

ASSUMPTIONS:
- The test identities and IDs are fictional or test-only:
  - ORCID 0000-0002-1825-0097 is ORCID's documented test identity. I used it as a fixture; I did not re-verify ORCID's publication of it this session.
  - 10.5555 is used as a test DOI prefix.
  - ISSN 0317-8471 was chosen for a valid check digit (verified by hand).
  - The DBLP keys under conf/example, the ROR-shaped 0abcdef12, and the OpenAlex IDs W1, W1234567, S1234567 and I1234567 are shape-only examples.
  - None of these is asserted to be a real record.
- Strict decoding (unknown keys rejected, integers strict) is the intended contract: any field change requires a new schema version.

RISKS:
- Hook defect (constitutional, owner factory-engineer). On every Write or Edit of a file in modules/core, `.claude/hooks/format-scala.sh` reports a blocking error. It runs `sbt scalafmtOnly <relative path>`, and every project resolves that path under its own base, for example ".../modules/hadoop/modules/core/src/...". The writes did succeed. I formatted with `sbt -batch core/scalafmtAll`, and `core/scalafmtCheckAll` exits 0. This is the UNVERIFIED invocation in docs/agents.md section 14.
- Guard false positive (owner factory-engineer). guard-dangerous.sh D8 blocked `cp` into modules/core/src/test/resources when the destination was a `$VARIABLE`. The same command with literal paths was allowed.
- Large Longs: ujson writes a Long with magnitude above 2^53 as a quoted string. The reader accepts exactly that form back, and a test covers it. Consumers that use other JSON tools must handle it.

MANUAL ACTION REQUIRED:
- code-reviewer (S13) to review modules/core.
- factory-engineer to look at the format-scala.sh path bug and the D8 false positive, through the orchestrator.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Per the prompt.md routing: dataset-engineer (S03), then test-engineer (S12, cross-module contract tests against these records and golden files), then the code-reviewer (S13) verdict on modules/core.
```

Archive note: the report's compact WorkRecord and AnswerResponse samples are not repeated here; the frozen golden files in `modules/core/src/test/resources/golden/v1/` are the authoritative copies.
