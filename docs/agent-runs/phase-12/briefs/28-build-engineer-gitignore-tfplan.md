# Phase 12 repair round 4 brief (build-engineer)

Authorised by the human ("Yes, targeted repair", 2026-11-13). Finding A3-2 (report 24): `*.tfplan`, `*.tfplan.log` and `*.tfplan.meta` are not ignored. A saved plan holds every variable value, including the account id and alert emails.

Task: in `.gitignore`, in the Terraform section added in Phase 12, add `*.tfplan` and `*.tfplan.*` (a comment line saying why). Change nothing else. Do not touch any other file.

Verify with `git check-ignore -v` on literal example paths such as `/Users/roserobot456/Projects/scholar_chain/infra/plans/x.tfplan`, `x.tfplan.log`, `x.tfplan.meta`, and confirm `git status --short` shows only the `.gitignore` change from you. Do not run sbt, terraform or scripts. Never write `rm`. Report observed output separately from claims, with the standard report contract.
