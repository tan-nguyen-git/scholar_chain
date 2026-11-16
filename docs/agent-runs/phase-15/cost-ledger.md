# Phase 15 cost ledger (running record)

Assembled by the orchestrator on 2026-11-16 at the human's request ("add this to the spending report"). It is a working record for the final report (Phase 15 step 7). Every figure is **reported** by the human from a screenshot or chat message. No agent observed a billing page. Nothing here is verified against an invoice.

## Rule that applies (professor's reply, pasted by the human 2026-11-16)

The USD 25 limit applies to the actual cost of cloud services and external APIs, **including usage covered by AWS credits**. Credits offset what is paid but do not raise the allowed consumption. Track usage cost before credits, and actual charges, per provider (AWS, Anthropic, Voyage), then the combined total. AWS billing is delayed, so a displayed USD 0 does not prove nothing was consumed.

## Provider readings

| Provider | Reading | Date | Source | Notes |
|---|---|---|---|---|
| AWS | Month-to-date USD 0.00, forecast "Pending", amount due USD 0.00, credits available USD 140.00, project limit USD 20.00 | 2026-11-16 (earlier reading) | Human screenshot of `settings.aws.com/billing` | Billing lag. Not a proof of zero consumption |
| AWS | Month-to-date **USD 0.04**, month-end forecast **USD 5.73**, amount due USD 0.00, credits available USD 140.00, project "Building Things" within the USD 20.00 limit | 2026-11-16 (later reading, time not recorded) | Human screenshot of the same page | Reading as gross (before credits) is the orchestrator's inference: month-to-date is nonzero while amount due is zero. Not confirmed. The forecast is an extrapolation from very little data |
| Anthropic | USD 0.00, no usage | 2026-11-16 | Human statement ("the api key isn't ready, it also cost 0") | The key is not stored yet. No agent made a live call to the Anthropic API (the adapters were tested with fakes only) |
| Voyage | USD 0.00, free tier | 2026-11-16 | Human statement ("i use voyage free tier") | Token count NOT yet recorded. Needed for "USD 0 with its usage". No agent made a live Voyage call |

## What is running or deployed (observed by the orchestrator, read-only AWS calls, 2026-11-16)

ECS service desired count 0 (running 0), no active EMR clusters, no Neptune clusters, the two SQS queues exist. The standing cost of the deployed environment (135 resources reported applied) is therefore not compute. The driver of the USD 0.04 reading is **not identified**. Likely candidates (assumption, not observed): KMS keys, Secrets Manager records, S3, the ECR image.

## Open items

- Identify the cost drivers: AWS "Inspect costs" (Cost Explorer) grouped by service, charge type usage (before credits). Not done.
- Confirm whether the month-to-date figure is before or after credits.
- Record the Voyage token count from its usage page.
- Recheck the AWS figures after a day (billing lag).
- Combined total so far (reported, gross reading): AWS 0.04 + Anthropic 0.00 + Voyage 0.00 = **USD 0.04** of the USD 25 limit. Forecast, not a measurement: AWS about USD 5.73 for the month at current standing cost.
- Every later run (EMR, Neptune, Anthropic, Voyage) adds a row here with its start time, end time, resource, and cost estimate before the run and the reading after.
