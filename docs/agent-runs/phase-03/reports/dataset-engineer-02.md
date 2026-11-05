# dataset-engineer, invocation 02 (Phase 3 repair)

```text
STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: Phase 3 S03 repair: replace the ORCID Public API samples with samples from ORCID’s CC0 Public Data File without using cloud services or downloading a multi-gigabyte archive; clarify formal license identifiers versus access terms and metadata rights statements.

FILES CREATED: none
FILES MODIFIED:
- datasets/dataset-manifest.yaml: formal SPDX identifiers are now separate from sample API terms; Crossref’s rights statement no longer appears as a named license identifier.
- datasets/scripts/lib/sample-common.sh and the four fetch scripts: sources.tsv now labels its field license_or_terms; sample basis descriptions distinguish licenses from terms.
- datasets/samples/{dblp,openalex,crossref,orcid}/sources.tsv: updated headers; Crossref and ORCID rows now describe their rights basis without presenting project labels as formal licenses.
- datasets/samples/{crossref,orcid}/SAMPLES.md and datasets/schemas/orcid.md: clarified rights and sample-source status.
- datasets/validation/src/test/scala/scholarchain/datasets/validation/{DatasetManifestSpec,SampleIntegritySpec}.scala: validation now checks the clarified metadata.

COMMANDS RUN:
- sbt -batch check — exit 1; stopped at scalafmt for the modified manifest test.
- sbt -batch "datasetValidation/scalafmtAll" — exit 0; reformatted one Scala source.
- sbt -batch check — exit 0 after formatting. The exact final validation excerpt is recorded in test-engineer-01.md for the subsequent full-tree check.

TEST RESULTS:
- Core: 322 passed, 0 failed.
- Cross-module: 3 passed, 0 failed.
- Dataset validation: 40 passed, 0 failed.
- markTestRun wrote .claude/.last-test-run.

VALIDATION RESULTS:
- Metadata now distinguishes CC0 Public Data File licensing from ORCID Public API terms. The existing ORCID samples remain marked as API-derived, with redistribution unresolved; no API response was relabeled CC0 and no data was invented.
- Crossref’s rights description is explicitly represented as a rights statement, not a named license.
- ORCID’s 2026 Public Data File is available through Figshare and described as explorable through BigQuery. The archive is multi-gigabyte; BigQuery requires a Google Cloud project. No archive was downloaded and no cloud service was used.
- The ORCID source URL for `0000-0002-2277-7035.json` was corrected to match the linked-set iD and sample record.
- Full local `sbt check` passed after these changes.

ASSUMPTIONS: none
RISKS: The requested ORCID sample replacement is incomplete. The current API-derived sample’s repository redistribution status remains unresolved.
MANUAL ACTION REQUIRED: Provide a small excerpt of actual ORCID CC0 Public Data File records, or authorize a suitable access route. Then dataset-engineer can select and record the sample, update provenance and checksums, rerun sbt check, and submit the final dataset report.
BLOCKED-ON OWNER: human architect
BLOCKED-ON EVIDENCE: No permitted local, bounded retrieval of individual records from the CC0 Public Data File was available; discovered alternatives require cloud access or a multi-gigabyte download.
NEXT GATE: Human provides the CC0 sample excerpt or approves an access route; dataset-engineer completes S03.
```
