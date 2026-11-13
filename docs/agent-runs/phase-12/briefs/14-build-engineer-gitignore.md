# Phase 12 step d brief (build-engineer): .gitignore

Owner build-engineer (`.gitignore`, docs/agents.md section 3). Written by the orchestrator 2026-11-12. Source: reviewer finding P4-F1, `reports/08-code-reviewer-pass4-encryption-secrets.md`.

Finding (a reviewer claim from reading; check it): `.gitignore` lines 31-34 ignore `*.tfstate`, `*.tfstate.*` and `.terraform/` only. A filled-in Terraform variable file (for example `infra/terraform/environments/course/terraform.tfvars`, which Terraform loads automatically, or any `*.auto.tfvars`) and `crash.log` are not ignored, so account ids and alert e-mail addresses could be committed. The tracked placeholder file `infra/terraform/environments/course/course.example.tfvars` must stay tracked.

Task: add the minimum `.gitignore` lines that ignore `*.tfvars`, `*.tfvars.json`, `*.auto.tfvars`, `*.auto.tfvars.json` and `crash.log`, with an explicit negation that keeps `course.example.tfvars` tracked, and a one-line comment saying why. Do not change any other line. Do not touch any other file. No sbt (this is not a Scala or sbt source). Verify with `git check-ignore -v` on a hypothetical `infra/terraform/environments/course/terraform.tfvars` and on `course.example.tfvars` (the second must NOT be ignored) and paste the real output.

Rules: Write and Edit tools only; no sed or python; no `rm`; literal absolute paths. A hook block is evidence: report it verbatim and stop. Send ONE final structured report (STATUS, the exact lines added, the two `git check-ignore` outputs, anything not verified).
