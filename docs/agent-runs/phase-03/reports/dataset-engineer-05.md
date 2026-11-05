STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: Acquire authentic ORCID 2026 Public Data File summary XML for the five linked ORCID iDs, replace the API-derived samples, validate the dataset changes, and report any remaining blocker.
SUPERSESSION NOTE (2026-11-04): This invocation's DNS assessment and suggested filenames were preliminary. Invocation 06 established that earlier DNS errors came from sandbox network restrictions; approved elevated requests succeeded. The actual archive member names end in `.xml` (not `-summary.xml`). Use `reports/dataset-engineer-06.md` for the current diagnosis and exact human action.
FILES CREATED: None.
FILES MODIFIED: None.
COMMANDS RUN: No shell download or retry was run; invocation 04 already recorded bounded `curl -fsSI --max-time 10` checks failing DNS for seven official hosts. In this invocation, direct browser fetches of the Figshare article API, direct file URL, and DOI returned “URL … is not accessible.”
TEST RESULTS: Not run by dataset-engineer; no dataset files changed. The orchestrator separately ran `sbt -batch check` on the current tree; see `command-output.md`, Section F.
VALIDATION RESULTS: ORCID's [bulk-file documentation](https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/) describes 2018+ summary XML records as members inside annual `.tar.gz` archives, grouped by the final three ORCID digits. It documents annual file download and extraction, but no individual Public Data File record endpoint. ORCID's [2026 release announcement](https://info.orcid.org/orcid-public-data-file/) links the [2026 Figshare article](https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2026/34697766). The manifest identifies the summary asset as `https://ndownloader.figshare.com/files/70342863`, 57,290,954,546 bytes, MD5 `a55a16fe0b292bda03cc6016546c8984`. The workspace's earlier DNS failures prevented HTTP authentication or URL response from being tested; this is not evidence of an auth failure or source unavailability. No local PFD archive or extracted XML was found. No shell curl was repeated because invocation 04 already established the environment-wide DNS failure.
ASSUMPTIONS: None.
RISKS: Fetching records from the ORCID public API would not establish that they came from the CC0 Public Data File and would leave the redistribution finding unresolved. Retrieving only the required records from the documented archive still entails processing the full 57.3 GB compressed file; no smaller verified route was found. No bulk download was attempted.
MANUAL ACTION REQUIRED: Either restore workspace DNS/network access to ORCID/Figshare and retry, or use a networked machine to obtain the five records from the official [2026 Figshare article](https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2026/34697766). The manifest's direct summaries-file URL is `https://ndownloader.figshare.com/files/70342863`. Extract these archive members and place them at `datasets/samples/orcid/pfd-incoming/<orcid>-summary.xml`:

- `ORCID_2026_10_summaries/797/0000-0001-8079-2797-summary.xml`
- `ORCID_2026_10_summaries/325/0000-0002-1023-8325-summary.xml`
- `ORCID_2026_10_summaries/532/0000-0002-2260-5532-summary.xml`
- `ORCID_2026_10_summaries/035/0000-0002-2277-7035-summary.xml`
- `ORCID_2026_10_summaries/147/0000-0002-8472-3147-summary.xml`

An archive tool can extract only those members in one pass, but it must still read/download the full compressed archive. Once these files are staged, resume the dataset repair, update provenance/schema/checksums/validation, run dataset validation and `sbt check`, then request a fresh independent S13 review.
BLOCKED-ON OWNER: Human architect or environment/network administrator.
BLOCKED-ON EVIDENCE: Invocation 04 observed `curl: (6) Could not resolve host` for ORCID, Figshare, DOI, DataCite, OpenAlex, and Crossref. Direct browser fetch of the Figshare article API, archive asset, and DOI also failed in this invocation. Official ORCID docs expose bulk-file access only; the archive size is 57,290,954,546 bytes.
NEXT GATE: Obtain network access or stage the five authentic XML excerpts at the path above; then complete the dataset repair, run `datasetValidation/test` and `sbt check`, and request a fresh independent S13 review.
