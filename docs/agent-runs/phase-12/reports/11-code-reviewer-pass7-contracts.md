# Report 11: code-reviewer, pass 7 (consistency with application contracts)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 7 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
PASS: 7, consistency with application contracts
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md, pass 7. Base commit d2a5f8c, working tree untracked infra/ and scripts/.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. The reviewer has no Bash. No hook block happened. Every Grep pattern avoided the guarded words.
TEST RESULTS: none pasted. Not applicable to this read-only pass.
VALIDATION RESULTS: none pasted. STATE.md records that the orchestrator saw fmt and validate pass. I did not re-observe it.

FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)
- Terraform environment: infra/terraform/environments/course/{naming.tf, main.tf, variables.tf, outputs.tf, course.example.tfvars}
- Terraform modules: infra/terraform/modules/{dynamodb/main.tf, dynamodb/variables.tf, dynamodb/outputs.tf, vectors/main.tf, vectors/variables.tf, neptune/main.tf, neptune/outputs.tf, compute/main.tf, compute/variables.tf, workflow/main.tf, data-lake/main.tf, data-lake/variables.tf, data-lake/outputs.tf, identity/main.tf, identity/roles_ecs.tf, identity/roles_emr.tf, identity/secrets.tf}
- Terraform module parts read by Grep only: neptune/variables.tf, workflow/variables.tf. README.md: lines 110-189, plus Grep hits.
- Scripts: scripts/run-bounded-pipeline.sh (whole file) and scripts/deploy.sh lines 20-44 and 250-330. The other scripts were checked by Grep for names only.
- Application contracts: modules/core/.../config/ScholarChainConfig.scala (whole file), docs/storage.md lines 1-328, docs/embeddings.md lines 95-114 plus Grep hits, docs/services.md lines 240-269 plus Grep hits, docs/hadoop-jobs.md (Grep).
- Application code: modules/storage DynamoItems.scala, VectorMetadataCodec.scala, S3VectorsStore.scala, S3Layout.scala, Loaders.scala, NeptuneLoader.scala and EmbeddingIdentityRegistry.scala (relevant lines). modules/spark AnalyticsConfig.scala, GraphExport.scala and AnalyticsMain.scala. modules/hadoop JobMain.scala and Jobs.scala (Grep). modules/rag AuditStage.scala, WorkBuilder.scala and RuntimeConfig.scala (Grep). modules/services Main.scala, ServiceSettings.scala, ServiceComposition.scala and ResultStore.scala.
- Build and packaging: build.sbt (lines 1-40, 95-114, 530-575, Grep), project/dependency-ledger.properties, packaging/Dockerfile.
- Phase evidence: docs/agent-runs/phase-12/{STATE.md, carried-constraints.md}.

FINDINGS (ordered by severity)

F1. MAJOR. Runtime role grants S3 writes to a prefix the runtime never uses.
- Code: infra/terraform/modules/identity/roles_ecs.tf:100-106 grants `s3:PutObject` only on `<rag bucket>/audit/*`. Line 103 itself marks the prefix "ASSUMPTION".
- What the code writes (OBSERVED): ServiceComposition.scala:134 sets `auditBucket = config.storage.ragBucket`. The keys written there are:
  - `query-audit/v1/<queryId>.json` (rag AuditStage.scala:147-149)
  - `query-answer/v1/<queryId>.json` (services app/ResultStore.scala:117, 122)
  - `query-resolutions/v1/<queryId>.json` (ResultStore.scala:118, 123)
- Failing input: any answered query once the composition uses real S3. Example: PutObject `s3://scholarchain-course-rag-<suffix>/query-audit/v1/qry-<uuid>.json` gets AccessDenied.
- Impact: no audit record and no persisted answer. The auditable evidence path required by CLAUDE.md is lost and the query fails.
- Owner: infra-engineer. Fix: grant PutObject on exactly those three prefixes. If Phase 13 changes the layout, take the prefixes from the services and rag code.

