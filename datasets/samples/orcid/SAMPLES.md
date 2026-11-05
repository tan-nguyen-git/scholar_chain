# ORCID samples

Classification: every file listed in `checksums.sha256` is a REAL SOURCE SAMPLE. Each file is field-reduced for privacy by the rule below. Nothing here is synthetic.

| File | Source URL | Retrieved (UTC) | Access terms (not a dataset license) |
|---|---|---|---|
| `0000-0002-1023-8325.json` | https://pub.orcid.org/v3.0/0000-0002-1023-8325/record | 2026-11-04 | ORCID Public APIs Terms of Service |
| `0000-0001-8079-2797.json` | https://pub.orcid.org/v3.0/0000-0001-8079-2797/record | 2026-11-04 | ORCID Public APIs Terms of Service |
| `0000-0002-8472-3147.json` | https://pub.orcid.org/v3.0/0000-0002-8472-3147/record | 2026-11-04 | ORCID Public APIs Terms of Service |
| `0000-0002-2260-5532.json` | https://pub.orcid.org/v3.0/0000-0002-2260-5532/record | 2026-11-04 | ORCID Public APIs Terms of Service |
| `0000-0002-2277-7035.json` | https://pub.orcid.org/v3.0/0000-0002-2277-7035/record | 2026-11-04 | ORCID Public APIs Terms of Service |

Exact timestamps are in `sources.tsv`. SHA-256 values are in `checksums.sha256`.

## Public Data File license and API sample terms

The selected annual ORCID Public Data File (dataset version `2026-10`) is released under CC0 1.0: https://info.orcid.org/public-data-file-use-policy/. These current sample files are **not** from that file. They were retrieved from the public API, read anonymously with no token, under the Public APIs Terms of Service: https://info.orcid.org/public-client-terms-of-service/ (read 2026-11-04). Those terms grant limited, non-commercial use of public Registry data and are not the Public Data File's CC0 license.

The CC0 policy also says the data elements remain subject to any rights of the individuals featured. ORCID's name, service mark, other marks, and logos are excluded from the waiver. This limitation is captured in the human-provided license-record screenshot (access date 2026-10-24). Its file-identity excerpt names the 2025 release (DOI `10.23640/07243.30375589.v1`); the manifest now points to the newer 2026 release (DOI `10.23640/07243.34697766.v1`).

The assignment's bounded-data clarification permits DOI-driven ORCID subsets. These files remain API-derived and are not relabeled as CC0 or Public Data File records. The official API terms provide a non-commercial license to use public Registry data; they do not explicitly establish a general redistribution license. No bulk file is required by the assignment or by the revised internal acceptance criteria.

## DOI linkage and measured coverage

The five ORCID IDs were discovered from DBLP's explicit `<author orcid="...">` assertions on the five selected DOI records. A DOI identifies a work, not an author. The ORCID ID is the person-level key; names and ORCID work lists are corroborating evidence. Per-DOI counts and exceptions are recorded in [`linkage-coverage.md`](../linkage-coverage.md).

## How the sample was made

- Script: `datasets/scripts/fetch-orcid-sample.sh`. It makes one request per iD in `datasets/scripts/lib/linked-set.sh`. Each iD is asserted by DBLP on a member of DOI set L. This is a person identifier assertion from DBLP; it is not inferred from DOI equality.
- Removed from each record:
  - `person.emails`, `person.addresses`, `person.biography`, `person.researcher-urls`, `person.keywords`, `history`, `preferences`
  - every `activities-summary` section except `employments`, `educations`, and `works`
  - every object key matching `/e-?mail/i`
- `works.group` keeps every group with a linked-set DOI, plus the first 5 groups in API order, so the records list more works than the sample keeps.
- Keys are sorted. The native v3.0 shape is otherwise kept.

## Privacy

These are records of living individuals. Only names, public external identifiers, public employments and educations, and a few public works remain. No email, address, biography, or personal URL is kept. Use them only for linkage tests.
