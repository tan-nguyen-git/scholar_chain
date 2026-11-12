# Brief 01: Explore agent, coverage matrix (read-only)

Phase 11, step 0 item 3. Given verbatim by the orchestrator on 2026-11-11 to a read-only Explore agent (it has no write tools; the orchestrator saves its report).

---

You are a read-only search agent. Do not edit or create any file. Do not run sbt or any test. Use Read, Grep, Glob and read-only Bash (`ls`, `grep -c`) only. Avoid the words ".env", ".key" and "credentials" in grep patterns (a guard blocks them); say "token" instead.

Repository: /Users/roserobot456/Projects/scholar_chain (Scala 3; tests in `tests/` (crossModuleTests: adversarial, contracts, end-to-end, integration, datasets) and in each `modules/*/src/test`, plus `datasets/validation`).

Task: build a coverage matrix for the 21 adversarial categories of the Phase 11 work order. For EACH category, list the existing tests that cover it (repo-relative file path, spec class name, and 1 to 3 exact test names quoted from the source, with line numbers), then give a verdict: COVERED (tests clearly attack the category), PARTIAL (some aspect only; say what is missing), or GAP (nothing found). Be specific about what is missing; do not say COVERED from a file name alone, open the file and read the test names.

Categories:
1. Malformed and truncated DBLP XML.
2. Unicode normalization and confusable characters.
3. Duplicate and conflicting DOI records.
4. Common author names and reordered author lists.
5. Very large blocking groups.
6. Coauthor edges with unresolved or conflicting researcher endpoints.
7. Empty and disconnected graphs.
8. Distinct-degree, component, shortest-path, bridge and k-core known-graph cases.
9. Large-team pair expansion and common-name researcher-resolution cases.
10. Missing topic, institution, abstract or researcher-profile metadata.
11. Duplicate vector keys and stale model versions.
12. Prompt injection in title, abstract and full-text chunks.
13. LLM malformed JSON and fabricated identifiers.
14. Unsupported answer claims.
15. Neptune timeout.
16. DynamoDB conditional-write conflict.
17. S3 Vectors throttling or transient failure.
18. Replayed workflow and idempotency.
19. API authentication, authorization, malformed bodies and timeouts.
20. Logging redaction: is there any test that CAPTURES log output of the services or storage code paths and asserts that no token, key, bucket-internal text or request body appears? Look for logback test appenders, ListAppender, captured stdout/stderr, etc.
21. Configuration omissions: missing or malformed required configuration keys fail closed with a safe message (core config loader, services start-up, storage/rag configs).

Also report: (a) the number of test source files per directory under `tests/` and per `modules/*/src/test` (a count from `ls`/`find`, no sbt); (b) test inventory by type (unit, feature, contract, adversarial, integration, end-to-end) as far as directory names show.

Output: one markdown table (category, verdict, tests with file:line, what is missing), then the two lists from (a) and (b), then a short list of the gap and partial categories. Separate what you observed in files from what you infer.
