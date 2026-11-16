# Phase 14 human decisions

Owner: the human architect. This file was **assembled by the orchestrator at the human's request** ("assemble all the doc needed like human decision, report etc", 2026-11-16) from the human's own chat messages in the orchestrator session. Every quoted line is the human's. Anything under "Orchestrator's reading" is the orchestrator's interpretation, not a statement by the human. The ratification statement at the end is **blank**. The human fills it, or edits anything here, if it does not match what they decided.

## Gates the human performed or approved

| Gate | Human's words (chat) | What it covered | Observed by an agent? |
|---|---|---|---|
| Plan review and apply | "Apply by hand" | The human reviewed the b0107b5 plan (sha256 `acedd2c035c3eb52195da2ab03e411088e196f9980cef9590820696f9ecab64a`) and ran `terraform apply` themselves | No |
| Apply result | "Apply complete" | The human's report of the apply result | No. The terminal the orchestrator could read showed only an empty prompt |
| Image push | "Yes, push image" | Approval of the `deploy.sh --stage release` run for that plan only. No scale-up | No |
| Release run | "Run deploy.sh myself", then the pasted lines ending `SCHOLARCHAIN RESULT deploy.sh OK exit=0 stage=release sha=b0107b54406217de8a3f2dd7011b48b22548dcab` | The human ran the release stage in their own terminal with the account variable set | No. Output as pasted by the human |
| Admin-profile plan | "Yes, use admin" | One plan-only run of `plan.sh` with the admin profile, to clear the readonly 403. No apply, no policy change | The agent ran it (`reports/09`) |
| Drift handling | "fix all the remain proplem unless it require ou to do task 15" (sic) | Authorised the orchestrator to fix what agents could. Read by the orchestrator as "except what only the human can do" | n/a |
| Open items | "all recommanded" (sic) | See below | n/a |

## "all recommanded" (sic)

The reply followed the orchestrator's message listing four open items. The orchestrator's reading, as recorded in the deployment record and `reports/10` and `reports/12`:

| # | Item | Recommendation the orchestrator read as accepted |
|---|---|---|
| 1 | Account check (`TF_VAR_allowed_account_ids` unset in the smoke test) | Accepted as a recorded limit |
| 2 | Readonly profile `s3vectors:ListTagsForResource` gap | No change to the readonly policy |
| 3 | Image-tag pin to HEAD | Accepted as an artifact. Plans from b4412d8 and 89b1ea5 are not approved for apply |
| 4 | 135-resource total | Accepted as unconfirmed |
| 5 | Rollback target (previous release SHA UNKNOWN) | Accepted for this first release |
| 6 | S16 end state | "Infrastructure up, image pushed, service not running" |

Caveat from the independent review (`reports/11`, finding 2): the human's reply is the only statement from them. Item 3's restriction on applying the two later plans was the orchestrator's recommendation. The human has not confirmed it item by item. Treating those plans as not approved remains the safe reading. **The human should confirm or change any row above.**

## Still pending the human

| # | Item | Notes |
|---|---|---|
| a | Ruling on `docs/agents.md` section 16 rule 4: does deploy-engineer's Edit-tool append after the D9 block count as getting around the block? | **Ruled by the human architect, 2026-11-16, in chat: "Not a breach".** Written here by the orchestrator at the human's request, quoting the human's words. The human gave no reason. The facts are in `repairs.md` row 4. The block looked like a text-match false positive (section 14). No agent ruled |
| b | Fill the three Secrets Manager records (`scholarchain-course/anthropic-api-key`, `voyage-api-key`, `services-query-token`) | Only the human can. As of 2026-11-16 the human filled `voyage-api-key` and `services-query-token` (each shows a current version in the human's `describe-secret` output). `anthropic-api-key` is still empty, waiting on the key (about a week, per the human). `services_desired_count` stays 0 until then |
| c | Any scale-up | Needs a cost estimate and the human's approval. There is no ingress, so an HTTP check needs a change first |
| d | The three ECR entries (one tagged, two untagged) | Checked read-only on 2026-11-16: the untagged entries are an attestation manifest and an image config entry, pushed in the same second as the tagged OCI image index (`evidence-index.md`). The orchestrator reads them as parts of the tagged image and recommends accepting them. Deleting them by hand could damage the tagged image, and no cleanup was done. **Confirmed by the human architect, 2026-11-16, in chat: "Yes, accept"** (accept the three entries, no cleanup). Written here by the orchestrator at the human's request, quoting the human's words |
| e | AWS account upgraded to the Paid plan with a USD 20 monthly limit | Done by the human on 2026-11-16 (reported, screenshots). Effects on credits and on the USD 25 class cap are an open question to the professor |
| f | Phase 15 scope | The human plans on the classmate's approved reductions for now. The professor has not confirmed them for this project. Reply pending |

## Ratification statement

The human architect entered "Approved" and the date 2026-11-16 below (this line replaces the earlier "Not signed" text, at the human's request). The approval covers only the scope stated below. S16's run-time exit evidence (a running service and an HTTP check) is **not** met and is deferred (`evidence-index.md`).

Human architect's ratification (fill in, or leave blank): Approved

Date: 11/16/2026

Ratified scope: infrastructure up, image pushed, service not running; run-time evidence deferred. (Wording proposed by the orchestrator and accepted by the human with "Yes, fill it in", 2026-11-16.)