F2. MAJOR. Loader role S3 write grants do not match the storage and embedding layouts.
- Code: roles_ecs.tf:208-214 grants `s3:PutObject` only on `<rag>/semantic-context/*`. The comment says "Embedding generation writes its outputs under the semantic-context prefix". That is false: rag WorkBuilder.scala:74, 78 writes embedding texts under `embedding-text/<index>/<hash>.txt`.
- Writes the loaders and embedding code perform (OBSERVED), none of them granted:
  - curated JSONL under `curated/v1/...` in the curated bucket (Loaders.scala:844; S3Layout.scala:137)
  - load reports under `reports/v1/load/...` in the curated bucket (S3Layout.scala:234, 45)
  - Neptune bulk CSV and its manifest under `graph/v1/opencypher/...` in the graph bucket (NeptuneLoader.scala:309, 331; S3Layout.scala:158, 173)
  - vector index specifications under `graph/v1/vector-index/bucket=<b>/<index>/index-spec.json` in the graph bucket (S3VectorsStore.scala:102, 347; S3Layout.scala:221)
  - embedding texts under `embedding-text/` (WorkBuilder.scala:74)
  - embedding identity objects under `embedding-identity/v1/<label>/...` (EmbeddingIdentityRegistry.scala:94). The bucket is chosen by the caller and is not wired yet (ASSUMED rag).
- Failing input: the first S07 curated load, `S3CuratedLoader` writing `curated/v1/...`, gets AccessDenied. So does the first `createIndex` spec write, which runs even when Terraform pre-created the index (S3VectorsStore.scala:84-102).
- Impact: S07, S08 and S09 cannot complete under the loader role.
- Owner: infra-engineer. Fix: add PutObject on exactly these prefixes and correct the comment.

F3. MAJOR (owner outside infra). The Spark manifest's curated bucket placeholder can never match a Terraform bucket.
- Spark: `LoadNames.bucket = "scholarchain-curated"` (modules/spark/.../AnalyticsConfig.scala:140), written into the S3 manifest (GraphExport.scala:343).
- Storage: the loader refuses a manifest whose `bucketName` differs from the curated bucket (Loaders.scala:709-713).
- Terraform: the bucket is `scholarchain-<env>-curated-<name_suffix>` (naming.tf:27-30). `name_suffix` is required (variables.tf:27-38), so no override can produce the placeholder. AnalyticsMain sets no LoadNames (AnalyticsMain.scala:41-67).
- Failing input: any cloud S3 curated load of a Spark export. It is refused "this manifest loads 'scholarchain-curated' and this adapter serves 'scholarchain-course-curated-<suffix>'".
- Impact: the bounded run cannot load curated outputs without a code change. STATE.md row a2 records this as open. The README only discusses the analytics-table half.
- Owner: spark-engineer (make LoadNames settable, or read it from core config). The README should name this blocker next to the analytics table.

F4. MAJOR (owner hadoop-engineer, infra dependency). The state machine runs a local-runner CLI as the EMR job.
- Terraform: the Hadoop step uses `MainClass = scholarchain.hadoop.runtime.JobMain` (workflow/main.tf:190-194; workflow/variables.tf:36-41).
- Code: JobMain builds `Jobs.localConf(tmp)` (JobMain.scala:163), which sets `mapreduce.framework.name=local` and `fs.defaultFS=file:///` (Jobs.scala:124-127). docs/hadoop-jobs.md:285 confirms that JobMain runs on the local runner, with no cluster or S3 run.
- Failing input: any `addStep.sync` stage. It would run as one JVM on the primary node, not as distributed MapReduce. Whether s3:// input and output even work is UNVERIFIED.
- Overwrite guard: `requireFresh` checks with java.nio `Paths.get(output.stripPrefix("file:"))` (JobMain.scala:93-96). For an `s3://...` root this never finds the S3 directory, so README:118 ("JobMain refuses to overwrite an output directory") does not hold for S3 outputs.
- Impact: the core nodes do no work, so the run cannot give scalability evidence, and the overwrite claim in the README is overstated.
- Owner: hadoop-engineer (a cluster entry point). infra-engineer should record the dependency and soften README:118.

F5. MINOR. The pipeline script's local-jar fallback looks in the wrong directory.
- Script: scripts/run-bounded-pipeline.sh:289-300 searches `${repo}/modules/hadoop/target` or `${repo}/modules/spark/target`.
- Build: build.sbt:106 sets `target := <root>/target/modules/<projectId>`, so the assemblies land under `target/modules/hadoop/...` and `target/modules/sparkAnalytics/...`.
- Failing input: a first run after `sbt packageJobs` with no jar in S3. The script exits 2 with "neither in S3 nor under modules/hadoop/target".
- Impact: it fails closed, but the documented path never works.
- Owner: infra-engineer. Fix: search `${repo}/target/modules/<projectId>`.
- The jar names themselves match build.sbt:226, 248 and 574.

