# Demo bots: a shared bot brain, phone bot mode, host bots

Status: design, for approval (2026-11-18). Options page: https://claude.ai/artifact/HBzk7kjBmhUwMZYjuqcD9J

## Why

The user demos Rune Raid to customers, often as the only Ditto person on the call. They want to
play one hero while bots play the others, with timing that looks like real people. The same bots
also answer an earlier question: is the Raid winnable but a challenge, or can you win by tapping the
same card over and over? (Monster abilities and telegraphs come after we can measure that.)

## Goals

- **One bot brain** in the shared Kotlin rules, used by every app: Android player, iPhone player,
  iPad/Mac host. Skill levels, human-like reaction times and small mistakes.
- **Phone bot mode (option 1):** a hidden gesture turns any player phone (Android or iPhone) into a
  bot that joins a table and plays by itself. Each bot phone is a real Ditto peer.
- **Host bots (option 2):** the host can add bots to empty seats, for calls with one phone.
- **Balance simulator:** the same brain plays thousands of headless raids on the Mac, to measure how
  often a skilled team and a button-masher survive.

## Non-goals

- Claude/MCP as a teammate (option 4) and a Mac bot squad (option 3): later, maybe.
- Arena bots (1v1). Raid only.
- New monster abilities or telegraphs: next, once the simulator gives a baseline.
- Bots voting on difficulty: bots abstain; the people at the table decide.

## Anti-goals

- Bots that look robotic on screen (perfect instant reactions, casting on a fixed beat).
- Two bot brains (one per platform) drifting apart.
- Bot mode reachable by accident in normal play.

## Approaches (chosen by the user: 1 + 2, brain shared)

1. **Phone bot mode** (chosen): real Ditto peers, best Ditto story; one spare device per bot.
2. **Host bots** (chosen): no extra devices; bots aren't Ditto peers.
3. Mac bot squad, 4. Claude over MCP: deferred. The user doubts MCP is fast enough; it would only
   ever steer a bot, never time the cards.

## The design

### The bot brain (`shared/.../rules/Bot.kt`, my calls)

- **Messages in, messages out (user).** The bot never reads the UI. It takes the raw envelopes the
  host sends a player (Welcome, PhaseChange, State, CastResult, CatchPrompt, Hurt, Healed,
  ItemAwarded, JoinRefused), keeps its own picture of the room from them, and returns the envelopes a
  player sends (Aim, Cast, CatchResult, ItemClaim). API (shared, KMP):
  `class BotPlayer(balance, skill, classId, seed)` with `onMessage(bytes: ByteArray, nowMs: Long)` and
  `tick(nowMs: Long): List<BotOutput>` where `BotOutput(topic: ctrl|live, bytes: ByteArray)`.
