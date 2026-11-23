# Retrieval and answer benchmark v1: review packet for the 7-row spot-check

Prepared 2026-11-23 by dataset-engineer (Phase 16, item 11b). READ-ONLY AID. This packet contains no label, no verdict, and no reviewer entry. `review-sheet-template.csv` is untouched and blank; fill a copy of it, not the template.

Sources: `datasets/benchmarks/retrieval-answer-v1/review-sample.jsonl` (the benchmark's answers), and `datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz` (author names exactly as written in the cohort `authors[].name`; matched names are shown in **bold**). Rules R1 to R5 are in `datasets/benchmarks/retrieval-answer-v1/README.md`, section "Templates and rules".

Sections titled "Records found by this packet" come from a read-only lookup (all cohort records whose author list contains the name, filtered by the window). They let you compare with the benchmark's key list. They are lookups, not verdicts. This file is not checksummed and is not part of version 1.

## Namesake note

Identity in this benchmark is the exact DBLP name string, including the DBLP homonym suffix (for example `Christian Schulz 0003`, `Peter Sanders 0001`, `Oscar Castillo 0001`). No entity resolution is applied. A person who publishes under two strings appears as two people, and two people can share one string where DBLP added no suffix. While checking, watch for a name whose records look like two different research areas (a namesake) and mark the namesake column on your copy of the sheet. A namesake is a benchmark flaw, not a system flaw (README, threat 3).

## 1. `BRIDGE_RESEARCHERS-dblp-10000-yearly-2014-002`

- Template: `BRIDGE_RESEARCHERS` (rule R4), graph `dblp-10000`, window `yearly-2014`
- Question: Which researchers act as bridges that connect otherwise separate groups in 2014?
- Benchmark answer: top bridges (articulation points of the window graph; 99 articulation points in total), value = researchers cut off from the largest remaining piece:
  - Kelly S. Hale: cut off 10
  - Robert S. Kennedy: cut off 9
  - Meredith B. Carroll: cut off 8
  - Roman Szewczyk: cut off 7
  - Vahid Dabbaghian: cut off 7
  - Vijay Kumar Mago: cut off 7
  - Daniele Peri: cut off 6
  - Gloria Martorella: cut off 6
  - Yutaka Hata: cut off 6
  - David L. Jones: cut off 5
  - Salvatore Gaglio: cut off 5

DBLP records to check: this template has no `relevant_works` (empty by design). Records of the top entry **Kelly S. Hale** in window `yearly-2014`, found by this packet:

- `reference/crc/CarrollJH14` | 2014 | Visual Perceptual Skills Training in Virtual Environments. | authors (3): Meredith B. Carroll; Matthew Johnston; **Kelly S. Hale**
- `reference/crc/HaleSSS14` | 2014 | Augmented Cognition for Virtual Environment Evaluation. | authors (4): **Kelly S. Hale**; Kay M. Stanney; Dylan Schmorrow; Lee W. Sciarini
- `reference/crc/StanneyHZ14` | 2014 | Virtual Environments in the Twenty-First Century. | authors (3): Kay M. Stanney; **Kelly S. Hale**; Michael Zyda
- `reference/crc/StanneyKH14` | 2014 | Virtual Environment Usage Protocols. | authors (3): Kay M. Stanney; Robert S. Kennedy; **Kelly S. Hale**

VERIFY. Can be checked by eye: the top bridge appears in the window records above, and some of his coauthors plausibly form a group that would be separated from the rest if Kelly S. Hale were removed (search the cohort for those coauthors in other 2014 records). Cannot be checked by eye: the full list of 99 articulation points, the cut-off counts, and the top-10-with-ties selection. They come from this generator's own articulation point rule R4 (README). Tier grades (3 >= 10, 2 >= 3, 1 otherwise) are arbitrary rule choices.

## 2. `COAUTHORS_OF-dblp-10000-yearly-2014-009`

- Template: `COAUTHORS_OF` (rule R1), graph `dblp-10000`, window `yearly-2014`
- Question: Who are the coauthors of Michael B. Gibilisco in 2014?
- Benchmark answer: 8 coauthors of **Michael B. Gibilisco**: Annie M. Gowen; Carly A. Goodman; John N. Mordeson; Karen E. Albert; Kelly Nelson Pook; Mark J. Wierman; Peter C. Casey; Terry D. Clark
- Graded labels (1 = one joint work, 2 = two, max 3): Annie M. Gowen=1; Carly A. Goodman=1; John N. Mordeson=2; Karen E. Albert=1; Kelly Nelson Pook=1; Mark J. Wierman=2; Peter C. Casey=1; Terry D. Clark=2

DBLP records to check (`relevant_works`):

- `series/sfsc/2014-315` | 2014 | Fuzzy Social Choice Theory | authors (6): **Michael B. Gibilisco**; Annie M. Gowen; Karen E. Albert; John N. Mordeson; Mark J. Wierman; Terry D. Clark
- `series/sfsc/2014-318` | 2014 | Fuzzy Social Choice Models - Explaining the Government Formation Process | authors (7): Peter C. Casey; **Michael B. Gibilisco**; Carly A. Goodman; Kelly Nelson Pook; John N. Mordeson; Mark J. Wierman; Terry D. Clark

Records found by this packet for **Michael B. Gibilisco** in window `yearly-2014` (compare with the list above):

- `series/sfsc/2014-315` | 2014 | Fuzzy Social Choice Theory | authors (6): **Michael B. Gibilisco**; Annie M. Gowen; Karen E. Albert; John N. Mordeson; Mark J. Wierman; Terry D. Clark
- `series/sfsc/2014-318` | 2014 | Fuzzy Social Choice Models - Explaining the Government Formation Process | authors (7): Peter C. Casey; **Michael B. Gibilisco**; Carly A. Goodman; Kelly Nelson Pook; John N. Mordeson; Mark J. Wierman; Terry D. Clark

VERIFY: the answer list equals the union of all authors other than Michael B. Gibilisco over the window records above, with no one missing and no one extra; each grade equals the number of window records shared with Michael B. Gibilisco (max 3); no further window record of Michael B. Gibilisco exists beyond the benchmark key list.

## 3. `COAUTHORS_OF-dblp-10000-yearly-2014-010`

- Template: `COAUTHORS_OF` (rule R1), graph `dblp-10000`, window `yearly-2014`
- Question: Who are the coauthors of Przemyslaw Dabek in 2014?
- Benchmark answer: 3 coauthors of **Przemyslaw Dabek**: Janusz Kacprzyk; Maciej Trojnacki; Zenon Hendzel
- Graded labels (1 = one joint work, 2 = two, max 3): Janusz Kacprzyk=1; Maciej Trojnacki=1; Zenon Hendzel=1

DBLP records to check (`relevant_works`):

- `series/asc/TrojnackiDKH14` | 2014 | Trajectory Tracking Control of a Four-Wheeled Mobile Robot with Yaw Rate Linear Controller. | authors (4): Maciej Trojnacki; **Przemyslaw Dabek**; Janusz Kacprzyk; Zenon Hendzel

Records found by this packet for **Przemyslaw Dabek** in window `yearly-2014` (compare with the list above):

- `series/asc/TrojnackiDKH14` | 2014 | Trajectory Tracking Control of a Four-Wheeled Mobile Robot with Yaw Rate Linear Controller. | authors (4): Maciej Trojnacki; **Przemyslaw Dabek**; Janusz Kacprzyk; Zenon Hendzel

VERIFY: the answer list equals the union of all authors other than Przemyslaw Dabek over the window records above, with no one missing and no one extra; each grade equals the number of window records shared with Przemyslaw Dabek (max 3); no further window record of Przemyslaw Dabek exists beyond the benchmark key list.

## 4. `COMMUNITY_OF-dblp-10000-yearly-2014-005`

- Template: `COMMUNITY_OF` (rule R3), graph `dblp-10000`, window `yearly-2014`
- Question: Which researchers are in the same collaboration community as Andrea Kappes in 2014?
- Benchmark answer: community of **Andrea Kappes**, 6 members, lpa_converged=True: Andrea Kappes; Christian Schulz 0003; David A. Bader; Dorothea Wagner; Henning Meyerhenke; Peter Sanders 0001
- Graded labels (2 = direct coauthor of Andrea Kappes, 1 = other member): Christian Schulz 0003=2; David A. Bader=2; Dorothea Wagner=2; Henning Meyerhenke=2; Peter Sanders 0001=2

DBLP records to check (`relevant_works`):

- `reference/snam/BaderMS0KW14` | 2014 | Benchmarking for Graph Clustering and Partitioning. | authors (6): **David A. Bader**; **Henning Meyerhenke**; **Peter Sanders 0001**; **Christian Schulz 0003**; **Andrea Kappes**; **Dorothea Wagner**

All window records (`yearly-2014`) containing any community member, found by this packet:

- `reference/snam/BaderMS0KW14` | 2014 | Benchmarking for Graph Clustering and Partitioning. | authors (6): **David A. Bader**; **Henning Meyerhenke**; **Peter Sanders 0001**; **Christian Schulz 0003**; **Andrea Kappes**; **Dorothea Wagner**

VERIFY. Can be checked by eye: members share window records with each other (the group is connected through the records shown); the grade-2 members are authors of records shared with Andrea Kappes; no outside name co-occurs with members in a way that makes the group obviously larger or split. Cannot be checked by eye: that this is THE community. It is the output of this generator's own deterministic weighted label propagation (README rule R3), not a ground truth and not the Spark algorithm. Do not re-run label propagation by hand.

## 5. `SHORTEST_PATH-dblp-10000-all-003`

- Template: `SHORTEST_PATH` (rule R2), graph `dblp-10000`, window `all`
- Question: What is the shortest collaboration path between Cristina Carmona-Duarte and Mauro N. Maldonato in the whole cohort?
- Benchmark answer: 4 hops, 1 shortest path(s), paths_truncated=False
  - Cristina Carmona-Duarte -> Pedro Gómez-Vilda -> Jirí Mekyska -> Marcos Faúndez-Zanuy -> Mauro N. Maldonato
- Graded labels (2 = on every shortest path, 1 = on some): Jirí Mekyska=2; Marcos Faúndez-Zanuy=2; Pedro Gómez-Vilda=2

DBLP records to check (`relevant_works`):

- `series/sist/CapuanoCSMFE18` | 2018 | Effects of Gender and Luminance Backgrounds on the Recognition of Neutral Facial Expressions. | authors (6): Vincenzo Capuano; Gennaro Cordasco; Filomena Scibelli; **Mauro N. Maldonato**; **Marcos Faúndez-Zanuy**; Anna Esposito
- `series/sist/Carmona-DuarteADFVP16` | 2016 | Kinematic Modelling of Dipthong Articulation. | authors (6): **Cristina Carmona-Duarte**; Jesús B. Alonso; Moisés Díaz; Miguel A. Ferrer; **Pedro Gómez-Vilda**; Réjean Plamondon
- `series/sist/Faundez-ZanuySMASPGSRCSR15` | 2015 | A Multimodal Approach for Parkinson Disease Analysis. | authors (12): **Marcos Faúndez-Zanuy**; Antonio Satué-Villar; **Jirí Mekyska**; Viridiana Arreola; Pilar Sanz; Carles Paul; Luis Guirao; Mateu Serra; Laia Rofes; Pere Clavé; Enric Sesa-Nogueras; Josep Roure
- `series/sist/Gomez-RodellarMMPMV20` | 2020 | Performance of Articulation Kinetic Distributions Vs MFCCs in Parkinson's Detection from Vowel Utterances. | authors (6): Andrés Gómez-Rodellar; Agustín Álvarez-Marquina; **Jirí Mekyska**; Daniel Palacios-Alonso; Djamila Meghraoui; **Pedro Gómez-Vilda**
- `series/sist/IpinaSFAOCSMC16` | 2016 | Advances in a Multimodal Approach for Dysphagia Analysis Based on Automatic Voice Analysis. | authors (9): Karmele López de Ipiña; Antonio Satué-Villar; **Marcos Faúndez-Zanuy**; Viridiana Arreola; Omar Ortega; Pere Clavé; M. Pilar Sanz-Cartagena; **Jirí Mekyska**; Pilar M. Calvo
- `series/sist/MekyskaSGMRFI16` | 2016 | Perceptual Features as Markers of Parkinson's Disease: The Issue of Clinical Interpretability. | authors (7): **Jirí Mekyska**; Zdenek Smékal; Zoltan Galaz; Zdenek Mzourek; Irena Rektorová; **Marcos Faúndez-Zanuy**; Karmele López de Ipiña

All window records of endpoint **Cristina Carmona-Duarte** (to judge whether a shorter route exists; window `all`):

- `series/sist/Carmona-DuarteADFVP16` | 2016 | Kinematic Modelling of Dipthong Articulation. | authors (6): **Cristina Carmona-Duarte**; Jesús B. Alonso; Moisés Díaz; Miguel A. Ferrer; **Pedro Gómez-Vilda**; Réjean Plamondon

All window records of endpoint **Mauro N. Maldonato** (to judge whether a shorter route exists; window `all`):

- `series/isrl/MaldonatoD16` | 2016 | Adaptive and Evolutive Algorithms: A Natural Logic for Artificial Mind. | authors (2): **Mauro N. Maldonato**; Silvia Dell'Orco
- `series/sist/CapuanoCSMFE18` | 2018 | Effects of Gender and Luminance Backgrounds on the Recognition of Neutral Facial Expressions. | authors (6): Vincenzo Capuano; Gennaro Cordasco; Filomena Scibelli; **Mauro N. Maldonato**; **Marcos Faúndez-Zanuy**; Anna Esposito
- `series/sist/DellOrcoSPBEEBM20` | 2020 | Decision-Making Styles in an Evolutionary Perspective. | authors (8): Silvia Dell'Orco; Raffaele Sperandeo; Ciro Punzo; Mario Bottone; Anna Esposito; Antonietta Maria Esposito; Vincenzo Bochicchio; **Mauro N. Maldonato**
- `series/sist/EspositoCAETMVBC20` | 2020 | Seniors' Appreciation of Humanoid Robots. | authors (9): Anna Esposito; Marialucia Cuciniello; Terry Amorese; Antonietta Maria Esposito; Alda Troncone; **Mauro N. Maldonato**; Carl Vogel; Nikolaos G. Bourbakis; Gennaro Cordasco
- `series/sist/EspositoELMV16` | 2016 | On the Significance of Speech Pauses in Depressive Disorders: Results on Read and Spontaneous Narratives. | authors (5): Anna Esposito; Antonietta Maria Esposito; Laurence Likforman-Sulem; **Mauro N. Maldonato**; Alessandro Vinciarelli
- `series/sist/EspositoESMV19` | 2019 | Age and Culture Effects on the Ability to Decode Affect Bursts. | authors (5): Anna Esposito; Antonietta Maria Esposito; Filomena Scibelli; **Mauro N. Maldonato**; Carl Vogel
- `series/sist/IennacoSMMMCDM20` | 2020 | From "Mind and Body" to "Mind in Body": A Research Approach for a Description of Personality as a Functional Unit of Thoughts, Behaviours and Affective States. | authors (8): Daniela Iennaco; Raffaele Sperandeo; Lucia Luciana Mosca; Martina Messina; Enrico Moretto; Valeria Cioffi; Silvia Dell'Orco; **Mauro N. Maldonato**
- `series/sist/MaldonatoDS18` | 2018 | When Intuitive Decisions Making, Based on Expertise, May Deliver Better Results than a Rational, Deliberate Approach. | authors (3): **Mauro N. Maldonato**; Silvia Dell'Orco; Raffaele Sperandeo
- `series/sist/MaldonatoSEPD20` | 2020 | Exploring the Relationship Between Attention and Awareness. Neurophenomenology of the Centroencephalic Space of Functional Integration. | authors (5): **Mauro N. Maldonato**; Raffaele Sperandeo; Anna Esposito; Ciro Punzo; Silvia Dell'Orco
- `series/sist/MaldonatoV18` | 2018 | Artificial Entities or Moral Agents? How AI is Changing Human Evolution. | authors (2): **Mauro N. Maldonato**; Paolo Valerio
- `series/sist/MaldonatoVSEVSMD20` | 2020 | The Unaware Brain: The Role of the Interconnected Modal Matrices in the Centrencephalic Space of Functional Integration. | authors (8): **Mauro N. Maldonato**; Paolo Valerio; Raffaele Sperandeo; Antonietta Maria Esposito; Roberto Vitelli; Cristiano Scandurra; Benedetta Muzii; Silvia Dell'Orco
- `series/sist/MendirattaSECLMVE18` | 2018 | Automatic Detection of Depressive States from Speech. | authors (8): Aditi Mendiratta; Filomena Scibelli; Antonietta Maria Esposito; Vincenzo Capuano; Laurence Likforman-Sulem; **Mauro N. Maldonato**; Alessandro Vinciarelli; Anna Esposito
- `series/sist/SarnoSLFMDM20` | 2020 | To the Roots of the Sense of Self: Proposals for a Study on the Emergence of Body Awareness in Early Infancy Through a Deep Learning Method. | authors (7): Alfonso Davide Di Sarno; Raffaele Sperandeo; Giuseppina Di Leva; Irene Fabbricino; Enrico Moretto; Silvia Dell'Orco; **Mauro N. Maldonato**

VERIFY: for each consecutive pair in each path, a shown record has both names in its author list; the path starts at Cristina Carmona-Duarte and ends at Mauro N. Maldonato. For "no shorter path": from the endpoint records, check that no coauthor of Cristina Carmona-Duarte is also a coauthor of Mauro N. Maldonato (that would give 2 hops), and that no shown record joins a name nearer Cristina Carmona-Duarte to a name nearer Mauro N. Maldonato that skips an intermediate. Full minimality over the whole graph cannot be proven by eye, only what the shown records support. Where there are 2 paths, check both are valid; a name on both paths has grade 2, otherwise 1.

## 6. `SHORTEST_PATH-dblp-10000-range-2015-2018-012`

- Template: `SHORTEST_PATH` (rule R2), graph `dblp-10000`, window `range-2015-2018`
- Question: What is the shortest collaboration path between Bilal Gonen and Anna Esposito between 2015 and 2018?
- Benchmark answer: 3 hops, 2 shortest path(s), paths_truncated=False
  - Bilal Gonen -> Alfred Zimmermann -> Lakhmi C. Jain -> Anna Esposito
  - Bilal Gonen -> Eman El-Sheikh -> Lakhmi C. Jain -> Anna Esposito
- Graded labels (2 = on every shortest path, 1 = on some): Alfred Zimmermann=1; Eman El-Sheikh=1; Lakhmi C. Jain=2

DBLP records to check (`relevant_works`):

- `series/isrl/El-SheikhZJ16` | 2016 | Evolution of Service-Oriented and Enterprise Architectures: An Introduction. | authors (3): **Eman El-Sheikh**; **Alfred Zimmermann**; **Lakhmi C. Jain**
- `series/isrl/EspositoJ16` | 2016 | Modeling Social Signals and Contexts in Robotic Socially Believable Behaving Systems. | authors (2): **Anna Esposito**; **Lakhmi C. Jain**
- `series/isrl/EspositoJ16a` | 2016 | Modeling Emotions in Robotic Socially Believable Behaving Systems. | authors (2): **Anna Esposito**; **Lakhmi C. Jain**
- `series/isrl/WildeGEZ16` | 2016 | Approaches to the Evolution of SOA Systems. | authors (4): Norman Wilde; **Bilal Gonen**; **Eman El-Sheikh**; **Alfred Zimmermann**

All window records of endpoint **Bilal Gonen** (to judge whether a shorter route exists; window `range-2015-2018`):

- `series/isrl/WildeGEZ16` | 2016 | Approaches to the Evolution of SOA Systems. | authors (4): Norman Wilde; **Bilal Gonen**; **Eman El-Sheikh**; **Alfred Zimmermann**

All window records of endpoint **Anna Esposito** (to judge whether a shorter route exists; window `range-2015-2018`):

- `series/isrl/EspositoJ16` | 2016 | Modeling Social Signals and Contexts in Robotic Socially Believable Behaving Systems. | authors (2): **Anna Esposito**; **Lakhmi C. Jain**
- `series/isrl/EspositoJ16a` | 2016 | Modeling Emotions in Robotic Socially Believable Behaving Systems. | authors (2): **Anna Esposito**; **Lakhmi C. Jain**
- `series/sist/CapuanoCSMFE18` | 2018 | Effects of Gender and Luminance Backgrounds on the Recognition of Neutral Facial Expressions. | authors (6): Vincenzo Capuano; Gennaro Cordasco; Filomena Scibelli; Mauro N. Maldonato; Marcos Faúndez-Zanuy; **Anna Esposito**
- `series/sist/EspositoBM15` | 2015 | Recent Advances of Neural Networks Models and Applications: An Introduction. | authors (3): **Anna Esposito**; Simone Bassis; Francesco Carlo Morabito
- `series/sist/EspositoBMP16` | 2016 | Some Notes on Computational and Theoretical Issues in Artificial Intelligence and Machine Learning. | authors (4): **Anna Esposito**; Simone Bassis; Francesco Carlo Morabito; Eros Pasero
- `series/sist/EspositoELMV16` | 2016 | On the Significance of Speech Pauses in Depressive Disorders: Results on Read and Spontaneous Narratives. | authors (5): **Anna Esposito**; Antonietta Maria Esposito; Laurence Likforman-Sulem; Mauro N. Maldonato; Alessandro Vinciarelli
- `series/sist/EspositoFECDSM16` | 2016 | Recent Advances in Nonlinear Speech Processing: Directions and Challenges. | authors (7): **Anna Esposito**; Marcos Faúndez-Zanuy; Antonietta Maria Esposito; Gennaro Cordasco; Thomas Drugman; Jordi Solé-Casals; Francesco Carlo Morabito
- `series/sist/EspositoFMP18` | 2018 | Redefining Information Processing Through Neural Computing Models. | authors (4): **Anna Esposito**; Marcos Faúndez-Zanuy; Francesco Carlo Morabito; Eros Pasero
- `series/sist/EspositoPT15` | 2015 | Effects of Narrative Identities and Attachment Style on the Individual's Ability to Categorize Emotional Voices. | authors (3): **Anna Esposito**; Davide Palumbo; Alda Troncone
- `series/sist/EspositoSV16` | 2016 | A Pilot Study on the Decoding of Dynamic Emotional Expressions in Major Depressive Disorder. | authors (3): **Anna Esposito**; Filomena Scibelli; Alessandro Vinciarelli
- `series/sist/KissTSEV16` | 2016 | Language Independent Detection Possibilities of Depression by Speech. | authors (5): Gábor Kiss; Miklós Gábriel Tulics; Dávid Sztahó; **Anna Esposito**; Klára Vicsi
- `series/sist/Likforman-SulemEFC15` | 2015 | Extracting Style and Emotion from Handwriting. | authors (4): Laurence Likforman-Sulem; **Anna Esposito**; Marcos Faúndez-Zanuy; Stéphan Clémençon
- `series/sist/MendirattaSECLMVE18` | 2018 | Automatic Detection of Depressive States from Speech. | authors (8): Aditi Mendiratta; Filomena Scibelli; Antonietta Maria Esposito; Vincenzo Capuano; Laurence Likforman-Sulem; Mauro N. Maldonato; Alessandro Vinciarelli; **Anna Esposito**
- `series/sist/SperandeoEMD16` | 2016 | Analyzing Correlations Between Personality Disorders and Frontal Functions: A Pilot Study. | authors (4): Raffaele Sperandeo; **Anna Esposito**; Mauro Maldonato; Silvia Dell'Orco

VERIFY: for each consecutive pair in each path, a shown record has both names in its author list; the path starts at Bilal Gonen and ends at Anna Esposito. For "no shorter path": from the endpoint records, check that no coauthor of Bilal Gonen is also a coauthor of Anna Esposito (that would give 2 hops), and that no shown record joins a name nearer Bilal Gonen to a name nearer Anna Esposito that skips an intermediate. Full minimality over the whole graph cannot be proven by eye, only what the shown records support. Where there are 2 paths, check both are valid; a name on both paths has grade 2, otherwise 1.

## 7. `TOP_COLLABORATORS_WINDOW-dblp-10000-all-001`

- Template: `TOP_COLLABORATORS_WINDOW` (rule R5), graph `dblp-10000`, window `all`
- Question: Which researchers had the most distinct coauthors in the whole cohort?
- Benchmark answer: top 12 by distinct coauthors, window `all`:
  - rank 1: Satoshi Tadokoro, 136 distinct coauthors
  - rank 2: Akina Yamamoto, 50 distinct coauthors
  - rank 2: Kiyohiro Hioki, 50 distinct coauthors
  - rank 2: Koichi Suzumori, 50 distinct coauthors
  - rank 5: Oscar Castillo 0001, 45 distinct coauthors
  - rank 6: Kenjiro Tadakuma, 41 distinct coauthors
  - rank 7: Antonietta Maria Esposito, 38 distinct coauthors
  - rank 7: Jacek Rak, 38 distinct coauthors
  - rank 7: Tuncer I. Ören, 38 distinct coauthors
  - rank 10: Hikaru Nagano, 37 distinct coauthors
  - rank 10: Marcos Faúndez-Zanuy, 37 distinct coauthors
  - rank 10: Masashi Konyo, 37 distinct coauthors

DBLP records to check: `relevant_works` has 96 keys, too many to read. Spot-check instead (lookups by this packet over all 10,000 cohort records, window `all`):

| Name | Benchmark count | Packet recount of distinct coauthors | Records containing the name |
|---|---|---|---|
| Satoshi Tadokoro | 136 | 136 | 12 |
| Akina Yamamoto | 50 | 50 | 2 |
| Kiyohiro Hioki | 50 | 50 | 2 |
| Koichi Suzumori | 50 | 50 | 2 |
| Oscar Castillo 0001 | 45 | 45 | 35 |
| Kenjiro Tadakuma | 41 | 41 | 2 |
| Antonietta Maria Esposito | 38 | 38 | 12 |
| Jacek Rak | 38 | 38 | 9 |
| Tuncer I. Ören | 38 | 38 | 13 |
| Hikaru Nagano | 37 | 37 | 2 |
| Marcos Faúndez-Zanuy | 37 | 37 | 16 |
| Masashi Konyo | 37 | 37 | 2 |

Coauthors of the top entry **Satoshi Tadokoro** as found by this packet (136 names, sorted):

Adam Jacoff; Ahmad Athif Mohd Faudzi; Akina Yamamoto; Akio Namiki; Alexander Kleiner; Atsuo Takanishi; Atsushi Yamashita; Aydan M. Erkmen; Ayumi Shinohara; Daisuke Kondo; Daniele Nardi; Diptarama Hendrian; Eisuke Ito; Eri Nakahara; Fumio Kanehiro; Fumitoshi Matsuno; Genya Ishigami; Hajime Asama; Hao Liu 0016; Haruhisa Kawasaki; Harutsugu Mizui; Hayato Osaki; Hikaru Nagano; Hiroaki Naganuma; Hiroki Igarashi; Hiroshi G. Okuno; Hiroshi Tokutake; Hiroshi Yoshinada; Hiroyuki Nabae; Hiroyuki Nishinoma; Howie Choset; Kaizaburo Chubachi; Kanta Shimizu; Katsuhito Nakashima; Katsutoshi Itoyama; Kazu Ito; Kazuhiro Nakadai; Kazunori Ohno; Kazushi Ikeda; Kazuyoshi Wada; Keiji Nagatani; Keita Kurashiki; Kenji Hashimoto; Kenjiro Tadakuma; Kenzo Nonami; Kimitoshi Yamazaki; Kiyohiro Hioki; Kiyoshi Inoue; Kohei Yamaguchi; Koichi Suzumori; Koichi Yonezawa; Kotaro Hoshiba; Makoto Kumon; Masahiro Fujita; Masashi Konyo; Masataka Fuchida; Masatoshi Okutomi; Masayuki Tanaka 0001; Miho Nagasawa; Mizuki Nakajima; Morizo Hemmi; Motoyasu Tanaka; Naoki Wakisaka; Naoyuki Kubota; Naoyuki Takesue; Norihisa Seno; Noritaka Sato; Paolo Fiorini; Raymond Sheh; Robin R. Murphy; Ryo Sakurai; Ryo Yoshinaka; Ryu Wakimoto; Ryunosuke Hamada; Ryusuke Morita; Ryusuke Noda; Sang-Ho Hyon; Satoko Matsubara; Satoshi Ashizawa; Satoshi Kobayashi; Satoshi Suzuki; Seiga Kiribayashi; Shigeru Sunada; Shingo Ohno; Shingo Ozaki; Shinichiro Nakaoka; Shoki Ofuji; Shota Asao; Shu Ishikawa; Shumpei Yamaguchi; Solvi Arnold; Sumihito Tanimoto; Takahiro Endo; Takahiro Ukida; Takashi Matsuzawa; Takashi Shibata 0001; Takatomi Kubo; Takayuki Okatani; Takefumi Kanda; Takefumi Kikusui; Takeo Oomichi; Takeshi Takaki; Takeshi Tokuyama; Tatsuki Miura; Tatsuya Hoshi; Tatsuya Takemori; Tetsushi Kamegawa; Tetsuya Kimura; Tetsuya Mouri; Tohru Ide; Tomofumi Fujiwara; Tomomichi Sugihara; Toru Ide; Toshi Takamori; Toshiro Houshi; Toshitaka Yamakawa; Toshiyuki Nakata 0002; Wei Qi; Xiao Sun 0005; Xixun Wang; Yang Liu 0126; Yasuaki Konishi; Yasutada Tanabe; Yasuyoshi Yokokohji; Yohta Yamamoto; Yoko Sasaki; Yoshiaki Bando; Yoshiharu Hirota; Yoshio Murao; Yosuke Suzuki; Yu Yamauchi; Yudai Hasumi; Yuichi Ambe; Yuichiro Toda; Yuki Maruno; Yuki Taniai

First 5 of his records, as a sample:

- `reference/robo/MurphyTK16` | 2016 | Disaster Robotics. | authors (3): Robin R. Murphy; **Satoshi Tadokoro**; Alexander Kleiner
- `reference/robo/MurphyTNJFCE08` | 2008 | Search and Rescue Robotics. | authors (7): Robin R. Murphy; **Satoshi Tadokoro**; Daniele Nardi; Adam Jacoff; Paolo Fiorini; Howie Choset; Aydan M. Erkmen
- `series/star/HashimotoMSFWKSEMKTTWMKNLTT19` | 2019 | WAREC-1 - A Four-Limbed Robot with Advanced Locomotion and Manipulation Capabilities. | authors (19): Kenji Hashimoto; Takashi Matsuzawa; Xiao Sun 0005; Tomofumi Fujiwara; Xixun Wang; Yasuaki Konishi; Noritaka Sato; Takahiro Endo; Fumitoshi Matsuno; Naoyuki Kubota; Yuichiro Toda; Naoyuki Takesue; Kazuyoshi Wada; Tetsuya Mouri; Haruhisa Kawasaki; Akio Namiki; Yang Liu 0126; Atsuo Takanishi; **Satoshi Tadokoro**
- `series/star/KanehiroNSWIOT19` | 2019 | Simulator for Disaster Response Robotics. | authors (7): Fumio Kanehiro; Shinichiro Nakaoka; Tomomichi Sugihara; Naoki Wakisaka; Genya Ishigami; Shingo Ozaki; **Satoshi Tadokoro**
- `series/star/KimuraTSMIHHT19` | 2019 | Field Evaluation and Safety Management of ImPACT Tough Robotics Challenge. | authors (8): Tetsuya Kimura; Toshi Takamori; Raymond Sheh; Yoshio Murao; Hiroki Igarashi; Yudai Hasumi; Toshiro Houshi; **Satoshi Tadokoro**

VERIFY (spot-check): confirm the top entry's distinct coauthor count: the list above should hold the benchmark's number of names, and a repeated person under two spellings or suffixes would be an identity issue, not a count error. Optionally spot-check one more table row. All 96 relevant works cannot be read. Rank and tie handling (competition ranking, top 10 with ties at the 10th value) is rule R5 (README); tiers 3/2/1 are arbitrary.

## What is left for the human

Copy `datasets/benchmarks/retrieval-answer-v1/review-sheet-template.csv` to a new file outside the v1 directory and fill the columns to the right of `dblp_keys_to_check` for each of the 7 rows. This packet records no answer for any column.