F6. MINOR. The scripts use the reserved `SCHOLARCHAIN_` environment namespace.
- Scripts: names such as `SCHOLARCHAIN_AWS_REGION`, `SCHOLARCHAIN_TF_DIR`, `SCHOLARCHAIN_RUN_DIR`, `SCHOLARCHAIN_EMR_CORE_BASELINE`, `SCHOLARCHAIN_POLL_SECONDS`, `SCHOLARCHAIN_APPROVE_*`, `SCHOLARCHAIN_LOCAL_IMAGE` and `SCHOLARCHAIN_ENVIRONMENT` (run-bounded-pipeline.sh:56-62; deploy.sh:27-39; plan.sh, cleanup.sh, rollback.sh, smoke-test.sh, by Grep).
- Core loader: it rejects every unknown `SCHOLARCHAIN_*` variable as "unknown ScholarChain environment variable" (ScholarChainConfig.scala:345-349). docs/services.md:250 forbids that prefix for non-config names for exactly this reason.
- Failing input: `export SCHOLARCHAIN_AWS_REGION=us-east-2` in a shell, then a local services `Main` or any `loadFromProcess` in the same shell. Start-up is refused.
- Owner: infra-engineer. Fix: rename to a non-reserved prefix, for example `SC_OPS_*`.

F7. MINOR. The vector bucket design assumes Voyage is the baseline embedding model.
- Terraform: only the base vector bucket is created, at dimension 256 (vectors/main.tf:11-15, 21-46). IAM covers only that bucket (identity/main.tf:29-30).
- Storage: ModelVectorTargets.scala:35 sends only `baselineModelLabel` to the base bucket. Any other label goes to `<base>-<slug(label)>` (docs/embeddings.md:105-107). That bucket is not created and not granted.
- Failing input: a label slug containing '.', such as a `.v1-d...` style label. The Terraform grammar `^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$` (vectors/variables.tf:6) itself forbids the dot.
- The baseline label is chosen by the Phase 13 composition, which is not wired.
- Impact: if Voyage is not the baseline, its vectors go to a bucket that does not exist.
- Owner: rag-engineer and storage-engineer (decide and record "Voyage label = baseline"). infra-engineer should state the assumption in the README.
- The Phase 7 manifest's dimension 1024 is not a conflict. No production code reads the manifest dimension to build an index (Grep of `.dimension`). Indexes take `model.dimension` (ModelVectorTargets.scala:66).

F8. MINOR. The analytics table's default name does not match its only producer.
- Terraform: `scholarchain-course-analytics` (naming.tf:54).
- Spark: writes `scholarchain-analytics` (AnalyticsConfig.scala:138; GraphExport.scala:309).
- Storage: the loader refuses a mismatch (Loaders.scala:59-64).
- The override exists and is documented (variables.tf:191-198; naming.tf:35-53; README:309-313). The partition and sort keys `recordKey`/`windowId` match GraphExport.scala:310-311.
- Impact: the cloud serving load is refused unless `TF_VAR_analytics_table_name` is set.
- Owner: human decision (the name), then spark-engineer or storage-engineer (a settable name or a core key).

F9. MINOR. The name rule is not hard-enforced for the override path.
- naming.tf:10-11 says "A check block below enforces both". Terraform `check` assertions report warnings and do not fail plan or apply (my knowledge of Terraform, UNVERIFIED offline).
- Real enforcement comes from the `name_suffix` and `environment` validations (variables.tf:21-24, 34-37). `analytics_table_name` (variables.tf:191-198) has no validation.
- Failing input: `analytics_table_name = "scholarchain-analytics-123456789012"`. The plan passes with only a warning. The table is created, and storage then refuses the name at adapter construction (docs/storage.md 7.4, rule 4).
- Owner: infra-engineer. Fix: add a `validation` with the same regexes to `analytics_table_name`, and reword the comment.

