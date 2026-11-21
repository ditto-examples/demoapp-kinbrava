# System Configuration Implementation Plan (project 1 of 2)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** The cog opens a full System Configuration screen on the host and phones: network, game difficulty (host), human/bot (phones), optional event settings, and CLEAR PLAYERS FROM DEVICE.

**Architecture:** One settings model per platform persisted locally (UserDefaults / SharedPreferences), RR_* switches override per launch; the host shares event name + table label with phones through what they already receive; the difficulty choice goes through the shared rules' existing locked-difficulty path.

**Spec:** `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md` (Project 1 section).

## Global Constraints

- Rules only in `shared/`; numbers only in `balance.json`; stream messages only in the `.proto` (+ fixtures); never edit generated code; Swift and Kotlin together; Pixelify + palette; `tools/build-all.sh` 12 × PASS; finished work ends with a run on the physical lab devices (AGENTS.md §How we test); no commits.
- Difficulty from settings applies to the next run, never mid-run; "players vote" restores today's vote.
- CLEAR PLAYERS FROM DEVICE (phones): after a confirmation, removes every hero, the selected hero and the device's past claim codes (none exist yet; leave a hook for project 2), leaves any table/Arena match, turns bot mode off; keeps network and event settings and all synced records.
- `RR_*` launch switches still work and win over saved settings for that launch.
- Event mode is optional and off by default; it's a label only (discovery `_id.eventId` unchanged).

## Review Focus

1. Changing difficulty or event settings while a run is in progress never changes that run.
2. CLEAR PLAYERS while joined to a table or in an Arena match leaves cleanly (host frees the seat) and the app lands on hero creation.
3. Settings survive relaunch on both platforms; RR_* switches override without overwriting saved settings.
4. Bot mode set from the new screen behaves exactly like the old BOT MODE sheet (join nearest/code, skill, class).
5. A phone without event settings at an event table shows the host's event and table label.

---

### Task 1: The screen, settings model, difficulty, bot mode, clear players

- [ ] Tests first where logic is testable (settings persistence/override, clear-players effects, difficulty override applied at next run) on both platforms (`:android:net`/app unit tests, the RRNet Ditto-free test target).
- [ ] Host: cog → System Configuration (Network, Game: difficulty + players vote + host bots, Event: on/off, event name, table label, existing extras). Phones: cog → System Configuration (Network, Player: HUMAN/BOT + skill/class/join, Event: on/off + event name, CLEAR PLAYERS FROM DEVICE, existing extras). The 5-tap shortcut may stay.
- [ ] Host shares event name + table label with phones (presence metadata or the table document, per the Ditto skills); phones show it in the lobby.
- [ ] Builds; simulator screenshots of both screens on host, iOS and Android; physical run: iPad host with difficulty set from settings, phones per platform, CLEAR PLAYERS on a physical phone; leave devices as found.
- [ ] Docs: guide 06/02/03, STATUS, 09, skills (incl. which RR_* switches the screen replaces for demos).
