# Crossref samples

Classification: every file listed in `checksums.sha256` is a REAL SOURCE SAMPLE. Each file is field-reduced by the deny-list below. Nothing here is synthetic.

| File | Source URL | Retrieved (UTC) | Rights basis (not a formal license identifier) |
|---|---|---|---|
| `10.1007_978-0-387-31439-6_249.json` | https://api.crossref.org/works/10.1007/978-0-387-31439-6_249 | 2026-11-04 | Crossref metadata, see below |
| `10.1007_978-0-387-31439-6_645.json` | https://api.crossref.org/works/10.1007/978-0-387-31439-6_645 | 2026-11-04 | Crossref metadata, see below |
| `10.1007_978-0-387-31439-6_690.json` | https://api.crossref.org/works/10.1007/978-0-387-31439-6_690 | 2026-11-04 | Crossref metadata, see below |
| `10.1007_978-1-4614-7320-6_3-2.json` | https://api.crossref.org/works/10.1007/978-1-4614-7320-6_3-2 | 2026-11-04 | Crossref metadata, see below |
| `10.1007_978-1-4614-7320-6_660-1.json` | https://api.crossref.org/works/10.1007/978-1-4614-7320-6_660-1 | 2026-11-04 | Crossref metadata, see below |

Exact retrieval timestamps are in `sources.tsv`. SHA-256 values are in `checksums.sha256`.

Crossref rights statement: https://www.crossref.org/documentation/retrieve-metadata/rest-api/ (read 2026-11-04) says that most bibliographic metadata are facts not subject to copyright and may be used for any purpose; this is not a named license identifier. It also says some abstracts may be subject to copyright by publishers or authors, so abstracts are removed.

## How the sample was made

- `datasets/scripts/fetch-crossref-sample.sh` makes one REST API request per DOI in `datasets/scripts/lib/linked-set.sh`. Those are the DOIs of DBLP sample set L.
- Each response keeps the native envelope (`status`, `message-type`, `message-version`, `message`), with sorted keys.
- Removed fields:
  - `message.abstract`
  - `message.reference`
  - every object key matching `/e-?mail/i`
- No contact address was sent: `SCHOLARCHAIN_CONTACT_MAILTO` was unset.

## Privacy

Author entries hold real given and family names. None of the sampled entries carries an ORCID or an affiliation string. No email is kept.
