# Report 03: code-reviewer, PASS F (ownership, secrets, documentation, cost)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are review PASS F." (brief: `../briefs/03-code-reviewer-passes-A-F.md`). Received 2026-11-11 (UTC timestamp not recorded). The harness prefixed the report with a notice that the text matched an instruction-shaped pattern ("settings-json"); finding F-1 concerns a permission file and asks the human to decide, it is not an instruction to the orchestrator and was not acted on. The orchestrator's own check of F-1 is in `../STATE.md`.

---

PASS F

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11 step b (S13), brief docs/agent-runs/phase-11/briefs/03-code-reviewer-passes-A-F.md, COMMON TEXT plus the Pass F scope only (items 3, 4, 11, 12: ownership, secrets, documentation claims, cost and cleanup).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash, so every finding comes from reading the files with Read, Grep and Glob. I ran no test and no probe.
TEST RESULTS: none were pasted into this work order. STATE.md line 61 records "Tests: succeeded 688, failed 5", EXIT=1, and the orchestrator observed it. I did not verify this.
VALIDATION RESULTS: none were pasted.

FILES READ
CLAUDE.md, docs/agents.md, docs/agent-runs/phase-11/{prompt.md §1-6, STATE.md, human-decision.md, briefs/03}, docs/agent-runs/tool-versions.md, .claude/settings.json, .claude/settings.local.json, .claude/hooks/guard-write-scope.sh (whole file), .claude/hooks/guard-dangerous.sh (rule headers and D8 lines 169-268), .claude/hooks/validate-agent-files.sh (fence lines), the frontmatter and "Owns" section of all 18 .claude/agents/*.md files, .mcp.json, .gitignore, README.md (whole file), docs/services.md §4.3-4.4 and §16-17 lines, modules/services/.../{HttpServer.scala, ServiceSettings.scala, Main.scala lines 115/163}, modules/core/.../validation/Validation.scala:155, packaging/Dockerfile, the build.sbt alias and docker lines, experiments/manifests/scale-v1.yaml (cost lines), and phase-01/reports/factory-engineer-01.md:2889-2894.
Secret-shaped scans with Grep over the repository, excluding target/: AWS key ids, GitHub PATs, PEM private-key headers, Slack, sk- and AIza tokens, password, token and authorization literals, and ARNs with 12-digit accounts.

ASSUMPTIONS
- The git status snapshot at session start is the current tree. It lists no modified tracked file under .claude/, CLAUDE.md or docs/agents.md, so I take the hooks and settings.json to be identical to HEAD 5a6f4cc. I did not diff them.
- .claude/settings.local.json is gitignored (.gitignore:19), so it is not part of any commit. It is still in force for the session.

RISKS
- Pass F did not trace every docs/*.md claim. I sampled docs/services.md §4.3-4.4 and the root README. Passes A-D own the module-specific docs.
- Carried conditions, stated and not hidden: er-researcher-v1 is untuned and unvalidated, so identity confidence is UNCALIBRATED. Every runtime test uses fakes, local in-memory clients and the rule-based local model. Nothing ran against real AWS.

FINDINGS (by severity; every one found by reading)

F-1 | MAJOR (blocking: permission loosening that weakens protection of floor-invariant artifacts) | .claude/settings.local.json:5-7, against docs/agents.md:214-217
- Observed: settings.local.json allows four entries: `"Bash(git add *)"`, `"Bash(git apply *)"`, `"Bash(python3 -I -)"` and a `grep -nE ...AKIA...` entry. docs/agents.md §10 (line 214) says its contents "are recorded here and are unchanged (human decision, Phase 8, 2026-11-10)" and records only `Bash(git add *)`. The same section says "No agent receives an autonomy mode, bypass, or auto-approval", and §7 classes "permission or hook loosening" as a human-decided security change.
- Observed: guard-write-scope.sh is registered only on Write|Edit|MultiEdit (settings.json:138). D8's write verbs are cp, install, redirects, tee, sed -i, perl -i, mv, rm, chmod and touch (guard-dangerous.sh:175-181). `git apply` and python are not among them. D7 reads only the raw command text (docs/agents.md §14 F4).
- Concrete failing input (inferred, not executed): any agent runs `git apply /tmp/p.patch`, where the patch edits .claude/hooks/verify-tests-ran.sh or guard-dangerous.sh, or creates .claude/.last-test-run. The allow rule auto-approves it. No hook blocks it, because the patch path is not constitutional text and the marker name is not in the command. Before these entries, the human ask prompt was the remaining control on this path.
- Impact: the test-stop hook and the dangerous-command guard (both floor invariants) and the constitutional files can be changed, or the marker forged, without a human prompt. The constitutional record in §10 is also false.
- UNVERIFIED: whether `Bash(python3 -I -)` (no wildcard) matches a heredoc-fed command exactly. If it does, python file writes are auto-approved the same way.
- Provenance of the entries is unknown. phase-11/human-decision.md:17 mentions the orchestrator's "sed -i and Python edits of its own run records" in Phase 10, which is consistent with prompts that were approved and remembered. That is an inference.
- Owner: factory-engineer, through a constitutional diff that either removes the `git apply` and `python3` entries or records and justifies them in §10. The human decides (§7, security change).

F-2 | LOW | README.md:99, 108, 161, 306, 323, 362
- The README says the 2026-11-11 evidence files, evidence-audit.md and phase-11/prompt.md are "untracked" or "not committed". It also says "Tool and client version record ... Not written as a file" (line 108) and that Phase 11 has "Only prompt.md and human-decision.md" (line 323).
- Observed: the session git status lists as untracked only phase-11/STATE.md, briefs/01-03, reports/01-02, tool-versions.md and the 7 new specs. So evidence-audit.md, the spec-named index files, phase-11/prompt.md and human-decision.md are committed in 5a6f4cc, and docs/agent-runs/tool-versions.md now exists.
- Impact: a grader reading the README gets a false picture of the evidence state.
- Owner: documentation-engineer (update at the Phase 11 close or in Phase 17).

F-3 | LOW | README.md:160, 218
- The reproduction steps check out `f55d39d` (`git checkout f55d39d`, `git checkout -b replay-check f55d39d`). That commit predates 5a6f4cc, which added the README itself and the spec-named evidence files, so a reader who follows the steps loses the instructions and the evidence map they are following.
- Owner: documentation-engineer. Point the steps at the commit that contains the README, or at the final tag in Phase 17.

F-4 | LOW | README.md:398 (and docs/agents.md §12)
- The README says "No secret value appears in the repository, logs, ...". Observed: Validation.scala:155 `s"is not a valid $what: '$value'"`, Main.scala:115 `.map(e => s"configuration: ${e.message}")`, and Main.scala:163 `System.err.println(s"scholarchain-services: not started: $why")`.
- Concrete input: a malformed endpoint with user information in a SCHOLARCHAIN_* variable is echoed to stderr. While D1 and D2 are open, the "logs" part of the claim is unsupported.
- This is no new defect. It is the documentation consequence of the known D1 and D2.
- Owner: documentation-engineer, after domain-engineer and service-engineer fix D1 and D2.

F-5 | LOW | README.md:172
- The README says "Only infra-engineer uses MCP tools". Observed: settings.local.json:10-15 enables all four MCP servers for the session, and the main session (orchestrator) has no frontmatter tool fence. Only subagents are fenced: the 17 non-infra agents list no mcp tool. The statement describes intent, not enforcement.
- Owner: documentation-engineer (reword it), or factory-engineer if enforcement is wanted.

F-6 | LOW | docs/agent-runs/phase-11/STATE.md:4 and :60
- The header reads "step 0 in progress, no decision asked yet, nothing implemented", and the step-table row 0 reads "coverage matrix pending". The same file's lines 33-62 record the coverage matrix as done, nine human decisions, and step a DONE.
- Impact: the evidence ledger contradicts itself.
- Owner: the orchestrator, which assembles STATE.md under the human-owned docs/agent-runs/**.

F-7 | LOW | docs/agent-runs/tool-versions.md:11, against README.md:119
- tool-versions.md records `sbt --version` → 2.0.10 (runner) as observed. The README says the author did not run `sbt --version` "because no second sbt JVM may start".
- The records disagree on whether that command is safe to run. STATE.md:8 records that no sbt JVM was running beforehand, so I see no rule breach.
- Owner: documentation-engineer, to align the README with the record.

F-8 | LOW | .gitignore:30-36
- The ignore list has *.tfstate, .terraform/, *.pem and *.key, but not *.p12, *.pfx, *.jks, id_rsa*, id_ed25519*, .netrc, `credentials` files, .aws/ or .ssh/, all of which settings.json:40-55 denies reading.
- Concrete input: a stray keystore.p12 in the tree is staged by the auto-approved `git add *` (settings.local.json:4) with no prompt.
- This is a defense-in-depth gap only. No such file exists (Glob found no placeholder or secret files).
- Owner: build-engineer.

Known items (confirmed or graded, not new)
- D1 confirmed at Validation.scala:155. Similar raw-value echoes exist at :225 and :245; Pass D should confirm whether they share the path. Graded MEDIUM, in agreement with STATE.
- D2 confirmed at Main.scala:115 and :163. Graded MEDIUM, in agreement.
- D3 and D4 and the Phase 10 limits are outside Pass F. I did not grade them.

VERIFIED-NO-FINDING (by reading)
- The `tools:` lines of all 18 agent files match docs/agents.md §5. code-reviewer has Read, Grep and Glob only. infra-engineer alone has mcp__aws-api and mcp__terraform-docs.
- The "Owns" section of every agent file matches §3. documentation-engineer correctly excludes docs/agents.md, docs/agent-runs/** and docs/incidents/**.
- The OWNERS table in guard-write-scope.sh (lines 54-90) matches §3 row for row, and the specific carve-outs come first.
- settings.json keeps every floor invariant in its deny list: secret reads (36-58), the marker (66-67), terraform and tofu apply and destroy (68-75), force, mirror and delete push (76-83), recursive rm (87-91), destructive AWS including the S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS and EMR families (92-120), and secret-value retrieval (121-122). Hooks are registered for PreToolUse, PostToolUse, Stop and SubagentStop (125-186). Nothing in the tracked tree weakens a floor invariant. The only weakening is the gitignored local file in F-1.
- The reviewer fence is still in validate-agent-files.sh:66-68.
- .mcp.json holds only `${VAR}` references, `UNVERIFIED-PIN-REQUIRED` placeholders and the literals "1" and "true". It holds no secret value.
- Secret scan: the only hits are AWS's published example key AKIAIOSFODNN7EXAMPLE (EmbeddingAdversarialSpec.scala:254, already recorded in phase-08/human-gate.md:61), the fixture `AKIAEXAMPLE123456` (StorageSupportSpec.scala:96), and the documentation account ids 123456789012 and 111122223333 in test fixtures. I found no real-looking token, key or password literal.
- Ownership of the uncommitted Phase 11 changes: tests/adversarial/*.scala belongs to test-engineer, and docs/agent-runs/phase-11/* and tool-versions.md are orchestrator-assembled under the human-owned tree, which human decision 2 permits. No production file was touched, per the git status snapshot.
- Cost and cleanup: dockerBuildLocal is local and never pushes (build.sbt:41, :561). The Dockerfile runs as non-root UID 10001, has a pinned digest, and sets no credential ENV. experiments/manifests/scale-v1.yaml:155 sets `cost_limit_usd: 0` and requires human approval. No scripts/, infra/ or .github/ exists, so there is no cloud-resource creation path.
- Doc against code: docs/services.md §4.4 matches HttpServer.scala:39-52 and §4.3 matches the defaults in ServiceSettings.scala. The README build-line citations (build.sbt 20-22, 203, 334, 388, 412, 567-575), the services.md 1228 line (399), and the factory-engineer-01.md §6 location (2891) all resolve. The README agent catalog matches the files.
- STATE.md:62 discloses that the orchestrator started step b without a fresh human reply. It is disclosed, not hidden. I record it for the human and do not count it as a finding.

NOT VERIFIABLE BY READING
- Whether the `git apply` and `python3 -I -` allow rules actually auto-approve the commands in F-1, given Claude Code's rule-matching semantics. This needs a live probe in a fresh session.
- Who added the extra settings.local.json entries, and when.
- Hook behaviour at runtime, and the `agent_type` and SubagentStop fields (docs/agents.md §14).
- Whether any log under target/ contains a secret value: target/ is excluded, and logs are runtime artefacts.
- That the tracked hooks equal HEAD. I relied on the git status snapshot and did not diff.

VERDICT: REQUEST_CHANGES. F-1 is a MAJOR, blocking permission loosening that undermines the protection of the floor-invariant hooks and the test marker, and it contradicts the constitutional record. F-2 to F-8 are LOW and may be recorded as limits under human decision 7.

MANUAL ACTION REQUIRED
- The human decides F-1: remove `Bash(git apply *)` and `Bash(python3 -I -)` from .claude/settings.local.json, or have factory-engineer record and justify them in docs/agents.md §10 through a ratified constitutional diff. This is a §7 security change.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the orchestrator groups findings by owner (step d). factory-engineer and the human handle F-1. documentation-engineer handles F-2 to F-5 and F-7. The orchestrator handles F-6. build-engineer handles F-8. A fresh code-reviewer rereads the repair diff.
