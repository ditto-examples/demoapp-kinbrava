# System Configuration, event stats, prize codes and the leaderboard

Status: approved by the user (2026-11-20), including the ranking rules ("yes we need top team and top
players"), the Arena most-wins board and CLEAR PLAYERS FROM DEVICE.

## Why

Rune Raid will run at conferences. The user wants a tournament over the whole event: who are the best
players, so prizes can be given out. That needs every run and Arena match saved, a way to prove "that
score was mine" without collecting personal data, and a leaderboard. For demos, the presenter also
needs to switch modes (difficulty, human/bot) quickly in the app instead of with launch switches.

## Decided by the user

- The cog (today networking only) becomes a full **System Configuration** screen, on the host and the
  phones. Modes can be switched live; it's a demo app.
- Options include human vs bot on phones, and an optional **event mode**: the host can say which table it
  is ("iPad on Table 4"); the team is the group of players in each run.
- **Stats are saved on every device** and sync to other peers now, and to the Big Peer when/if it becomes
  usable. A run record must say: when, which host device/table, which event (optional), the team, the
  difficulty, and per player their character and numbers.
- **Arena (PvP) stats matter most**: they tell each player how good they are.
- At the end of a run each player gets a **QR code and a short text code** to keep. The host can **scan
  the QR or type the code** to look up the run and confirm the score belongs to whoever holds the code.
- **Whoever holds the code wins.** No names, emails or contact details. A run can also be found by
  **character name and time window**; the leaderboard lists when each run was played.
- **Bots:** any run or Arena match that has a bot in it is left out of the leaderboards entirely (user,
  2026-11-20). Bot rows get no claim codes; the record is still saved (marked "has bots").
- **Approach A:** shared Ditto collections that sync across the event mesh (not host-only, not
  cloud-first).
- **Order:** project 1 (System Configuration) first, then project 2 (stats, codes, leaderboard).

## Project 1: System Configuration screen

Goals:
- The cog opens one **System Configuration** screen (pixel style, same on Swift and Kotlin), with
  sections:
  - **Network:** today's Wi-Fi / P2P Wi-Fi / Bluetooth toggles (moved, same behaviour; the host keeps its
    table-wide transport switch).
  - **Game (host):** difficulty Easy/Normal/Hard. Choosing one sets the table's difficulty and overrides
    phone votes until changed back to "players vote"; applies to the next run (never mid-run). Host bots
    (add/remove, class, skill) move here from the lobby section if that's cleaner (builder's call).
  - **Player (phones):** HUMAN / BOT, with the bot's skill, class and join target. Replaces the hidden
    five-tap BOT MODE sheet (the 5-tap can stay as a shortcut).
  - **Event (host and phones, optional):** event mode on/off; event name; on the host also a table label
    ("Table 4"). Phones need event name too, for Arena.
  - **CLEAR PLAYERS FROM DEVICE (phones)** (user, 2026-11-20): for shared booth devices, when a new group
    comes aboard. After a confirmation, it removes every hero on the device, the selected hero, and the
    device's own list of past claim codes, leaves any table/Arena match, and turns bot mode off, so the
    next person starts fresh and can't play as the last person's character. Synced run/Arena records and
    the leaderboard are not touched (a cleared player can still be found by character name and time, and
    their saved code still works). Device settings (network, event) stay.
  - Existing extras that live behind the cog today (support bundle, mesh graph link, etc.) stay reachable.
- Settings persist on the device (UserDefaults / SharedPreferences) and survive relaunch. `RR_*` launch
  switches still work and win over saved settings for that launch (tests rely on them).
- **Event settings travel with the table:** the host includes event name and table label in what
  phones already receive (presence metadata or the table document), so phones can show "Table 4 · <event>"
  in the lobby and stamp records.

Non-goals (project 1): stats, codes, leaderboard.

## Project 2: Run records, prize codes, leaderboard

Goals:
- **Run record** (Ditto collection, e.g. `runs`), written by the **host** when a run ends (victory,
  defeat or End raid): run id, start/end time, host device code + host label (table), event name (or
  none), the team (its heroes), difficulty, outcome, final score, rooms cleared, and per player: character name, class,
  portrait, device code, bot or human, score share if any, damage, healing, saves (run totals from the
  room-results counting), and the player's **claim code**. Each phone also stores its own copy of its
  row + code locally so a player can always show it.
- **Arena record** (e.g. `arenaResults`): written by each phone at match end: match id, time, event,
  both characters + device codes, winner/loser/draw, HP left, damage dealt; both phones write, the pair
  is joined by match id. Each player gets a claim code here too.
