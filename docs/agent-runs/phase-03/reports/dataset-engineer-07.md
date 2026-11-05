```text
STATUS: COMPLETE  
OWNER: dataset-engineer  
WORK ORDER: Reframe ORCID sample acceptance around the professor-approved bounded subset; document DOI selection, person-level matching, actual coverage, and exceptions without requiring Public Data File XML.  
FILES CREATED: `datasets/samples/linkage-coverage.md`  
FILES MODIFIED: `datasets/dataset-manifest.yaml`; `datasets/samples/orcid/SAMPLES.md`; `datasets/validation/src/test/scala/scholarchain/datasets/validation/SampleIntegritySpec.scala`  
COMMANDS RUN:
- `bash datasets/scripts/fetch-orcid-sample.sh --offline-check` — `offline-check OK for orcid: 5 file(s) match checksums.sha256`
- Python SHA-256 verification over the recorded DBLP, OpenAlex, Crossref, and ORCID sample checksums — `sample checksums: all recorded files match`
- `sbt -batch "datasetValidation/test"` — passed after repairing two assertions exposed by the test runs.
- The first sandboxed sbt run failed to open `~/.sbt/boot/sbt.boot.lock` due to sandbox permissions; rerunning with the approved elevated command completed successfully.
TEST RESULTS: Final dataset validation: **41 tests passed, 0 failed**.  
VALIDATION RESULTS: The retained sample is API-derived; no ORCID bulk archive was downloaded. On the selected five DOI works, the observed counts are 5 publications, 13 author occurrences, 5 DBLP-asserted ORCID identities, and 12 uncanonicalized publication-level coauthor pairs. OpenAlex and Crossref each returned 5/5 work records and 13/13 author entries. OpenAlex corroborates 4/5 DBLP ORCID assertions; Crossref supplied no author ORCIDs. ORCID profiles were present for 5/5 asserted IDs, and 3/5 retained profile work lists include the selected DOI.  
ASSUMPTIONS: The professor’s clarification permits this bounded API-based coursework sample; it is not represented as approval of a particular API method or as a change to ORCID’s license.  
RISKS: The ORCID Public API terms are not a CC0 license and do not clearly establish general redistribution rights. The revised artifacts state that limitation and do not claim CC0. OpenAlex has a conflicting ORCID attribution on DOI `_690`; an ORCID author lookup also returns two same-name OpenAlex profiles for DOI `_645`. Both are documented as unresolved evidence rather than merged identities.  
MANUAL ACTION REQUIRED: None for the bounded dataset work.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: The original five ORCID IDs are selected from DBLP’s author-level ORCID assertions, not inferred from DOI equality. The new coverage report records the source matching procedure and actual counts and exceptions.  
NEXT GATE: Include these dataset artifacts and validation output in the Phase 3 re-review.
```
