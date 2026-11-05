STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: Replace the API-derived ORCID samples with a small excerpt sourced from ORCID's CC0 Public Data File.
FILES CREATED: None.
FILES MODIFIED: None.
COMMANDS RUN: Attempted `curl` HEAD against the official Figshare archive and GET against its article API. Both failed because the environment could not resolve `ndownloader.figshare.com` or `api.figshare.com`.
TEST RESULTS: Not run; no dataset files changed.
VALIDATION RESULTS: ORCID's bulk-file documentation describes the Public Data File as XML records in an archive and gives no single-record download route. ORCID's current release announcement offers the 2026 file for complete Figshare download or exploration through BigQuery. BigQuery access is outside this phase's local-only boundary.
ASSUMPTIONS: None.
RISKS: Treating public API responses as Public Data File samples would misstate their provenance and license. No such substitution was made.
MANUAL ACTION REQUIRED: Provide a small XML excerpt from the 2026 ORCID Public Data File, or authorize a permitted non-cloud retrieval route. The supplied screenshot documents license and release metadata, not records.
BLOCKED-ON OWNER: Human architect / environment network access.
BLOCKED-ON EVIDENCE: [ORCID bulk-file documentation](https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/) describes archive-based access; [ORCID's 2026 release announcement](https://info.orcid.org/orcid-public-data-file/) identifies Figshare download and BigQuery access.
NEXT GATE: Once actual Public Data File records are available, replace the API samples and update provenance, schema notes, checksums, validation, and the dataset report.
