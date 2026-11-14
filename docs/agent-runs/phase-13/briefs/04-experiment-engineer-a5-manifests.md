# Brief 04: experiment-engineer, step a5 (Phase 13, stage S18 authoring only)

Work order: `docs/agent-runs/phase-13/prompt.md` (sections 3, 5 decision 6, 7, 8), state and decisions: `docs/agent-runs/phase-13/STATE.md`. Spec: `../scholar_chain_spec.md` Phase 15 (lines 2000-2070, experiments A to F) and the manifest rules at lines 759-838 and 3005-3023 as they concern experiments. Read `CLAUDE.md`, `docs/agents.md` sections 3, 7, 16, `.claude/commands/experiment.md`, the existing `experiments/manifests/scale-v1.yaml`, `docs/agent-runs/phase-12/carried-constraints.md` (USD 25 total across AWS, Anthropic and Voyage; approved scale reductions) and `scripts/run-experiment.sh` (the consumer: header, manifest checks M1 to M4, gates G1 to G5, and its line-based YAML reader, which fits the shapes in `scale-v1.yaml` only).

## Decision that binds this step
Human decision 6: "Budget-fit subset". Author committed manifests only for the spec experiments that fit USD 25 in total, and state explicitly which experiments (of A to F) are CUT and why. The human approves each manifest and its cost bound later; you do not approve anything. Offline only: nothing is run, nothing is priced from AWS.

## Task
1. For each spec experiment A to F, decide KEEP (manifest authored) or CUT (reason, what the spec requires, what a reduced version would cost to specify). Keep total declared cost bounds inside what remains of USD 25: Phase 12 recorded an AWS worst-case ESTIMATE of about USD 13.0 for one bounded run (every price UNVERIFIED) and no estimate for Anthropic and Voyage; do not invent prices, state each cost bound as a human-set ceiling in USD and mark the basis UNVERIFIED. Declared cost limit in a manifest is a ceiling the human must set, not a measured number.
2. Author one manifest per kept experiment under `experiments/manifests/`, in the same shape as `scale-v1.yaml` so `scripts/run-experiment.sh` dry mode parses them (manifest version, experiment id, cost limit, human approval required = true, runs per size, stopping rule, required counts, performance fields, input paths with sha256 where a file exists, Region, resource limits). If a needed field is not understood by the script's reader, do NOT edit the script: report BLOCKED-ON OWNER: infra-engineer with the exact field and why.
3. Reproducibility: each manifest names the exact command line(s) through the approved scripts (`scripts/run-experiment.sh --manifest ...`; the pipeline scripts it would invoke), the fixed inputs, the metrics to record and where, the stopping rule, the expected-result form, and the failure handling. Fixture-data versus real-data results are separated (carried constraint).
4. Write a short index `experiments/README.md` (if that path is yours under `experiments/**`): kept versus cut table with reasons and cost ceilings.
5. Do not write under `reports/experiments/**` yet (no results exist). Do not create raw results.

## Rules (copy of prompt.md section 7)
- You own `experiments/**`, `load-tests/**`, `reports/experiments/**`. Decline anything else and name the owner (scripts and Terraform: infra-engineer; production algorithms: their owners).
- **Do not run `scripts/run-experiment.sh` or any script, sbt, Docker, Terraform or AWS command.** The orchestrator will run the dry mode itself. You may read files and use `git status|diff|log`, `jq`, `bash -n`-style syntax checks that do not execute project scripts.
- Edit and Write tools only for files. Keep prose that mentions secret-file words, Terraform apply or destroy words, or constitutional file names out of Bash commands; write literal absolute paths.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result. Return `STATUS: BLOCKED-ON` with the exact text.
- Observed versus assumed separated; every number has a basis; no secret values; no invented results or prices. Record an expected SubagentStop block with exact text if it appears; do not run a full check or write the marker.
- One handback at the very end, using the experiment-engineer report contract. Nothing here authorises a paid run, deployment, or registering scripts.
