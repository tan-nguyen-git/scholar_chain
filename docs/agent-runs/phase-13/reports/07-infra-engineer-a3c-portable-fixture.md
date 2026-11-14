# Report 07: infra-engineer, step a3c (portable smoke fixture): BLOCKED-ON

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 07: infra-engineer, step a3c (Phase 13): make the local smoke fixture usable on Docker Desktop for macOS". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless noted.

STATUS: BLOCKED-ON. OWNER: infra-engineer. FILES CREATED/MODIFIED: none (the agent stopped at brief item 2, before implementing).

## Evidence the agent gathered (read-only plus the allowed throwaway `docker run --rm --entrypoint ls` probes)
1. Export size 19M, 1758 files, 879 `.crc` files; load directory has 4 manifests (neptune, dynamodb, s3, s3-vectors) each with a Hadoop `.crc` sidecar.
2. Manifests have no sha256 field; each has `tables.N.uri`, `recordCount`, `partitionCount`, provenance.
3. Absolute-path count: dynamodb 254/254, neptune 25/25, s3 349/349, s3-vectors 24/24 `uri` values = **652 in total** (the earlier "254" in STATE.md was the dynamodb manifest alone). All start with `<repo>/target/phase8-spark/dblp-1000/analytics/v1/`. `_run/.../_spark-manifest.json` also holds `/Users/` paths (not read by `Main`).
4. `.crc` header `crc\0`, bytesPerChecksum 512.
5. A read-only `python3 -I` recomputation of per-512-byte-chunk CRC32 of each manifest against its sidecar: all four `match True`.
6. Mount probes of `scholarchain-services:local` (`ls <target>/_load`): `$E:$E` rc 2; `$E:/fixture` rc 0 (lists `graph=graph-v1-er-researcher-v1`); `$E:/opt/x$E` rc 2; `/a/b/c/d/e/f/g/h/i/j`, `/Users/x`, `/fixture/target/phase8-spark/dblp-1000/analytics/v1`, `/x/scholar_chain/target` all rc 2. With `$E:$E`, `/Users` and `/Users/roserobot456` exist in the container (root, created at container start) but the leaf does not. Only one-level targets (`/fixture`, `/probe`) worked.

## Why it stopped
A work copy with rewritten manifest URIs changes the manifest bytes, so the copied `.crc` sidecar no longer matches. The loader opens manifests through Hadoop's default local file system (`LoadManifests.scala` line 80 `StorageHadoopConfiguration.default`; lines 156-157 `file.getFileSystem(configuration)` and `fileSystem.open(file)`; `TableRowSources.scala` lines 351-355 turns off only vectored IO), which verifies sidecars on read (ASSUMED from documented Hadoop ChecksumFileSystem behaviour, not observed in a container). The only ways around it (drop the sidecars, or write fresh ones) weaken the check, which the brief forbids.

## Options named by the agent (all change another owner's artifact; the human chooses)
- storage-engineer: URI-prefix mapping inside `LoadManifests` / `TableRowSources`, manifests stay byte-identical.
- service-engineer: a matching `Main` argument, e.g. `--uri-prefix-map <from>=<to>`; `Main.scala` 151-155 pass `args.exportDir` and `manifests.s3.tables` URIs straight through, and the scaladoc at 38-48 repeats the false "mount at the same absolute path" claim.
- spark-engineer: an export whose manifest URIs are relative to the export root (or written for a stated mount root) with its own valid sidecars.
After one lands, infra-engineer's follow-up is small: mount the export (or a byte-identical copy) at `/fixture`, pass the mapping, fix header and step-3 text, `bash -n` and shellcheck; the orchestrator reruns `smoke-test.sh --local`.

## Assumptions and risks (agent)
Hadoop checksum behaviour is assumed. Container path visibility is not fully understood: only one-level mount targets worked; any fix should mount at a one-level path. Inconsistency flagged: the loader maps a missing directory to NOT_FOUND (`LoadManifests.scala` 85, 96-101) but the failed smoke run reported `UNDERLYING_FAILURE ... listStatus failed with IOException`, so Java may have seen the path as existing while `ls` did not; the mount failure's root cause is an inference from the probes.

## Hook block (evidence, agent-reported verbatim, not retried)
One probe command (docker run `--rm` with `-laR /Users`, a loop of mount probes at `/mnt/fixture /tmp/fixture /fixture2`, and `docker image inspect --format '{{json .Config}}'`) was refused: `PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: BLOCKED by guard-dangerous [D4-recursive-delete]: recursive deletion, find -delete, shred, mkfs, and dd are denied / Route: Build output is removed with sbt clean. Any other deletion of data is data destruction and needs human approval (docs/agents.md section 7). / This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence.` The command deleted nothing; the agent's unverified guess is that `--rm` with `-R` matched D4. Its answers (what `/Users` contains in the image, whether two-level targets under existing dirs mount) remain unknown.

## Orchestrator note (2026-11-13)
Not independently reproduced by the orchestrator: the CRC match, the URI counts, the probe results other than the two earlier ones in STATE.md (`$E:$E` fails, `/probe` works). The orchestrator observed no change to any file by this agent (`smoke-test.sh` was not modified by it; not diffed).
