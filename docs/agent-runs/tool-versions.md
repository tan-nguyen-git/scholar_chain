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
| Terraform | NOT INSTALLED | `command -v terraform` printed nothing |
| standalone `scala` | NOT INSTALLED (not needed; sbt supplies the compiler) | `command -v scala` printed nothing |
| MCP servers | `aws-api` and `aws-docs` failed to start in the Phase 11 session (`uvx` not found); `github` and `terraform-docs` closed their connection. Version pins in `.mcp.json` are placeholders (`docs/agents.md` section 11) | session start notices |

Notes
- Phases 12 onward need Terraform and the AWS CLI; they are not installed on this machine at the time of writing.
- A grader replaying Phase 11 locally needs: Claude Code, a JDK 17, the sbt launcher, and nothing else (no cloud). See the root `README.md`, section `Reproducing the agentic workflow`.
