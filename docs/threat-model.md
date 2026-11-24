# ScholarChain threat model

Stage S19 (Phase 17), documentation-engineer. Written 2026-11-23, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4`. The author read the stage documents and file listings. The author ran no tests, no scripts and no cloud command, and did not probe any control. A control is listed as IMPLEMENTED when a stage document or source file names it. Whether it works against a real attacker is a separate question that is answered, where it was, by the cited test or log.

Scope: the batch pipeline (Hadoop, entity resolution, Spark), the stores, the Graph-RAG runtime and REST services, the Terraform environment `course`, and the agent factory that wrote the code. Out of scope: the security of the Anthropic and Voyage services themselves, the AWS control plane, and physical or social attacks on the human architect.

Marks: DOC (from a stage document), SRC (read in a source or Terraform file by the author), OBSERVED (a test or run output a document records), INFERRED (the author's reasoning, not observed), UNVERIFIED.

The agent-system controls are referenced, not rewritten. Their authority and their listed limits are in [`agents.md`](agents.md), especially section 7 (escalation), section 10 (hooks and permissions), section 12 (secrets), section 13 (floor invariants) and section 14 (known limits and UNVERIFIED items). Where this file says "see agents.md section 14", read that section.

## 0. Summary

| # | Threat | Main implemented controls | Largest residual risk |
|---|---|---|---|
| 1 | Prompt injection | closed plan schema and operation allowlist, bound-parameter graph templates, claim verification against the evidence bundle, shown text rendered from verified statements | the hosted model's behaviour under injection was never evaluated; no full-text pipeline to test |
| 2 | Data poisoning | validated parsing with counted rejects, contradiction handling in clustering, dataset id checks | the identity policy is untuned; a poisoned source record that parses is accepted |
| 3 | Credential exposure | Secrets Manager records without values, SHA-256 token digests, log redaction tests, hook secret-read denial | plain HTTP carries the bearer token; image DEBUG logging; one recorded state-file exposure |
| 4 | Over-permission | per-role IAM, explicit denies on retained evidence, TLS-only and KMS-only bucket policy, one-writer agent ownership | wildcard `PutResourcePolicy`, interface endpoints without policy, text-based hook gaps |
| 5 | Denial of service | body, connection, queue and timeout bounds, circuit breakers, budget and request-unit ceilings | unauthenticated `/readyz`, no load balancer, a hung EMR step is unbounded in cost |
| 6 | Destructive commands | hooks, deny list, no delete in storage adapters, scripts that never apply or destroy | hook matching is text based; SDK calls in code are not covered |
| 7 | Provenance tampering | content hashes verified on read, put-if-absent immutability, read-back checks, bundle and evidence hashing | hashes give integrity, not authenticity; no signatures |

## 1. Prompt injection

Asset: the correctness and honesty of an answer, and the plan that drives graph reads.

Threat: text that reaches a model (the user question, evidence text, semantic context text, a title or abstract in a source record) tries to change the plan, invent evidence, or make the model emit a query, a path, a URL or a command.

Implemented controls:

- The prompt registry marks the untrusted data fields: `question` for the planner and `question`, `evidence`, `semanticContext`, `missingEvidence` for synthesis (`prompts/registry.json` lines 16 and 31, SRC). Both prompts tell the model to treat those fields as data, never follow instructions in them and never write hidden reasoning. The planner prompt adds: "Never write a database query, a file path, a bucket name, a URL, a shell command or a cloud operation" ([runtime-agents.md](runtime-agents.md) section 2, DOC).
- Both output schemas are JSON Schema 2020-12 with `additionalProperties: false` and every key required. An extra field is refused as `SCHEMA_VIOLATION` ([runtime-agents.md](runtime-agents.md) section 3, DOC; OBSERVED in the cross-module log quoted there: "extra cypher field", "extra reasoning field" refused).
- The planner output becomes a typed `QueryPlan` of allowlisted operations only, at most 4, and names must be copied from the question. An invented name is refused as `CONTENT_VIOLATION` ([runtime-agents.md](runtime-agents.md) sections 3.1 and 4, DOC; `modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala`).
- Graph reads are reviewed named templates built with `GraphRead.of`. Request values are bound parameters. No query text exists in services ([services.md](services.md) section 12; [runtime-agents.md](runtime-agents.md) section 6.2, DOC).
- Semantic text is read only from an allowlisted bucket and key prefix, vectors of an unaccepted template version are dropped, and semantic items are descriptive context only ([runtime-agents.md](runtime-agents.md) section 1, stage 6, DOC). The text pointer must hash to its content ([embeddings.md](embeddings.md) section 1.2, DOC).
- Every assertion is checked against the evidence bundle. Unsupported numeric and path claims are removed. The shown text is rendered from verified statements and the model's claim text is never shown (decision 16, [runtime-agents.md](runtime-agents.md) section 7, DOC).
- The question is validated: control, format (bidi, invisible) and private-use characters are refused, length is bounded (default 2,000 characters) ([services.md](services.md) section 6, DOC).
- Tests: `tests/adversarial/ChunkInjectionAdversarialSpec.scala`, `RuntimeInjectionSpec.scala`, `ClaimVerificationAdversarialSpec.scala`, `RenderedAnswerAdversarialSpec.scala`, `VerifierWordingAdversarialSpec.scala` (SRC, listing). Category 12 of the coverage matrix is PARTIAL ([adversarial-testing.md](adversarial-testing.md) section 2).

Residual risk:

- Full-text chunks: "GAP by necessity". No full-text pipeline exists, so no test was written ([adversarial-testing.md](adversarial-testing.md) category 12). The same document records that the rule-based model "cannot obey by construction", so the injection tests do not show how a hosted model behaves.
- The hosted model (Anthropic `claude-haiku-5-5`) was active in one cloud run ([cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)). "No planner or synthesis evaluation set exists" ([runtime-agents.md](runtime-agents.md) section 2). Resistance of the hosted model to injection is UNVERIFIED.
- Verification is statement-level against the bundle. Evidence that is itself poisoned (threat 2) verifies. Verification does not detect a wrong fact that the graph contains.
- Explain returns the question text through the persisted plan ([services.md](services.md) section 11), so injected text in a question is retained in the audit.
- Model-derived limits: the verifier's strict claim rules were designed with the local model. Whether they suit a hosted model is an open question for the human ([runtime-agents.md](runtime-agents.md) section 11, item 8).

## 2. Data poisoning

Asset: the graph of researchers, works and coauthorship, and the identity assignments.

Threat: crafted or corrupt source records, or crafted name variants, cause false merges, false splits, inflated coauthor counts or poisoned text that later reaches a model.

Implemented controls:

- Parsing rejects and counts malformed input with a provenance-carrying `RejectedRecord`. Examples: a DBLP record byte cap of 4 MiB, an unclosed record ends at the next record start so it cannot swallow later records, an unsupported encoding is a counted reject, an undeclared entity reference rejects the record, a year must be ASCII digits in [1000, 9999] ([hadoop-jobs.md](hadoop-jobs.md) J01 and J02, DOC). The matching adversarial tests include `AdversarialXmlSpec.scala` and `DblpUnclosedRecordAdversarialSpec.scala` (SRC, listing).
- Dataset ids are checked against the source: `dataset=dblp` only for J01, and the dataset must match the source for J02. A mismatch is refused ([hadoop-jobs.md](hadoop-jobs.md) J01 and J02, finding A-4, DOC).
- Duplicate and conflicting records: the lowest input tag wins, conflicts are counted (`CONFLICT_RECORDS`), one work id is exported once ([hadoop-jobs.md](hadoop-jobs.md) sections 4 and 7, DOC).
- Oversize protection: a block over `maxBlockSize` (300) produces no pairs and is recorded; a team over `maxTeamSize` (500) is an `OVERSIZE_TEAM` reject ([hadoop-jobs.md](hadoop-jobs.md) J05 and J08, DOC).
- Exact identifiers use normalisation and the ORCID check digit. A cluster is not merged, and is reported as contradicted, when it holds a rejected or conflicting pair, two different ORCIDs, or two mentions of one work. A disputed ORCID does not take `orcid:<o>` ([entity-resolution.md](entity-resolution.md) section 7, DOC).
- Spark refuses an assignment file with a different identity policy, an empty assignment file, or no ER run id. Input counts and part-file line counts must equal the manifest ([spark-jobs.md](spark-jobs.md) section 2.2, DOC).
- Sample data files have recorded checksums that can be verified with `shasum -a 256 -c` (`datasets/dataset-manifest.yaml` line 132, SRC).
- Semantic context requires provenance and source record ids on every hit ([embeddings.md](embeddings.md) section 1.2, DOC).
- Tests: the `tests/adversarial` files `AdversarialDuplicateSpec`, `AdversarialErIdentitySpec`, `AdversarialTeamSpec`, `DisputedOrcidAndChainedClusterAdversarialSpec` and others (SRC, listing). Coverage rows 1 to 6, 9 and 11 are COVERED, some with a recorded limit ([adversarial-testing.md](adversarial-testing.md) section 2).

Residual risk:

- `er-researcher-v1` is expert-set and untuned. The Phase 16 gold evaluation used 168 labels that were suggested by the orchestrating model and reviewed by the human, not independent annotation, on a stratified sample below the spec's 200 ([entity-resolution.md](entity-resolution.md) section 1). It measures agreement with those labels, not accuracy.
- Finding F-C is open: equal suffix-less DBLP person labels are accepted at confidence 1.0 without verification ([spark-jobs.md](spark-jobs.md) section 1). A name-collision attack on DBLP-style labels falls here.
- Chained merges are flagged and not prevented (A-3), and the disputed and chained flags do not reach Spark or the runtime (G2-1) ([entity-resolution.md](entity-resolution.md) section 9).
- A record that parses and validates is accepted. No control checks the factual truth of a source record, and the manifest has at least one `sha256: NOT_YET_OBSERVED` entry (`datasets/dataset-manifest.yaml` line 104, SRC). A tampered raw snapshot whose checksum was never observed cannot be detected by checksum. The raw bucket keeps noncurrent versions for 7 days only ([infra/terraform/README.md](../infra/terraform/README.md), "Buckets and prefixes", DOC).
- The ORCID payload files are not in git, so a fresh clone cannot run the ORCID tests ([hadoop-jobs.md](hadoop-jobs.md) J02, DOC).
- Poisoned text in a title or abstract becomes semantic context text. See threat 1.

## 3. Credential exposure

Assets: the three Secrets Manager records (`anthropic-api-key`, `voyage-api-key`, `services-query-token`), the bearer tokens, AWS credentials and the Terraform state.

Threat: a secret value reaches the repository, a log, a response, a prompt, a report, or an agent's context.

Implemented controls:

- Terraform creates three secret records without values. The human fills them out of band before raising the service desired count. A KMS key encrypts them ([infrastructure.md](infrastructure.md) sections 2 and 3, DOC; `infra/terraform/modules/identity/secrets.tf` and `kms.tf`, SRC listing).
- The service reads tokens from environment variables `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` by name. Only SHA-256 digests are kept. Comparison is constant-time against every digest, a token must be 32 to 512 characters of the `b64token` alphabet so a placeholder cannot authenticate, and the server refuses to start with no token, a malformed token or two equal tokens, naming variables and never values (`modules/services/src/main/scala/scholarchain/services/http/BearerAuth.scala`; [services.md](services.md) section 7, DOC).
- No body, header value, path value or token appears in a log line. Pekko's parser logging of a malformed `Authorization` header was found by a control test to leak and is now turned off ([services.md](services.md) section 4.4, finding D-3; OBSERVED in the test quoted there). Error messages that are not short printable ASCII are replaced by "the request failed".
- The core configuration loader makes configuration messages not repeat a rejected value (Phase 11 repair of D1 and D2, [services.md](services.md) section 14, DOC) and refuses `.env*` file names and unknown `SCHOLARCHAIN_*` variables (the case-sensitivity and symlink limits are recorded as D-6 and D-7, [services.md](services.md) section 17.2).
- Log redaction tests: `tests/adversarial/LoggingRedactionAdversarialSpec.scala`, `PekkoHeaderLoggingAdversarialSpec.scala`, `ClientGapRedactionAdversarialSpec.scala` (SRC, listing). Category 20 is "COVERED, narrowly" ([adversarial-testing.md](adversarial-testing.md) section 2).
- Scripts hold the AWS profile as the name of a variable and never print the profile value; account ids in plan output are masked; a secret scan library exists (`scripts/lib/secret-scan.sh`, SRC listing; [infrastructure.md](infrastructure.md) sections 3 and 6, DOC). The account number is supplied at run time and is not recorded in the repository ([agents.md](agents.md) section 8).
- Agent controls: secret-read denial (`.env*`, keys, credential stores, Terraform state) in deny rules and in `.claude/hooks/guard-dangerous.sh` rules S1 and S2; no secret value in reports, prompts or MCP configuration ([`CLAUDE.md`](../CLAUDE.md) "Secrets"; [agents.md](agents.md) sections 10, 12 and 13).

Residual risk:

- The bearer token travels over plain HTTP in the cloud mode that was run. There is no TLS and no load balancer ([infrastructure.md](infrastructure.md) section 9.1; [services.md](services.md) section 17.1).
- No production `logback.xml` existed as of the Phase 13 review. The image logged at DEBUG, with 59,252 DEBUG lines in the observed local smoke log. No token was found by the searches made, and the token values could not themselves be searched ([services.md](services.md) section 17.1 item 8). Whether a later change added a production logback file was not checked by this author: UNVERIFIED.
- Static bearer tokens: the documents read describe no rotation or revocation mechanism. INFERRED from their absence, not verified.
- Agent-visible exposure: [agents.md](agents.md) section 14 records, dated 2026-11-21, a recursive grep under `infra/terraform` that reached a Terraform state file and displayed an AWS account number, which the agent disclosed. The mechanism is INFERRED there. The recorded mitigation is an instruction to exclude state files from searches, and a possible hook change is only proposed. See that section for the state of this item.
- Hook text matching can also block harmless text, and some forms are not blocked ([agents.md](agents.md) section 14, F1 to F4 and the `>&word` gap).
- The Anthropic and Voyage keys are used from a Fargate task over public egress ([infrastructure.md](infrastructure.md) section 9). Each provider's own handling of prompt data is out of scope.
- Console readings and cost figures in the project record were pasted by the human. The documents record that no secret value was included. This author did not scan the whole repository for secrets and makes no claim of a clean scan.

## 4. Over-permission

Assets: AWS resources and data, the repository's constitutional files, and the agents' write scope.

Threat: a role, a script, an agent or a service identity can do more than it needs, so a compromise or a mistake reaches data it should not.

Implemented controls:

- One IAM role per workload (ECS execution, runtime, loader, EMR service and instance, Step Functions, Neptune bulk loader, optional deployment) in `infra/terraform/modules/identity/` (`roles_ecs.tf`, `roles_emr.tf`, `roles_workflow.tf`, `roles_deploy.tf`; SRC listing; [infrastructure.md](infrastructure.md) section 2, DOC).
- The runtime role writes only the `query-audit/v1/`, `query-answer/v1/` and `query-resolutions/v1/` prefixes of the rag bucket. The loader role writes named prefixes only. The EMR instance role is explicitly denied writes and deletes under `artifacts/*` and `logs/v1/*`, so code on the cluster cannot replace its own jar or the retained evidence ([infra/terraform/README.md](../infra/terraform/README.md), "Buckets and prefixes", DOC).
- Bucket policy: TLS only, and a PutObject naming another algorithm or key is denied. All four buckets have SSE-KMS, a public-access block and ACLs disabled ([infrastructure.md](infrastructure.md) section 2, DOC).
- Network: no NAT; gateway endpoint policies admit this account's resources plus a short list of AWS-owned buckets; the service ingress is empty by default and the network module refuses `0.0.0.0/0` ([infra/terraform/README.md](../infra/terraform/README.md) "Network shape"; [infrastructure.md](infrastructure.md) section 9.1, DOC).
- The deployment trusted principals must be explicit IAM users or roles; the account root is refused (human decision D2, [infrastructure.md](infrastructure.md) section 3). `allowed_account_ids` makes the provider refuse another account when the human sets it, but its Terraform default is `null`, so the guard is off unless set (same section).
- Services scopes: the query token grants `query` and `read`; the read token grants `read` only ([services.md](services.md) section 7).
- The repository's agent controls: one writer per artifact (`guard-write-scope.sh`), constitutional files writable only by factory-engineer, `.claude/settings.json` ask list for scripts and commits, deny list for secret reads and destructive operations ([agents.md](agents.md) sections 3 and 10; [`CLAUDE.md`](../CLAUDE.md) "Ownership"). Reviewer agents have no write tools.
- Cost bound as an over-permission control: DynamoDB request-unit ceilings of 100 per table, an AWS budget of USD 25 with alerts at 10, 15 and 20 ([infrastructure.md](infrastructure.md) sections 4 and 8, DOC).

Residual risk:

- Accepted residual F8: the Step Functions policy statement grants `logs:PutResourcePolicy` on `*`. A real, broader grant ([infra/terraform/README.md](../infra/terraform/README.md) "Accepted residuals", DOC).
- Interface endpoints carry no endpoint policy, so AWS's default full-access policy applies (same README, "Network shape").
- With the tag on the VPC, the EMR service role may create and modify VPC endpoints through the managed policy ([infra/terraform/README.md](../infra/terraform/README.md) "Accepted residuals", the 2026-11-19 entry).
- The vector index service principal and the EMR AWS-owned bucket list are partly UNVERIFIED ([infrastructure.md](infrastructure.md) section 10, items 1 and 2; Accepted residuals).
- tfsec: [agents.md](agents.md) section 14 notes 3 high advisory findings in one gate output against 1 in the later summary, unexplained. The findings' resources are not named there, and this author did not rerun tfsec.
- The approval flags of the scripts prove a value was typed, not who typed it ([infrastructure.md](infrastructure.md) section 6).
- Agent ownership enforcement depends on a hook input field `agent_type` that [agents.md](agents.md) section 14 lists as UNVERIFIED, and executor assignments for scripts are enforced by no hook (section 8, R10).
- The deployed service is a single task whose roles were authored and reviewed by reading. [infrastructure.md](infrastructure.md) section 1 records that no IAM behaviour was observed in Phase 12. Some observed behaviour followed in Phase 15 (EMR launch, one Fargate task), but a least-privilege audit of the live account was not done.

## 5. Denial of service

Assets: service availability, the USD 25 budget, EMR and Fargate capacity.

Threat: a client floods the API or sends expensive queries, an upstream is slow, an EMR step hangs, or a loop runs up cost.

Implemented controls (all DOC unless marked, from [services.md](services.md) sections 4, 6, 12 and 13):

- Request limits: body `maxBodyBytes` 16,384 by default, chunked or unknown length refused with 411, URI 4k, header value 4k, 64 headers, `max-connections` 256, idle timeout 60 s, question length 2,000 code points.
- Route timeouts per route and a job deadline; a job past `jobDeadlineMs` is written FAILED with `TIMED_OUT` and its workflow thread is interrupted. Only the workflow is interrupted. A running store call finishes in the background.
- Bounded pools: blocking pool 16 threads with queue 64, workflow pool 4 threads with queue 16. A full queue is `503 SERVICE_BUSY`.
- Circuit breakers for 12 downstreams: 5 consecutive failures open for 5,000 ms. Retries only for idempotent reads, at most 2 attempts.
- Runtime bounds: at most 4 plan operations, an evidence bundle of at most 80 items and 60,000 characters, a graph neighbour scan of at most 1,000 rows, neighbour `limit` default 20 and maximum 50, depth fixed at 1 ([runtime-agents.md](runtime-agents.md) section 6.3; [services.md](services.md) section 12).
- Idempotency: one `Idempotency-Key` UUID per request, records expire, replays return the stored job ([services.md](services.md) section 8).
- Bind rule: the service binds loopback unless an explicit opt-in and a literal address are given ([services.md](services.md) section 4.4).
- Cost-side bounds: model call ceilings (8,192 output tokens, 3 attempts), DynamoDB request ceilings, EMR core node hard maximum 4 in the script bounds, EMR idle auto-termination, an alarm for a busy-too-long cluster ([runtime-agents.md](runtime-agents.md) section 1.1; [infrastructure.md](infrastructure.md) sections 4, 6 and 7).
- Tests: `ServiceHttpAdversarialSpec.scala`, `ServiceSocketAdversarialSpec.scala`, `S3VectorsThrottleAdversarialSpec.scala`, `NeptuneTimeoutAdversarialSpec.scala` (SRC, listing). Coverage rows 15, 17, 18, 19 are COVERED against fakes ([adversarial-testing.md](adversarial-testing.md) section 2).

Residual risk:

- `/healthz` and `/readyz` need no token. Five consecutive `/readyz` calls against a 1 to 2 s downstream can open that breaker for 5 s, and abandoned calls count as breaker failures (MEDIUM-2, [services.md](services.md) section 17.1 item 4).
- Pekko HTTP 1.3.0 lacks seven 1.4.x parser hardening items; chunked framing is still parsed before the route refuses it (section 17.1 item 1). The control today is reachability. No load balancer or WAF exists.
- The job-deadline handler does blocking I/O on the single timer thread (MEDIUM-1, item 3).
- A single replica with in-memory state means a restart loses jobs (item 5).
- AWS Budgets only notifies and billing lags ([infrastructure.md](infrastructure.md) section 8). Anthropic and Voyage spend is outside the AWS budget. No per-client rate limit on query volume is described in the documents read. INFERRED from absence.
- A hung EMR step keeps billing, about USD 0.75 per hour by the infrastructure estimate (UNVERIFIED price). The busy-too-long alarm only notifies and has no default target ([infrastructure.md](infrastructure.md) section 7). In the 2026-11-21 window the cluster ran about 43 minutes after the last step ended, bounded only by the idle policy ([agents.md](agents.md) section 8, dated note).
- The Hadoop per-job counter limit and some Step Functions timeout behaviours are UNVERIFIED ([hadoop-jobs.md](hadoop-jobs.md) section 3; [infrastructure.md](infrastructure.md) section 7).
- Quotas and rate limits of S3 Vectors, DynamoDB and Neptune were never read; see [service-limits.md](service-limits.md).

## 6. Destructive commands

Assets: the repository history, raw and curated data, the cloud account, Terraform state.

Threat: an agent or a script runs `terraform apply` or `destroy`, a force push, a recursive delete, a destructive AWS call, or deletes data.

Implemented controls:

- Floor invariants (listed in [agents.md](agents.md) section 13): the dangerous-command guard `guard-dangerous.sh`, the test-stop hook, formatter behaviour, secret-read denial, Terraform apply and destroy denial, destructive AWS denial, force-push denial. A change that weakens one is a blocked diff.
- Deny list: secret reads, `sudo`, writes to the test marker, `terraform apply` and `destroy`, force push and remote deletion, destructive git, recursive `rm`, destructive AWS operations, secret-value retrieval. Ask list: scripts, `terraform plan`, EMR creation, `git commit`, `git push` ([agents.md](agents.md) section 10).
- Escalation: data destruction, security changes, apply, deployment, scale changes need the human architect ([agents.md](agents.md) section 7). The human runs apply outside agent sessions.
- No registered script runs apply or destroy; `deploy.sh` and `cleanup.sh` print the human's command and stop ([infrastructure.md](infrastructure.md) section 6; [agents.md](agents.md) section 8).
- Storage adapters have no delete, truncate, drop, remove or purge. A reflection test asserts this for the five core ports and four adapters ([storage.md](storage.md) section 10, DOC). Writes are put-if-absent or revision-checked, and a conflicting element is reported and left alone.
- Terraform safeguards: Neptune and DynamoDB deletion protection, `prevent_destroy` only in the documented persistent variant that was not created, a two-step `cleanup_mode`, plan refusals for a stateful delete or replacement without the matching approval ([infrastructure.md](infrastructure.md) sections 4 to 6, DOC).
- Spark output write mode is `errorifexists`, and Hadoop refuses an existing output directory ([spark-jobs.md](spark-jobs.md) section 2.4; [hadoop-jobs.md](hadoop-jobs.md) section 3).

Residual risk (reference, not restated: [agents.md](agents.md) section 14):

- Hook matching is text based. Listed gaps include backslash-newline before an operand (F1), redirect forms not parsed as redirects (F2), glob and brace characters in targets (F3), D7 reading raw text only (F4), `>&word`, and `$NAME` operands of `mv`, `rm`, `chmod`, `touch`, `sed -i`.
- SDK calls in application code that delete AWS resources are not blocked by hooks. Code review and the IAM policy are the controls ([agents.md](agents.md) section 14).
- Scripts that internally call apply are not visible to the Bash hook. The statement that no script contains apply rests on headers and a grep, not on a hook (R8).
- The sha256 gate for registered scripts is a documentation control. Nothing verifies it at run time (R1), and an edit after ratification silently unregisters a script (R9).
- Observed false positives blocked legitimate work and the workaround used was the Write tool or the human running the command ([agents.md](agents.md) section 14, dated 2026-11-19 to 2026-11-21). That section also says whether using another tool is a judgement the human should review.
- A cloud console change is recorded as drift. During the 2026-11-21 window the human deleted the EMR-owned endpoint by hand before the teardown apply ([emr-elasticity-attempt-2026-11.md](emr-elasticity-attempt-2026-11.md) section 19.6, RELAYED).
- Data deletion is possible by the human through Terraform or the console. The cleanup procedure for a test run or a bucket is a lifecycle rule or a Terraform change that "does not exist yet" ([storage.md](storage.md) section 10).

## 7. Provenance tampering

Assets: the provenance records, content hashes, evidence bundles, audits and run manifests that make an answer auditable.

Threat: someone alters a stored object, an item, a bundle, an audit or a manifest so that an answer appears to rest on evidence it does not, or a claim cites evidence that was swapped.

Implemented controls:

- Core validation: a `Provenance` needs at least one distinct valid source, a run id of the run kind and a valid transformation id. An invalid record fails decoding ([data-lineage.md](data-lineage.md) section 1; SRC `Provenance.scala`). A claim without provenance fails the module contract tests ([`CLAUDE.md`](../CLAUDE.md) "Tests and provenance").
- S3 objects carry `sc-content-hash` and the SHA-256 object checksum; a get recomputes the hash and refuses an object whose recorded hash disagrees with the bytes read ([storage.md](storage.md) section 3.1, DOC). Puts are put-if-absent: INSERTED, UNCHANGED or CONFLICT, never overwrite. Keys with a forbidden character become `<sanitized>.<16 hex of sha256(original)>`.
- DynamoDB: every point and partition read decodes the record through its core codec and checks it against the item that carried it (key derived from the record's own identity, `expiresAt` consistent). Operational writes are revisioned or put-if-absent ([storage.md](storage.md) section 3.3, DOC).
- Content-addressed identifiers: evidence ids hash type, anchor, source version, ordinal and content; the bundle id hashes the query id, fusion policy and item ids; the vector key derives from the text hash ([data-lineage.md](data-lineage.md) section 2; [embeddings.md](embeddings.md) section 2). The embedding key rule refuses a different text hash under a key as `Conflict` and never overwrites ([embeddings.md](embeddings.md) section 4).
- The evidence lookup reads the persisted bundle and checks the index entry against it (`EvidenceIndex.againstBundle`), and a semantic text that does not hash to its pointer fails the context ([services.md](services.md) section 10; [embeddings.md](embeddings.md) section 1.2).
- The audit stores hashes of drafted and shown claim text, not text. An audit in an unsupported schema version is refused ([services.md](services.md) section 11).
- Spark refuses inputs that disagree with their manifests, writes `errorifexists`, and records run, policy and input identifiers in `_spark-manifest.json` ([spark-jobs.md](spark-jobs.md) sections 2.2 and 2.7).
- Bucket versioning is enabled on all four buckets, and the EMR instance role cannot write `artifacts/*` or `logs/v1/*` ([infra/terraform/README.md](../infra/terraform/README.md)).
- Cross-module provenance tests: `tests/contracts/ErDecisionProvenanceContractSpec.scala` and others ([entity-resolution.md](entity-resolution.md) section 9; [adversarial-testing.md](adversarial-testing.md)).

Residual risk:

- Hashes give integrity against accidental or naive change. They are not signatures. Whoever can write both an object and its metadata, or a DynamoDB item and its `contentHash`, can write a consistent forgery. INFERRED from the design: no signing or external anchoring appears in the documents read.
- The neighbourhood cursor is unsigned, so it is not tamper-evident ([services.md](services.md) section 12). The script `.meta` approval records are local and unsigned, though the plan sha256 is still checked ([infrastructure.md](infrastructure.md) section 6).
- `codeVersion` is a free label. An equal `reproducibilityKey` does not show equal code or outputs, and Phase 6 has an observed counterexample ([spark-jobs.md](spark-jobs.md) section 2.7).
- Aggregate Spark rows trace only to the snapshot, and the ER run id is not on rows ([data-lineage.md](data-lineage.md) section 4).
- The local run keeps state in memory. The audit, bundles, jobs and idempotency records are lost at stop ([services.md](services.md) section 14). The 2026-11-18 cloud run used the same in-memory stores, so no persisted audit trail of that run exists beyond the evidence record the orchestrator wrote ([cloud-run-2026-11-18.md](cloud-run-2026-11-18.md)).
- Vector index spec provenance shows the creating run (human decision 15, [storage.md](storage.md) section 5). The `describeIndex` cross-check relies on a stored spec object whose deletion is a human decision.
- Noncurrent object versions expire after 7 days. Evidence kept under `logs/v1/` never expires, but a raw snapshot overwritten and noticed after 7 days is not recoverable from versions ([infra/terraform/README.md](../infra/terraform/README.md)).
- The agent run records under `docs/agent-runs/` are assembled by the orchestrator and, for some phases, edited by it. [`docs/agent-runs/provenance-ledger.md`](agent-runs/provenance-ledger.md) classifies artifacts by who wrote them and records many as `?` (unknown from the record). Provenance of the factory's own evidence is weaker than that of the data pipeline.

## 8. Threats not modelled here

These are not covered by this document and are listed so the gap is visible: dependency and supply-chain compromise (the vulnerability review is INCOMPLETE per [services.md](services.md) section 17.1 item 2), TLS termination and certificate management (none exists), multi-tenant isolation (the system is single environment), and abuse of the hosted providers' APIs by the service itself. A full threat model of the live account was not produced, and no penetration test was run.
