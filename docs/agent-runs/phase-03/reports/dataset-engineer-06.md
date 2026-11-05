STATUS: BLOCKED-ON
OWNER: dataset-engineer
WORK ORDER: Resolve the ORCID XML sample blocker using authentic records from the official Public Data File, with bounded acquisition where feasible.
FILES CREATED: None.
FILES MODIFIED: None.
COMMANDS RUN: The orchestrator supplied these elevated, approved results; this dataset-engineer invocation did not run them.

1. `curl -fsSL --max-time 15 --max-filesize 500000 https://api.figshare.com/v2/articles/34697766` succeeded. It confirmed article “ORCID Public Data File 2026,” DOI `10.23640/07243.34697766.v1`, CC0 license, summaries asset ID `70342863`, size `57290954546`, and MD5 `a55a16fe0b292bda03cc6016546c8984`.
2. `curl -fLsS --max-time 20 --max-filesize 4096 -r 0-1023 -o /dev/null -w 'http_code=%{http_code} size_download=%{size_download}\n' https://ndownloader.figshare.com/files/70342863` returned `http_code=206 size_download=1024`.
3. A 1 MiB range returned HTTP 206 and 1,048,576 bytes. Listing that prefix with `tar -tzf` showed only bucket `000`. The temporary prefix was deleted.
4. Official Figshare metadata for 2017 was checked with `curl -fsSL --max-time 15 --max-filesize 500000 https://api.figshare.com/v2/articles/5479792 | jq '{url_public_html,url_public_api,doi,title}'`; it confirmed https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2017/5479792, DOI `10.23640/07243.5479792.v1`.
5. For feasibility only, the five ORCID records' public `history.submission-date` values were read (no responses were saved or used as samples):

```sh
for id in 0000-0001-8079-2797 0000-0002-1023-8325 0000-0002-2260-5532 0000-0002-2277-7035 0000-0002-8472-3147; do
  printf '%s ' "$id"
  curl -fLsS --max-time 15 --max-filesize 2000000 \
    -H 'Accept: application/json' \
    "https://pub.orcid.org/v3.0/$id/record" |
    jq -r '(.history["submission-date"].value // 0) / 1000 | gmtime | strftime("%Y-%m-%d")'
done
```

Observed dates: `0000-0001-8079-2797` 2022-07-27; `0000-0002-1023-8325` 2014-03-17; `0000-0002-2260-5532` 2015-10-21; `0000-0002-2277-7035` 2015-12-08; `0000-0002-8472-3147` 2015-10-25.

TEST RESULTS: Not run because no dataset files changed. The orchestrator's current-tree `sbt -batch check` passed before any sample repair; its output is in `docs/agent-runs/phase-03/command-output.md`, Section F.
VALIDATION RESULTS: Figshare metadata and a bounded range request confirm that the article and direct download URL are valid and range requests work. The 1 MiB tar prefix contained only `ORCID_2026_10_summaries/000/...` entries. The target records are in buckets `035`, `147`, `325`, `532`, and `797`. The archive is a 57,290,954,546-byte gzip tar; no record-level download route or index was verified. Reaching bucket `797` may require reading most of the stream. An **unverified estimate** is about 80% of the archive, or roughly 45.8 GB, assuming lexicographic bucket order and roughly uniform bucket sizes. No larger range or bulk transfer was attempted.

The official [2017 article](https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2017/5479792) describes the snapshot as of October 1, 2017 and its XML asset `public_profiles_API-2.0_2017_10_xml.tar.gz` as 4,738,873,177 bytes compressed. Official [ORCID record schema documentation](https://info.orcid.org/documentation/integration-guide/orcid-record/) defines `history.submission-date` as record creation date for Direct, Website, and Member-referred records. The required `0000-0001-8079-2797` record was created in 2022, so it cannot be present in the 2017 snapshot. The other four dates precede 2017, but their public visibility in that snapshot is not established.

The 2025 summaries archive is 46,328,319,190 bytes; the 2024 summaries archive is 38,959,491,657 bytes. These are smaller but still large, and target-ID presence/public visibility in either release was not verified. There is insufficient evidence to change the pinned 2026 snapshot.
ASSUMPTIONS: The required sample remains the five ORCID IDs from the linked DBLP sample. The 80%/45.8 GB estimate is a rough inference, not a measured compressed offset. `history.submission-date` is used only to exclude the 2017 release as a complete source, not as Public Data File sample provenance.
RISKS: The earlier `curl: (6) Could not resolve host` failures were due to sandbox DNS/network restrictions; approved elevated access later succeeded. This confirms the earlier failures did not demonstrate an invalid URL, authentication requirement, or unavailable dataset. Range support permits byte ranges but does not make a compressed tar member independently addressable. Using public API records instead would not establish Public Data File provenance.
MANUAL ACTION REQUIRED: Provide the five extracted XML files from the official [2026 Figshare article](https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2026/34697766), whose summaries asset is `https://ndownloader.figshare.com/files/70342863`. Stage them under `datasets/samples/orcid/pfd-incoming/` with these names and archive members:

- `0000-0001-8079-2797.xml` — `ORCID_2026_10_summaries/797/0000-0001-8079-2797.xml`
- `0000-0002-1023-8325.xml` — `ORCID_2026_10_summaries/325/0000-0002-1023-8325.xml`
- `0000-0002-2260-5532.xml` — `ORCID_2026_10_summaries/532/0000-0002-2260-5532.xml`
- `0000-0002-2277-7035.xml` — `ORCID_2026_10_summaries/035/0000-0002-2277-7035.xml`
- `0000-0002-8472-3147.xml` — `ORCID_2026_10_summaries/147/0000-0002-8472-3147.xml`

The article description confirms the member pattern is `summaries/<3-digit checksum>/<iD>.xml`—there is no `-summary` suffix. If obtaining the files yourself, verify the complete archive against the Figshare MD5 before extracting only these members. This still requires reading most of the full archive; no smaller verified retrieval method is available.
BLOCKED-ON OWNER: Human architect, to provide the five excerpts or choose the full-archive retrieval route.
BLOCKED-ON EVIDENCE: Official Figshare metadata confirms the current archive is 57.29 GB. The only range tested beyond 1 KiB was 1 MiB, which listed bucket `000`; the required records span through bucket `797`. No records were obtained.
NEXT GATE: Once the five XML files are staged, replace the API-derived samples, record provenance and checksums, update schema and validation artifacts, run dataset validation and `sbt check`, then obtain a fresh independent review.
