# Work order 4: adversarial, leakage and cross-module contract tests (test-engineer), summary by the orchestrator

Agent-reported: test authoring COMPLETE; `sbt -batch check` exit 1 because one new test fails on a real defect. The agent did not change the test to pass.

## Files (tests/** only, 8 new files, 105 new tests)
- tests/contracts: ErBlockingParityContractSpec, HadoopJ06ToEntityResolutionContractSpec, ErDecisionProvenanceContractSpec, ReviewQueueTraceabilityContractSpec
- tests/adversarial: AdversarialErIdentitySpec, AdversarialErAdjudicationSpec, AdversarialErBlockingAndEvidenceSpec, ErLabelLeakageSpec

## Observed (orchestrator, own `sbt -batch check`, exit 1)
core 511, hadoop 143, entity-resolution 83, spark 2 passed. Cross-module: failures in the earlier in-progress run were test-engineer's work in progress; the agent's final run reports 213 run, 212 passed, 1 failed.

## Agent-reported failing test
AdversarialErIdentitySpec "name particles stay with the surname in the 'Surname, Given particle' written form": `"[]beethoven" did not equal "[van]beethoven"`.

## Findings
- F1 (entity-resolution-engineer, medium-low): `Normalize.parseName` comma form puts a trailing particle into given names ("Beethoven, Ludwig van" => `beethoven`; "Ludwig van Beethoven" => `vanbeethoven`), so the forms share no SURNAME_INITIAL block key. Effect on real data not measured.
- F2 (entity-resolution-engineer, low): `PolicyStore.score` returns NaN for NaN or infinite feature values; outcome fails safe (never ACCEPTED).
- F3 (observation): plain different ORCIDs yield REJECTED, not CONFLICT; contradictory-evidence forms yield CONFLICT. Human/ER decision if plain disagreement should be CONFLICT.
- F4 (observation): equal suffix-less DBLP labels are ACCEPTED by rule; the ER engineer's own unverified assumption, pinned by a test.

## Limits
- Leakage tests prove code/inputs carry no labels; they cannot prove no one hand-tuned on EVALUATION labels (reviewer disclosure).
- Cross-module tests take about 3-5 minutes inside check.
