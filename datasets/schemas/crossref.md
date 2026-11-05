# Crossref schema notes (observed)

Source: `datasets/samples/crossref/*.json`. These are 5 REST API `works/<doi>` responses, field-reduced: `abstract`, `reference`, and email keys are removed.

Every field below was observed in those files, and each example value is copied from them. The envelope is `{"status": "ok", "message-type": "work", "message-version": "1.0.0", "message": {...}}`.

Observed `message` keys, the union over the 5 files: `DOI`, `ISBN`, `URL`, `assertion`, `author`, `container-title`, `content-domain`, `created`, `deposited`, `indexed`, `is-referenced-by-count`, `isbn-type`, `issued`, `language`, `license`, `link`, `member`, `original-title`, `page`, `prefix`, `published`, `published-online`, `published-print`, `publisher`, `publisher-location`, `reference-count`, `references-count`, `relation`, `resource`, `score`, `short-container-title`, `short-title`, `source`, `subject`, `subtitle`, `title`, `type`, `update-policy`.

Observed `author[]` keys: `affiliation`, `family`, `given`, `role`, `sequence`.

None of the 5 files has an author `ORCID` or a non-empty `affiliation`. So `ORCID` and the affiliation contents are not described here.

| Observed field | Example from the sample | Core contract field it feeds | Linkage key |
|---|---|---|---|
| `message.DOI` | `10.1007/978-1-4614-7320-6_3-2` | `WorkRecord.doi` (normalized); `WorkRecord.workId = StableIds.doiWorkId(DOI)` when no dblp key applies; `SourceRef.recordId` | `doi` |
| `message.title[0]` | `Central Vestibular Signal Processing` | `WorkRecord.title`, `WorkRecord.normalizedTitle` | `title` |
| `message.container-title[0]` | `Encyclopedia of Computational Neuroscience` | `Venue.name` | `container_title` |
| `message.issued.date-parts[0][0]` | `2013` | `WorkRecord.year` | `issued_year` |
| `message.published-online.date-parts[0]` | `[2014, 2, 6]` | none (the date differs from `issued`) | - |
| `message.type` | `book-chapter` | none (Venue type is not derived here) | - |
| `message.author[].given` | `Rebecca` | `AuthorMention.rawName` (given + family) | `author_given` |
| `message.author[].family` | `Lim` | `AuthorMention.rawName` | `author_family` |
| `message.author[].sequence` | `first` / `additional` | `AuthorMention.position` (with array order) | `author_sequence` |
| `message.author[].role[]` | `{"role": "author", "vocabulary": "crossref"}` | none | - |
| `message.ISBN[]` | `9781461473206` | `Venue.externalIds` (candidate) | `isbn` |
| `message.publisher` | `Springer New York` | none | - |
| `message.page` | `1-4` | none | - |
| `message.member`, `message.prefix` | `297`, `10.1007` | none | - |
| `message.URL` | `https://doi.org/10.1007/978-1-4614-7320-6_3-2` | none (same as DOI) | - |
| `message.license[].URL` | `http://www.springer.com/tdm` | none (content license of the publisher's text, not the metadata license) | - |
| `message.indexed.date-time` | `2025-03-27T21:24:34Z` | none (volatile) | - |
| `message.is-referenced-by-count` | `0` | none (volatile) | - |

Observations that matter downstream:

- Crossref gives `issued` 2013 for `10.1007/978-1-4614-7320-6_3-2`, while dblp gives 2014.
- Author order comes from array order plus `sequence`. Only the first author is marked `first`.
- `indexed`, `deposited`, and `is-referenced-by-count` change over time. A re-fetch therefore changes the file's SHA-256, and the script reports that as FAILED.
