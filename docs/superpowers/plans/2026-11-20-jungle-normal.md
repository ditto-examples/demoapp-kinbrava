# Normal = Greenmaw jungle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Normal mode becomes the Greenmaw jungle: its own 4 rooms and its own monster group (8 grunts, 2 elites, Gorrax the Thunderjaw), drawn at random with no repeats, using the art the user approved (2026-11-19/20).

**Architecture:** same as Easy's castle (themed runs): a `jungle` group in `balance.json`, Normal's rooms on the jungle wings, a jungle boss with its own art and signature; the approved art installed; host and phones draw it.

**Spec:** `docs/superpowers/specs/2026-11-19-themed-runs-design.md` (Normal = jungle was deferred there until the art was approved; it now is).

## Global Constraints

- Rules only in `shared/`; numbers only in `balance/balance.json`; messages only in the proto (+ fixtures); never edit generated code; Swift and Kotlin together; Pixelify + palette.
- Normal run: Overgrown Trail (normal) → Ruin Crossing (treasure) → Temple Courtyard (elite) → Thunderjaw's Crater (boss: Gorrax the Thunderjaw); jungle group only; no monster twice per run; no drawn monster shares the boss's art.
- Safety and gates hold: BalanceGatesTest 10/10, ability C1 test, unwarned attack ≤ 80 % of smallest raidHp, damagePct Easy < Normal < Hard, grunt hit ordering (max Easy < min Normal, max Normal ≤ min Hard).
- Only approved art installed (all jungle items are approved now).
- `tools/build-all.sh` 12 × PASS; finished work ends with a run on the physical lab devices (AGENTS.md §How we test); no commits.

## Review Focus

1. A party of 4 on Normal never runs out of jungle monsters (incl. the treasure room).
2. Normal still meets its 240–360 s run time and win-rate gates with the new monsters.
3. The jungle signature is telegraphed and not lethal on Normal; bots counter it.
4. Every jungle id resolves to art on host, iOS and Android (no blank tiles).
5. The dungeon group (Hard) is unchanged by this work, except where a ruling says so.

---

### Task 1: Jungle data, art and screens

- [ ] Failing tests: Normal's rooms are the four jungle wings in order with Gorrax as boss; draws come only from the jungle group; no repeats; pool size for party 4.
- [ ] Data: jungle wings (proto `Wing` values appended), jungle monsters (weaknesses, numbers, pool abilities on elites, Gorrax's signature with our own name), Normal's group/boss; retune Normal until all gates pass; regenerate fixtures; `:shared:jvmTest`, `:shared:simulate`.
- [ ] Install the approved jungle sets (installer set lists); host backgrounds + sprites, phone sprites.
- [ ] Builds; screenshots on a simulator of all four jungle rooms and Gorrax; then the physical check (iPad host + a phone per platform, a Normal run).
- [ ] Docs: guide 04/05/06/02, STATUS, 09, skills.
