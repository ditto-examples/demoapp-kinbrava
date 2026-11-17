# 08 — Testing the Ditto Agent Skills

Building Rune Raid doubles as a field test of Ditto's agent skills (https://github.com/getditto/agent-skills) for **Swift** and **Kotlin**. Every Ditto-related piece of the prototype is written by an AI agent **using the skills**, and every place a skill is wrong, outdated, missing or misleading is logged in [skill-findings/](skill-findings/) in a form that can be filed upstream as-is.

## Skills in scope

Pinned to agent-skills commit `75f83fed` (2026-11-15). Record a new pin in [skill-findings/README.md](skill-findings/README.md) whenever the skills are updated, so every finding names the version it was seen in.

| Skill | Plugin | Used for |
| --- | --- | --- |
| `swift-sdk` | `ditto-swift` | Host app (iPad/Mac) and player app (iPhone/iPad/Mac): setup, `DittoConfig` / `Ditto.open`, presence, observers, concurrency, lifetimes, Data Streams Swift spelling |
| `kotlin-sdk` | `ditto-kotlin` | Android client: Gradle setup, `DittoFactory.create`, presence, Flow observers, lifetimes, Data Streams Kotlin spelling |
| `data-streams` | `ditto-data-streams` | Stream design: bind/connect, candidates, reliability, NGN setup, troubleshooting, symmetric-peer pattern |
| `native-app-config` | `ditto-native-config` | Info.plist, entitlements (iOS + macOS), AndroidManifest and runtime permissions |
| `ditto-mesh-networking` | `ditto-mesh` | Transports (BLE, LAN, AWDL, Wi-Fi Aware), multi-hop, platform requirements |
| `sync-subscriptions` | `ditto-subscriptions` | Subscriptions for `tables`, `runs`, `arenaMatches`, `events` |
| `write-dql` | `ditto-dql` | Leaderboard and lobby queries (answers our open `ORDER BY` / `LIMIT` question) |
| `data-modeling` | `ditto-data-modeling` | Document shapes, especially the `arenaMatches` per-player `results` map |

Out of scope: the JavaScript skills.

## Setup

1. The skills are vendored into the repo so every agent (Claude Code, Codex, Gemini CLI, Cursor) uses the same pinned version:

   ```
   tools/install-ditto-skills.sh            # default pinned ref
   tools/install-ditto-skills.sh <ref>      # move to a newer ref
   ```

   It copies the 8 skills into `.agents/skills/` (Codex and others read this), writes `.agents/skills/DITTO_SKILLS_VERSION`, and runs `tools/link-skills.sh` to symlink them into `.claude/skills/` for Claude Code. Don't also install the Ditto plugins globally, or agents may load two different versions.
2. When you change the ref, record it in `skill-findings/README.md`.
3. The rules below are in the repo's `AGENTS.md` (imported by `CLAUDE.md`), so every agent session follows them.

## Rules for agents working in this repo

- **Use the skills first.** Before writing Ditto code, load the relevant skill and follow it. Don't fill gaps from memory or other repos without saying so.
- **Don't silently work around a skill.** If code written from a skill fails to compile or run, or a skill contradicts the official docs or observed SDK behavior:
  1. Add a finding to `docs/skill-findings/` (template below) with the **exact quote**, file and line, SDK version, and the **real error text**.
  2. Apply a workaround and mark it in code: `// SKILL-FINDING SF-###: <one line>`.
  3. Mention the finding in the commit message.
- **Note gaps too.** If a skill had nothing on something we needed (for example iPad + Mac multiplatform targets, or Data Streams across iOS ↔ Android), log a finding of type *Missing*.
- **Record the context.** Include the model and the prompt that led to the problem when an agent got something wrong from a skill.

## What each prototype phase exercises

| Phase (07-prototype-plan.md) | Skills under test | What to watch for |
| --- | --- | --- |
| 0 Repo foundation | swift-sdk (setup, getting-started, project-deliverables), kotlin-sdk (setup, gradle-project-generation), native-app-config, ditto-mesh-networking (platform requirements) | SwiftPM/Gradle coordinates and versions, iPad + Mac target setup, permissions and entitlements, macOS sandbox/Bluetooth, Android 12+ Bluetooth and nearby-Wi-Fi permissions |
| 1 Message contract | data-streams ("app defines its own wire format") | Not Ditto-heavy; check guidance on framing and `maxSendSize` |
| 3 Stream spike | data-streams, swift-sdk + kotlin-sdk `references/data-streams.md`, presence references, ditto-mesh-networking, sync-subscriptions (`tables`) | NGN system parameters, bind/connect, candidate ownership, the large-stack `sync.start()` caveat, reliability mismatch errors, **iOS ↔ Android streams on real devices** (the skills say physical devices are not verified) |
| 4 One-room slice | swift-sdk / kotlin-sdk observers, concurrency, lifetimes; data-streams send modes | Receive-callback threading, strong references, `sendAndForget` at 10–15 Hz, backpressure |
| 5 1v1 Arena | data-streams patterns (symmetric peers: lower key connects), ditto-mesh-networking (multi-hop), data-modeling (`arenaMatches`), write-dql | Pair rule, multi-hop on real devices, per-player map merges |
| Persistence (later) | write-dql, sync-subscriptions, data-modeling | `ORDER BY` / `LIMIT`, subscriptions across tables and Big Peer |

Every phase's exit check gains one line: **"Skill findings for this phase are logged, or 'none found' is written in the findings log."**

## Finding workflow

| Status | Meaning |
| --- | --- |
| Observed | Seen while building or reading; not yet reproduced |
| Verified | Reproduced against a real SDK build (or confirmed in Ditto source / official docs) |
| Filed | Issue opened at getditto/agent-skills; link recorded |
| Fixed | Fix released; skills version noted |
| Not a bug | Our mistake or intended behavior; reason recorded |

**Severity**

| Level | Meaning |
| --- | --- |
| S1 | Following the skill breaks the build or the app at runtime, or causes data loss |
| S2 | Wrong or outdated guidance an agent is likely to copy; recoverable |
| S3 | Inconsistency, unclear wording, missing detail, or tooling/template issue |

**Evidence tiers** (same as the agent-skills issue template, strongest first): ran it against a real SDK · read the Ditto source · official Ditto documentation · inference / reasoning (not verified).

**Reporting:** batch findings at the end of each phase. Each finding file maps 1:1 onto the agent-skills "Incorrect or outdated skill content" issue form (or "Tooling or packaging bug" for harness/template problems), so filing is copy-paste. As a Ditto employee you can also open a PR with the fix, following the repo's CONTRIBUTING.md (version-specific, tested, sourced).

## Deliverables of the skill test

- `docs/skill-findings/FINDINGS.md`: the running log.
- One `SF-###.md` per finding, ready to file.
- A short summary per phase in the log ("Phase 3: 4 findings, 2 S2"), and an end-of-prototype report: what worked well, what agents got wrong, and which gaps blocked progress.
