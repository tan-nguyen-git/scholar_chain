# Report 14: build-engineer, .gitignore (finding P4-F1)

Source: verbatim model output of the build-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step d brief (build-engineer): .gitignore" (`briefs/14-build-engineer-gitignore.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observation is in `command-output.md`.

---

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 12 step d, brief 14 (.gitignore, finding P4-F1). No sbt was run, because the change is not Scala or sbt source.
FILES CREATED: none
FILES MODIFIED: /Users/roserobot456/Projects/scholar_chain/.gitignore (lines 35-41 added, inserted after `.terraform/`; no other line changed)
Lines added:
# Filled-in Terraform variables (account ids, alert e-mails) and crash logs; the example file stays tracked.
*.tfvars
*.tfvars.json
*.auto.tfvars
*.auto.tfvars.json
crash.log
!course.example.tfvars
COMMANDS RUN (observed output):
1. `git check-ignore -v infra/terraform/environments/course/terraform.tfvars` printed `.gitignore:36:*.tfvars	infra/terraform/environments/course/terraform.tfvars`, exit=0. The hypothetical filled-in variable file is ignored.
2. `git check-ignore -v infra/terraform/environments/course/course.example.tfvars` printed `.gitignore:41:!course.example.tfvars	infra/terraform/environments/course/course.example.tfvars`, exit=0. With -v, git also prints a matching negation rule, so exit 0 does not mean the file is ignored here.
3. `git check-ignore infra/terraform/environments/course/course.example.tfvars` without -v printed nothing, exit=1. The example file is not ignored.
4. `git status --short --untracked-files=all infra | grep tfvars` printed `?? infra/terraform/environments/course/course.example.tfvars`. It is still visible to git and can be added.
TEST RESULTS: not applicable, no sbt run.
VALIDATION RESULTS: the reviewer claim was confirmed. The old .gitignore lines 31-34 ignored only tfstate files and .terraform/. After the change, terraform.tfvars is ignored and course.example.tfvars is not.
ASSUMPTIONS: the negation `!course.example.tfvars` has no slash, so it matches that name at any depth. I did not test the other patterns (`*.tfvars.json`, `*.auto.tfvars`, `*.auto.tfvars.json`, `crash.log`) with check-ignore.
RISKS: the `!course.example.tfvars` negation applies repo-wide to any file with that name. This is intended and harmless.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook blocks occurred.
NEXT GATE: code-reviewer review of the .gitignore diff. The full `sbt check` for the phase runs under the phase's last owner, per rule 1.
