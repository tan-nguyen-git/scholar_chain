# Notes on retrieval-answer-v1 (benchmark 1.0.0), added 2026-11-23

This file is not part of the checksummed v1 set. It adds two validity caveats. It changes no v1 file, hash, or label.
It supplements threats 1 to 11 in `retrieval-answer-v1/README.md`.

12. Large author cliques inflate degree and bridge values. A DBLP work with many authors makes every author pair a coauthor edge.
    One such work gives each of its authors a high distinct-coauthor count and creates a dense clique. This raises the values behind
    `TOP_COLLABORATORS_WINDOW` (R5, distinct coauthors) and shapes the largest component and the articulation points behind
    `BRIDGE_RESEARCHERS` (R4) and the label-propagation communities of `COMMUNITY_OF` (R3). A high rank or bridge value may reflect
    one large consortium paper and not sustained collaboration. The benchmark applies no clique-size cap. This is a rule property,
    stated here as a caveat. It is not measured on the cohort in this file: the size of the effect was not computed.
13. The hash-chosen review sample may contain no abstain question. The review sample takes round(10 percent) of each template's questions
    by hash order (README, "Seed and selection rule"). Four of the 63 questions are `ABSTAIN_NO_EVIDENCE`, all in `COAUTHORS_OF`, and
    the sample is not stratified on `expected_outcome`. So the human spot-check may not exercise any abstention label.
    Observed on 2026-11-23 (read-only `python3 -I` count over `retrieval-answer-v1/review-sample.jsonl`): all 7 sampled
    questions have `expected_outcome` ANSWERED and none is an abstention. So the v1 review sample does not exercise the
    `ABSTAIN_NO_EVIDENCE` label at all. The human can add an abstain question to the review by hand, recorded in a new
    sheet, not by editing the v1 sample.