F10. MINOR. Curated `logs/` expiry also deletes application rejected-record files.
- Terraform: data-lake/main.tf:217-232 expires everything under the curated `logs/` prefix after 30 days (variables.tf:95-101).
- Storage: the application's `logs/v1/run=<runId>/<name>` holds "Run logs and rejected-record files" (S3Layout.scala:36, 244).
- This contradicts main.tf:174, which says removing evidence is data destruction and a human decision.
- Impact: rejected-record evidence for a run is silently deleted 30 days later.
- Owner: infra-engineer. Fix: scope the rule to `logs/emr/`, or record that this is a human decision.

AREAS CHECKED WITH NO FINDING (OBSERVED)
- SCHOLARCHAIN_* environment names in main.tf:197-224, against `envName` (ScholarChainConfig.scala:239-246): all 20 derive correctly, including `S3_VECTORS_*` and `INDEXES_TOPIC_INSTITUTIONS`. No unknown `SCHOLARCHAIN_` name is injected. The Neptune endpoint is a host name with no scheme, which fits the Host grammar.
- Secret variable names: `SC_API_QUERY_TOKEN` matches ServiceSettings.scala:178. `ANTHROPIC_API_KEY` and `VOYAGE_API_KEY` are labeled ASSUMED.
- Port and bind: port 8080 (compute/variables.tf:123-129) matches `bindPort = 8080` (ServiceSettings.scala:183) and Main.scala:68-71. The loopback-only bind is documented as unreachable (compute/main.tf:14-19; outputs.tf:91). Container user 10001 and the entrypoint match packaging/Dockerfile:15, 18. The image tag matches build.sbt:555. The container name "services" matches in deploy.sh:305, 315.
- DynamoDB keys and TTL (dynamodb/main.tf:31-46) match DynamoItems.scala:62-63, 87, 95, 111-136. Five TTL tables, IDEMPOTENCY required, none on audit or serving tables.
- Vector indexes: the five index names, float32, cosine and the nine non-filterable keys match S3VectorsStore.scala:280-282, 318-323, 515, 527-528 and VectorMetadataCodec.scala:57-67.
- Name grammars: buckets and tables fit the core regexes (ScholarChainConfig.scala:325, 332). With the validated inputs there is no 12-digit token and no `amazonaws`. The longest bucket name is 44 characters or fewer.
- Release labels and jars: emr-7.13.0 and emr-spark-8.1.0 match ledger lines 24-26 and 189-194 and build.sbt:13, 15. Jar names match build.sbt:226 and 248. The Spark main class exists (AnalyticsMain.scala). The run-id grammar in the script (line 147) equals the core `Uuid4` (StableIds.scala:189, 209).
- Spark checkpoint path `analytics/v1/_state/` matches AnalyticsRun.scala:96.
- Runtime role table writes: query_session, query_job, idempotency, evidence_bundle and evidence_index match the stores the services compose.

UNVERIFIED POINTS
- Whether JobMain's local runner can read and write s3:// on an EMR primary node (F4).
- Terraform `check` block semantics as warning-only (F9). This is from knowledge, not observed.
- The S3 Vectors ARN format and the `kms:ViaService` host, which the code itself labels UNVERIFIED.
- Whether voyage-4-lite gives 256 dimensions (instructor text only).
- Which bucket and baseline label the Phase 13 composition will pass to the embedding registry and to ModelVectorTargets (F2, F7). Both are ASSUMED.
- No plan, apply or AWS call was observed. No sbt was run.

ASSUMPTIONS
- The Phase 13 composition keeps the services key layout seen today (ServiceComposition.scala:134).
- The loader ECS role is the identity that runs S07, S08 and S09. No loader task definition exists.

RISKS
- F1 and F2 would surface only at the first cloud run, which spends money against the USD 25 ceiling before failing.

VERDICT: REQUEST_CHANGES
F1 and F2 are major, infra-owned contract mismatches. F3 and F4 are major blockers owned by spark-engineer and hadoop-engineer and need routing.

MANUAL ACTION REQUIRED: the human decides the analytics table name (F8) and whether the Voyage label is the baseline model (F7).
BLOCKED-ON OWNER: none for this review. Route the fixes to infra-engineer (F1, F2, F5, F6, F9, F10), spark-engineer (F3), hadoop-engineer (F4), rag-engineer and storage-engineer (F7), and the human (F8).
BLOCKED-ON EVIDENCE: n/a
NEXT GATE: infra-engineer repair round, then a fresh code-reviewer re-review of F1, F2, F5, F6, F9 and F10.
