# Tool and client version record

Assembled by the orchestrator on 2026-11-11 (Phase 11, step 0, human decision 2: "docs/agent-runs/tool-versions.md (Recommended)"). Spec line 816 asks for the Claude Code client version, model configuration when known, JVM, sbt, Scala, Terraform, AWS CLI and other tools needed to replay the workflow. Only values observed with the command shown are stated. Everything else is marked NOT INSTALLED or UNKNOWN. Re-run the commands before submission (Phase 17).

| Tool | Value | How observed (2026-11-11, on the author's Mac) |
|---|---|---|
| Claude Code client | 2.1.322 | `claude --version` |
| Model configuration | UNKNOWN for Phases 0-10 (not recorded at the time). This Phase 11 orchestrator session reports Sonnet 5.5 (`claude-sonnet-5-5`) in its system prompt; briefs ask for Opus on code and review agents (`prompt.md` section 7) but the model each subagent actually ran on is not captured by the harness output the orchestrator sees | session prompt |
| JVM | openjdk 17.0.20.1 (build date 2026-08-18) | `java -version` |
| sbt (project version) | 1.13.0 | `cat project/build.properties` |
| sbt (runner on PATH) | 2.0.10 | `sbt --version` |
| Scala, Spark, Hadoop, library versions | recorded in `project/dependency-ledger.properties` (not copied here to avoid drift) | file in the repository |
| Docker | 29.8.0, build 88096ef | `docker --version` |
| AWS CLI | NOT INSTALLED | `command -v aws` printed nothing |
| Terraform | NOT INSTALLED on 2026-11-11. **Updated 2026-11-12 (Phase 12, orchestrator): `Terraform v1.17.2` on `darwin_arm64`** | `terraform version` (and `command -v terraform` printed `/opt/homebrew/bin/terraform`); installed by the human. The Phase 12 root pins `~> 1.17.0` and the AWS provider `= 6.73.0` (`infra/terraform/environments/course/.terraform.lock.hcl`) |
| tfsec (Phase 12) | **`v1.28.14`** (observed 2026-11-12) | `tfsec --version` (`/opt/homebrew/bin/tfsec`); prints a notice that tfsec is moving into Trivy. It could not scan the whole tree (it does not parse the Terraform `check` block); a modules-only scan reported 216 passed and 46 potential problems, not triaged (see `phase-12/command-output.md`) |
| shellcheck (Phase 12) | **`version: 0.11.0`** (observed 2026-11-12) | `shellcheck --version` (`/opt/homebrew/bin/shellcheck`) |
| jq (Phase 12 scripts) | `jq-1.7.1-apple` (README, root) | used by `scripts/lib/plan-classify.jq`; the 2026-11-12 runs used the jq on PATH |
| standalone `scala` | NOT INSTALLED (not needed; sbt supplies the compiler) | `command -v scala` printed nothing |
| MCP servers | `aws-api` and `aws-docs` failed to start in the Phase 11 session (`uvx` not found); `github` and `terraform-docs` closed their connection. Version pins in `.mcp.json` are placeholders (`docs/agents.md` section 11) | session start notices |

Notes
- Phases 12 onward need Terraform and the AWS CLI. As of 2026-11-12 Terraform, tfsec and shellcheck are installed; the AWS CLI and `uvx` are still NOT installed (`command -v aws` found nothing, observed 2026-11-12), and the `aws-api`, `aws-docs`, `github` and `terraform-docs` MCP servers did not connect in the Phase 12 session.
- A grader replaying Phase 11 locally needs: Claude Code, a JDK 17, the sbt launcher, and nothing else (no cloud). See the root `README.md`, section `Reproducing the agentic workflow`.