- **Decoding in shared:** the shared module generates Kotlin from `proto/runeraid/v1/messages.proto`
  with Wire (multiplatform; Android's `android/proto` already uses Wire 7.2.2), so the bot reads and
  writes the real wire format on every platform with no per-platform translation.
- **The decision inside:** one at a time: cast a card (at a monster or a hero), use a belt potion on a
  hero, grab loot, answer a heal catch (success and accuracy), or wait.
- **How it plays, by priority:** answer a catch; save an unconscious teammate (Revive, a heal, a
  Health Potion); heal someone low; land a weakness hit while the glow lasts; finish a combo a
  teammate set up (Shatter on a frozen monster, Judgment on a marked one, Toxic Flare on poison,
  Steam Burst after Ice); shield or dodge when low; otherwise the best-value attack; grab loot when
  the belt has room. Spends power with a small reserve for saves (Cleric) and defenses.
- **Skill levels** (numbers in `balance.json` under a new `bots` block):

  | Level | Reaction | Plays well | Mistakes |
  | --- | --- | --- | --- |
  | Button-masher (simulator only) | 300–600 ms | plays the first affordable card at the first monster | n/a |
  | Casual | 900–1500 ms | weakness hits, heals below 40 % | misses ~25 % of weakness windows, weak catches |
  | Good (default) | 500–900 ms | all of the above, combos, saves | ~10 % |
  | Expert | 300–550 ms | all, keeps power for saves | ~3 % |

- **Looks human:** each decision waits a random reaction time; a phone bot "drags" the card first
  (sends Aim for 300–600 ms so the host shows its reticle, and the card lifts on its own screen),
  then casts. Random seed per bot.
- Pure Kotlin, seeded, testable: tests check each priority and each skill level's limits.

### Phone bot mode (Android and iPhone, my calls)

- **Hidden gesture:** tap the RUNE RAID title 5 times on the main screen. A BOT MODE sheet opens:
  skill (Casual / Good / Expert), class, and Join: the nearest table in its lobby (by the `tables`
  documents the phone already sees), or a typed code. Turning it on creates or reuses a hero named
  "Bot <Class>" with a random portrait.
- **While on:** the normal battle screen keeps showing (cards lift, pops, everything customers
  would see), with a "BOT" badge in the header. Tapping the badge opens the sheet to stop it.
  The screen stays on (as at any table). Bot mode is remembered until turned off, so a bot phone
  can be set up before a call.
- Replaces today's auto-play: `RR_AUTOPLAY=1` / `--ez autoPlay true` turn bot mode on (Good).
- **Wiring:** the phone's message stream from the host goes into `BotPlayer.onMessage`; whatever
  `tick` returns is sent to the host on the named topic. The phone's own UI keeps reading the same
  messages as always (HP, monsters, hits, heals).
- **It must look like someone is playing that phone (user).** The bot's own actions go out, not in,
  so the phone shows them separately:
  - `BotPlayer` also reports each move as a **gesture** for the screen: which card / belt potion /
    loot button / catch, where it's going (a monster or a party card), and its timeline (press, drag
    with a slight wobble, release), in step with the Aim it sends.
  - The phone draws a soft **touch dot** following that gesture; the card (or potion) lifts and slides
    toward its target exactly like a finger drag, then is cast and leaves the hand; "GRAB" and the
    heal catch get a visible tap (a miss on lower skill levels).
  - The bot's casts are sent through the phone's normal client path (the one the UI uses), so the
    phone gets the same pops ("-18", "SHIELD", "NO POWER"), feedback lines and hand animations as a
    person playing. Same on Android and iPhone.

### Host bots (my calls)

- **In the host lobby, before the start:** "+ ADD BOT" (pick class and skill), up to the 4 seats;
  each bot has an × to remove it. Bots are seated in `RaidRoom` like players, with ids `bot-1`… and
  names like "Bot Mira"; players see them as normal party members with a small BOT tag.
- **Same messages, no network:** the host already builds a State (and CastResult, CatchPrompt, …)
  for each seat. For a bot seat it hands those envelope bytes to that seat's `BotPlayer` in memory
  instead of sending them, and feeds the bot's returned envelopes into the same handler phone
  messages go through (Cast, Aim, CatchResult, ItemClaim). Host bots aim too, so the reticle shows.
- They count for room size and the loss rule like anyone; they never disconnect.

### Balance simulator

- Same loop headless: `RaidRoom` → State envelopes → `BotPlayer` → Cast envelopes → `RaidRoom`, with
  a small in-memory "host" that builds the envelopes like `TableHost` does.
- `./gradlew :shared:simulate` (a JVM task) runs N raids per setup: party of 1–4, mixes of classes,
  each difficulty, each skill level, 20 Hz like the host. Until runs have a finish line (doors,
  boss), a raid is "survive 6 rooms within 8 minutes".
- Report (Markdown, into `docs/balance-sim.md`): survival rate, rooms cleared, time per room, falls,
  deaths, saves, and the skill gap (Good vs Button-masher) per difficulty.

## Constraints

- Repo rules: rules and the brain only in `shared/`; numbers only in `balance.json`; both
  platforms change together; Pixelify and the palette; `tools/build-all.sh` passes.
- Swift reaches the brain through RRShared on the app side (as `SharedRaidRules` does), behind a
  small protocol in RRNet that passes envelope bytes (`serializedData()` / `RREnvelope(serializedBytes:)`).
- Generated Wire code in `shared/build` is never edited by hand (repo rule).
- The table lock stays: phone bots must join before the start like anyone.

## Left to the builder

- Exact names and numbers inside the `bots` block, and the brain's scoring weights.
- The bot sheet's look, within the font and palette.
- Bot hero names list.