- **Claim codes:** one per player per run/match, short and typo-safe (e.g. `RR-7KQ4-2M`, no 0/O/1/I,
  with a check character), and the same content as a QR. The phone shows the QR + text code at the end
  (VICTORY/DEFEAT results and the Arena result) with "SAVE THIS CODE TO CLAIM A PRIZE"; a player can
  reopen past codes from the phone (own history).
- **Lookup (host):** in System Configuration (or a LEADERBOARD screen), SCAN CODE (camera QR on iPad;
  Mac host: text entry) or ENTER CODE → shows the run: event, table, team (heroes), time, difficulty, character,
  score and stats, and whether the code was already claimed (a "mark claimed" button so a prize isn't
  given twice; the claim mark syncs too). Search by character name + time window lists matching runs.
- **Leaderboard** (host big screen and phones): for the current event (or all time when no event):
  top teams (the group of heroes in a run) by score per difficulty, top players by damage and by healing, and the Arena (PvP) leaderboard: most wins (also showing
  matches and win rate); each row shows character, team/table and when played. Live: it updates as
  records sync in.
- **Sync:** Ditto small-peers mesh now (subscriptions on the new collections on every device). The
  documents are designed to sync to the Big Peer unchanged once server mode works with Data Streams
  (SF-011); no server work in this project.
- **Privacy:** no personal data: device codes are the existing per-install codes; character names are
  game names.

Non-goals (project 2): Big Peer/server mode work; accounts/logins; prize management beyond "mark
claimed"; editing or deleting records from the UI.

## Anti-goals

- Collecting names, emails or anything that identifies a real person.
- A record that can be claimed twice without the host seeing it was already claimed.
- Settings that silently change a run in progress.
- Two devices disagreeing about who won an Arena match (records must show the match as the phones saw
  it; Arena already agrees on the winner on both phones).

## Constraints

- AGENTS.md: rules in `shared/` (code generation/validation and leaderboard ranking logic belong there),
  numbers in `balance.json`, stream messages only in the `.proto`; Ditto documents follow the
  data-modeling, write-dql and sync-subscriptions skills (skills under test: log findings). Swift and
  Kotlin together; Pixelify + palette; `tools/build-all.sh` 12 × PASS; finished work ends with a run on
  the physical lab devices (AGENTS.md §How we test).
- Ditto small-peers mode with the offline license (SF-011); documents must merge safely when written
  offline on several devices (CRDT-friendly: one document per run/match/claim, no shared counters).

## Approaches (decided)

- **A, shared synced collections (chosen):** host writes run records, phones write Arena records and keep
  their own codes; everything syncs over the mesh; Big Peer later with no schema change.
- B, host-only records: one table's view, lost with the iPad (rejected).
- C, cloud-first: blocked by SF-011 today (rejected for now).

## Calls made after the builder check (the designer's, for the user to check)

- **Claim codes are secret.** The phone creates its code; the synced record stores only a hash of it
  (never the code). The phone sends the hash to the host before the run ends (in Hello or a small new
  message), so the host's run record holds every player's hash; Arena records hold each phone's own hash.
  The host looks up a scanned/typed code by hashing it.
- **The event is a label, not a partition.** Discovery (`_id.eventId = "dev"` for `tables` and
  `arenaMatches`) stays as it is, so a typo can't split the mesh. Records carry the event name; phones copy
  the event from the host they join; in Arena each phone uses its own event setting.
- **A player is a hero:** the hero's local id (`HeroCharacter.id`, sent in Hello) plus the device code.
  Renames and several heroes on one phone stay correct; the leaderboard shows the latest name.
- **Any host can mark a code claimed**, recording which host and when; if two offline hosts both claim, the
  record shows it was claimed twice once they sync ("claimed elsewhere").
- **Ranking rules (approved by the user 2026-11-20):** top team = the team's best single *won*
  run, one board per difficulty; top players = each hero's best single run for damage and for healing;
  Arena (PvP) leaderboard = **most wins** (user, 2026-11-20); ties broken by fewer matches played, then earliest to reach that many wins.
- **A team is the players who played a run together** (user, 2026-11-20): the set of heroes in that run
  (2–4, by hero id + device code). There is no typed team name; the leaderboard shows a team as its
  heroes' names (e.g. "Mira · Bran · Tess · Orrin"), and the same group playing again is the same team.
  The host's event settings keep the event name and table label only.

## Left to the builder

Exact screen layouts; document shapes/ids and subscription queries (per the Ditto skills); the code
alphabet/length; the QR library (prefer platform APIs: CoreImage on Apple, a small dependency or
built-in on Android); where the leaderboard lives in the UI; how "players vote" vs host difficulty is
shown.
