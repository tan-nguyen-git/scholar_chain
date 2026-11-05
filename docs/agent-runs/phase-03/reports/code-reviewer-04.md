# Code reviewer report — S13 invocation 04

STATUS: COMPLETE  
OWNER: code-reviewer (read-only review; report assembled by orchestrator from reviewer result)  
WORK ORDER: Reassess S13 against `../professor-clarification-work-order.md`; no requirement for bulk XML unless present in the assignment.  
FILES CREATED/MODIFIED BY REVIEWER: None.  
INSPECTION: Read-only `find`, `rg`, and `sed` review of revised work order, linkage source, sample provenance, and `tests/integration/BoundedDoiEnrichmentIntegrationSpec.scala:41–151`.  
TEST RESULTS: Final `sbt -batch check` reported by orchestrator: exit 0; 322 core, 3 Hadoop, 11 entity-resolution, 2 Spark, 4 cross-module (including the source-derived integration), and 43 dataset-validation tests passed.  

The integration runs the authentic checked-in DBLP XML through local Hadoop, feeds that output to S05 using the checked-in OpenAlex, Crossref, and ORCID data, then passes complete teams to Spark local[2]. Observed counts: 5 works; 13 author mentions; 13 accepted links (8 via OpenAlex author IDs, 5 via ORCID); 5 complete teams; 3/5 ORCID work-list DOI corroborations; 12 local coauthor edges. These are functional local results, not distributed scaling measurements.

ASSUMPTIONS: The professor permits bounded DOI-driven ORCID subsets but did not approve a particular API method or its terms. The assignment and revised work order do not require bulk XML.  
RISKS: The ORCID payloads are API-derived and general repository redistribution rights remain unresolved; provenance and terms are accurately disclosed in `datasets/samples/orcid/SAMPLES.md:17–22`.  

FINDING:

1. **MAJOR — ORCID payload redistribution is not cleared.** Do not commit or publish the five ORCID JSON payloads until rights are confirmed or the payloads are excluded from distributed repository contents. This does not block local enrichment implementation under the revised bounded-subset criteria. Owner: dataset-engineer for packaging; human architect for any rights decision.

Other checked areas: matching does not use DOI alone to establish author identity; missing corroboration and conflicting assertions are retained; no floor-invariant or ownership change was found in reviewed scope.

VERDICT: **APPROVE WITH FINDINGS**  
MANUAL ACTION REQUIRED: Confirm redistribution rights or exclude the ORCID payloads before committing or publishing them.  
BLOCKED-ON OWNER: None for local S13 implementation approval.  
NEXT GATE: Record verdict in the Phase 3 review log; keep distributed-scale measurements as a separate pending task.
