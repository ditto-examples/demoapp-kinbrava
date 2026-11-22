# Ditto Office: the hidden Adam Fish boss level

Status: approved by the user (2026-11-20), with Android animation performance added as a tested requirement.

## Why

Rune Raid is a Ditto demo game played at conferences. The user wants a secret level with Ditto's CEO, Adam Fish,
as an ultimate boss: a fun easter egg for booth visitors and a showcase. Adam is also the **first animated
monster**; the way his animations are built is the prototype for animating every monster later. Players spend the
fight looking at their phones, so **the animations must play on the phones**, not only on the host.

## Decided by the user

- Secret entry: open the **presence viewer** (mesh graph), type `adam_fish`, tap the **search icon**. The viewer
  closes and the hidden level **Ditto Office** comes up.
- Ditto Office has **one room**: Adam Fish (art from `docs/hidden-boss-adam.md`: H3 likeness, `detail` variant,
  Ditto Office Cubes background, the four approved clips and the blinking idle).
- Difficulty: **hard but not impossible**.
- Adam is the first monster with animations; build it so other monsters can follow.
- **Phones (iOS and Android) show the animations**, not only the host.
- Test setup for the user's review: the iPad Pro 13" M5 simulator as host and the iPhone Duo simulator as a
  single player, on this Mac. (Per AGENTS.md, finished work still ends on the physical lab devices.)

## Calls made (designer's, for the user to check)

- **Trigger on the host only**, from the lobby (the raid lives on the host). Typing it during a run does nothing.
  The lobby then shows **DITTO OFFICE**; the host starts the run as usual (seats, START, autostart all unchanged).
  It applies to the next run only; after that run ends, the table returns to its normal themed runs.
  Phones joined at the table see "Ditto Office" in their lobby.
- **Moves** (from the handoff): Karate Chop (heavy single-target, blockable tell), Always Rock (three-count, then a
  heavy fist; Adam always picks rock), Vulcan Salute (party-wide, defensive warning window), Executive Recovery
  (once per fight, when alive below 25 % HP: telegraphed, heals **to** 75 % of max HP, then a faster phase two with
  readable warnings; never after lethal damage).
- **Difficulty target:** fixed Hard-level numbers regardless of the table's difficulty; balance gate: an Expert bot
  team of 3 wins **40–60 %** (today's Hard dungeon is ~81 %). Solo (user, 2026-11-20: "a bit easier but still very hard"): an Expert bot alone wins **10–20 %**; the joke is that it takes several people to beat the CEO (user, 2026-11-20), so win rates must rise with party size (1 < 2 < 3). Humans who miss the recovery interrupt must still have a chance (bots interrupting only ~50 % still win ≥ 20 % as a team of 3). Numbers only in `balance.json`; a new gate in
  `:shared:simulate`.
- **Animation system:** a small data-driven description per animated monster (clips: frames or sheet, frame count,
  fps, blink idle timing) shipped in both apps from the approved prepared assets (`detail` variant). The host's
  `RaidScene` and both phone UIs play a clip when the matching telegraph/attack/heal event arrives (driven by the
  host-authoritative events the phones already receive, never by a render callback), then return to the blinking
  idle. A monster without a description keeps today's static art. Install through `tools/art/install_art.py` (or a
  dedicated installer) without the broad deletion removing frames.
- **Phones:** wherever the phone shows the monster today, Adam animates (iOS player and Android). Frame size and
  memory must stay fine on phones (load one clip at a time if needed).
- **Lobby line (user, 2026-11-20):** the Ditto Office lobby on the host and on phones (iOS and Android) says
  "It takes a team to beat the CEO."
- **Undo and rewards:** the host lobby's DITTO OFFICE banner has a small "back to normal" control, and the mode
  also clears when the run ends. A Ditto Office run gives the same rewards/records as any run (no special loot).
- **Protocol:** only if phones can't already tell which ability Adam is using/when; follow the networking skill,
  regenerate fixtures, keep old phones safe.

## Android animation performance (user, 2026-11-20: "we need to test android a lot")

The user is concerned about animation performance on Android. Requirements:

- **Build for it:** decode each clip's frames/sheet once (off the main thread) and reuse the bitmaps; draw the
  current frame by index/source rect in one Canvas/Image, advanced from a frame clock, so playing a clip doesn't
  recompose the rest of the raid screen every frame; never decode or allocate per frame; free clips that aren't
  needed. Same principles on iOS (textures/images loaded once).
- **Budgets, measured on the physical Pixel 10a and Galaxy Z Fold5 (both screens):** during a full Adam fight with
  cards being played, `adb shell dumpsys gfxinfo` janky frames ≤ 5 % and no frame-time regression against a normal
  room on the same device; no `Choreographer` "Skipped frames" warnings while clips play; app heap growth from the
  animations ≤ 40 MB and no growth across repeated clips (no leak); input (card drag/tap) stays responsive while a
  clip plays; the stream ping/RTT on the phone doesn't worsen during clips.
- **Test a lot:** several full Adam fights on each Android device (bot and human), each clip played many times, a
  fold/unfold and background/foreground mid-clip on the Fold5, and a raid with both Android phones plus the iPad
  host. Report numbers per device. If a budget fails, fix (lower frame size, fewer frames held, sheet vs frames)
  before calling it done.

## Goals / non-goals / anti-goals

- Goals: the secret entry works; a playable, fair, hard Adam fight; animations on host and both phone platforms;
  a reusable animation path.
- Non-goals: animating other monsters now; office rooms other than Cubes in play; a phone-side trigger; Android
  presence-viewer search.
- Anti-goals: an unbounded heal loop; effects applied from animation callbacks; Adam appearing in normal runs;
  Adam runs breaking the leaderboard (a Ditto Office run is recorded like any run, with its own label).

## Left to the builder

Exact HP/damage/cooldowns/warning times and party scaling (meeting the gate); the clip↔event mapping details;
asset format (frames vs sheets) per platform; how the lobby shows DITTO OFFICE; the record's difficulty label.
