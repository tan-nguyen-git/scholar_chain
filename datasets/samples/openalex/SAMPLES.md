# OpenAlex samples

Classification: every file listed in `checksums.sha256` is a REAL SOURCE SAMPLE. Each file is field-reduced by the deny-list below. Nothing here is synthetic.

| File | Source URL | Retrieved (UTC) | License |
|---|---|---|---|
| `work-10.1007_978-0-387-31439-6_249.json` | https://api.openalex.org/works?filter=doi:10.1007/978-0-387-31439-6_249 | 2026-11-04 | CC0 1.0 |
| `work-10.1007_978-0-387-31439-6_645.json` | https://api.openalex.org/works?filter=doi:10.1007/978-0-387-31439-6_645 | 2026-11-04 | CC0 1.0 |
| `work-10.1007_978-0-387-31439-6_690.json` | https://api.openalex.org/works?filter=doi:10.1007/978-0-387-31439-6_690 | 2026-11-04 | CC0 1.0 |
| `work-10.1007_978-1-4614-7320-6_3-2.json` | https://api.openalex.org/works?filter=doi:10.1007/978-1-4614-7320-6_3-2 | 2026-11-04 | CC0 1.0 |
| `work-10.1007_978-1-4614-7320-6_660-1.json` | https://api.openalex.org/works?filter=doi:10.1007/978-1-4614-7320-6_660-1 | 2026-11-04 | CC0 1.0 |
| `author-0000-0002-1023-8325.json` | https://api.openalex.org/authors?filter=orcid:0000-0002-1023-8325 | 2026-11-04 | CC0 1.0 |
| `author-0000-0001-8079-2797.json` | https://api.openalex.org/authors?filter=orcid:0000-0001-8079-2797 | 2026-11-04 | CC0 1.0 |
| `author-0000-0002-8472-3147.json` | https://api.openalex.org/authors?filter=orcid:0000-0002-8472-3147 | 2026-11-04 | CC0 1.0 |
| `author-0000-0002-2260-5532.json` | https://api.openalex.org/authors?filter=orcid:0000-0002-2260-5532 | 2026-11-04 | CC0 1.0 |
| `author-0000-0002-2277-7035.json` | https://api.openalex.org/authors?filter=orcid:0000-0002-2277-7035 | 2026-11-04 | CC0 1.0 |

The URL in each row identifies the record. The script fetched each group in one batched request (works by `doi:` filter with `|`, authors by `orcid:` filter with `|`, `per-page=10`) and split the results into one file per record. Exact timestamps are in `sources.tsv`.

License: CC0 1.0. Evidence: https://openalex.s3.amazonaws.com/LICENSE.txt and https://help.openalex.org/access/pricing.md, both read 2026-11-04.

## How the sample was made

- Script: `datasets/scripts/fetch-openalex-sample.sh`. It made 2 API requests, with no API key and no contact address.
- Work files: the native `results[]` object, with sorted keys, minus `abstract_inverted_index`, `referenced_works`, and `related_works`.
- Author files: a JSON array of every native author object whose `orcid` equals the file's ORCID, sorted by `id`, each minus `counts_by_year` and `x_concepts`. `author-0000-0001-8079-2797.json` has 2 elements because OpenAlex holds 2 profiles for that ORCID.
- Every object key matching `/e-?mail/i` is removed from both file types.

## Privacy

Author objects hold real names, name variants, and affiliation histories. These are public and CC0. No email is kept.
