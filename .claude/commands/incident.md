---
description: Open and run a read-only diagnosis of a ScholarChain incident and produce a diagnosis report with a proposed bounded recovery. Routes to incident-responder. Data, security, and destructive actions escalate to the human.
argument-hint: <short-incident-title>
---

Routing: the orchestrator sends this request to `incident-responder` (stage S20). The orchestrator does not diagnose inline.

Responsible agent: `incident-responder`. It owns `docs/incidents/**`, performs read-only investigation first, and proposes bounded recovery steps. It does not execute rollbacks (`deploy-engineer` executes them, stage S17).

Inputs: the incident title from `$ARGUMENTS`, plus the symptoms the human provides. Any observed logs are pasted into the work order. Agents do not fetch secrets or `.env` files to investigate.

Gates:

1. Diagnosis starts read-only: logs, metrics, status, and configuration reads that the allow list permits.
2. Any proposed action is classified before it is taken:
   - Data destruction, schema change, or destructive data repair: escalate to the human. No agent executes it.
   - Security change (IAM, KMS, Secrets Manager, public access): escalate to the human.
   - Infrastructure change: hand the change to infra-engineer as a Terraform requirement.
   - Rollback: hand to deploy-engineer through the rollback command, with its gates.
3. Every finding carries evidence: the command, the observed output, and the time.
4. A bounded recovery must be reversible and must name its owner and gate.

Output: `docs/incidents/<date>-<slug>.md` with the timeline, evidence, root-cause hypothesis labeled as a hypothesis, proposed actions with owners and gates, and the agent report contract.
