# Room results screen (stats after each battle)

Status: approved by the user (2026-11-20), with their change to how the next room starts.

## Why

The user wants a victory screen after every room, like the end of a Final Fantasy battle: the score
and, per player, damage dealt, healing done and saves. It lets players see who carried the room, and it
is the first step toward saved stats, a leaderboard and Arena stats (later projects; this one only
shows the battle that just ended).

## What

- **When:** after every cleared room, on the iPad host and every phone. After the boss, the same screen
  shows totals for the whole run plus the final score (it becomes the VICTORY results).
- **Next room starts** (user's rule): every phone shows a CONTINUE button; the next room begins when
  **all seated players have tapped CONTINUE, or 10 seconds pass, or the host taps CONTINUE** (the host's
  tap moves everyone on). Players see who is still reading (e.g. "2/4 ready"). Bots tap CONTINUE after a
  short, human-like reading time. Away (disconnected) players don't block.
- **Host screen:** "ROOM n CLEAR · <room name>", room points and total score, a table with one row per
  hero: DAMAGE, HEALING, SAVES, the top value in each column starred, plus room time and combos. Phones
  show the same table with their own row highlighted and their rank per column ("#1 damage").
- **What counts:**
  - Damage: all damage dealt to monsters (cards, potions, combos).
  - Healing: HP actually restored (overheal doesn't count).
  - Saves: bringing an unconscious teammate back up (Revive, a heal, a potion).
- **Numbers formatted** with the standard helper ("1,820").

## Constraints

- Counting is a rule: it lives in `shared/` (`RaidRoom`), decided by the host; the host sends the
  totals to every phone in one message so all screens agree; bots and the simulator see the same data.
- Messages only in the `.proto` (+ fixtures; protocol version bump if old phones would misbehave).
- Swift and Kotlin together; Pixelify + palette; `tools/build-all.sh` 12 × PASS; seen running.
- The simulator's run-time gates must still pass (bots continue quickly; the simulator may model the
  reading time).

## Non-goals

Saving stats, sync, leaderboard, Arena stats (next project; needs the Big Peer decision).

## Approaches

- **Host counts in `RaidRoom`, one results message (chosen):** one source of truth, every screen agrees.
- Each phone counts its own: phones only see their own casts; totals would disagree (rejected).
- Fixed 10 s pause (the first proposal): replaced by the user's continue rule.

## Left to the builder

Message shape and names, the bots' reading time, exact layouts within font and palette, what the
phone shows while waiting for others.
