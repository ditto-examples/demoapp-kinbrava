# Adam Fish — Ditto's ultimate hidden boss

## Status (2026-11-21): integrated and playable

Adam Fish is in the game as the hidden level **Ditto Office**. The plan was
`docs/superpowers/plans/2026-11-20-ditto-office-adam.md`, Tasks 1–4.

**Where things are:**
- Design: `docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md`.
- Rules: `docs/guide/05-game-rules.md` §Ditto Office.
- Screens and the secret entry: `docs/guide/06-game-flow-and-screens.md` §Ditto Office.
- Animation format and install: `docs/guide/02-tools-testing-and-art.md` §Animated monsters.

**Unlock.** On the host, open the presence viewer, type `adam_fish` and tap the search icon (Return also works).
- Case and surrounding spaces are ignored.
- It works only on the host, and only in the lobby.
- BACK TO NORMAL undoes it.
- The mode clears after one run.
- Test switch: `RR_DITTO_OFFICE=1`.

**Fight.** One room, with fixed Hard-level numbers.
- Expert bots: a team of 3 wins about 50 %, solo about 14 %, and the win rate rises with party size.
- Moves: Karate Chop (708), Always Rock (709), Vulcan Salute (710) and Executive Recovery (711, heals to 75 %, once).
- Phase two follows the recovery.
- The run is recorded with the label DITTO OFFICE.

**Animations** play on the host and on both phone apps, from the approved `detail` frames below. They are installed by
`tools/art/install_art.py` (`ANIMATED_SETS`), which needs ImageMagick.

**Verified:** build-all, the balance gates, and the physical lab devices. See
`.superpowers/sdd/2026-11-20-ditto-office-adam/task-4-report.md`.

The rest of this document is the original art and behavior handoff, kept as the record of what was approved.

## Original handoff (art approved, before integration)

The user approved the latest review, requested a local merge into
`main`, and requested this separate document for the integration agent.
All source assets and tools are in the local game repository. GitHub is not
required. At the time of this handoff, Adam did not yet spawn in the running game.

Main game folder: `/Users/labeaaa/Developer/demoapp-dungeon-crawler`.
The temporary `ditto-office` worktree is closed after the local merge and file
verification. Use paths relative to the main repository from here on.

## Approved appearance and staging

- Adam Fish, CEO of Ditto, as an **ultimate hidden boss** that is very hard to beat.
- **H3** is the approved facial likeness. Preserve its head shape, bone structure,
  forehead/hairline, swept brown hair, nose, eyes, jaw and colors. Do not revert
  to A/B/C, C3 or the first animation pass.
- Clean-shaven face; plain black short-sleeve shirt, blue jeans and dark shoes.
- Resting pose: arms folded across his chest. Return to it after every move.
- Every move and the idle blink. The blink changes only the eye openings;
  remaining facial artwork stays H3. The chop blink occurs during the chop.
- Background: **Ditto Office Cubes**, replacing the earlier Office Main choice.
  All three office rooms (Cubes, Kitchen, Main) are included and unoccupied.
- Sprite canvas: 256×256 transparent PNG; draw at **220×220 scene units** in the
  480×360 logical scene, preserving aspect ratio with nearest-neighbor filtering.
- Default visual variant: **`detail`**, the same H3 head artwork enlarged 12%
  around the neck to retain readability at game scale. `original` is the
  comparison option with the original head proportions. Both have identical
  move timing and blinking; the body display scale stays 220.

The approved browser composition centers the sprite canvas at x=240 and places
its bottom 43.2 units above the bottom of the 360-unit scene (12%). The full-canvas
center is therefore (240, 153.2) using a bottom-left origin. Background dimming is
28%. These are presentation references, **not combat hitboxes or a mandatory
replacement for the host's existing monster-position rules**. Office images are
576×432; scale them to the logical 4:3 scene.

## Asset entry points

| Purpose | Repository path |
| --- | --- |
| Approved asset selection and staging | `art/hidden_boss_adam/hidden_boss_adam.json` |
| Original approved H3 still | `art/adam_boss_hires/adam_h3.png` |
| Prepared animations, sheets and blinking idles | `art/adam_boss_h3_animations/prepared/{detail,original}/` |
| Generation provenance and prepared frame order | `art/adam_boss_h3_animations/adam_boss_h3_animations.json` |
| Approved room | `art/office_rooms/office_cubes.png` |
| Other approved office rooms | `art/office_rooms/office_kitchen.png`, `office_main.png` |
| Portable export tool | `tools/art/export_hidden_boss_adam.py` |
| Review builder | `tools/art/review_adam_animations.py` and its HTML template |

From the main folder, run:

```sh
python3 tools/art/export_hidden_boss_adam.py
python3 tools/art/review_adam_animations.py adam_boss_h3_animations
```

The first command makes **`build/art/hidden_boss_adam/`**, a ready-to-integrate
folder with `manifest.json`, individual frames, sprite sheets, idle eye states,
three office backgrounds, this document and `SHA256SUMS.json`. All manifest asset
paths are relative to that export folder. It validates PNG dimensions, sheet
counts and copied-file hashes. It does not access PixelLab, need photos, change
app resources or spend credits. It can export elsewhere with `--output PATH`.

The second command makes **`build/art/adam_boss_h3_animations.html`**, the
self-contained browser review, and `build/art/adam_boss_h3_animations.zip`.
The page includes animation selection, looping, pause, frame stepping, adjustable
speed, size, dimming, a head-size toggle, face comparison and downloads. Its
health bar is a storyboard, not a running combat system.

The `build/` outputs are local convenience artifacts and ignored by Git. They
are preserved in the main folder during closeout and can be rebuilt from the
committed prepared assets without the worktree or external services.

## Animation contract

All frame filenames are zero-based and ordered in the export manifest. Each
frame occupies a full 256×256 canvas. **Do not trim frames independently**: their
shared canvas maintains foot, body and head placement. Sheets have five columns,
row-major order, top-left origin. Ignore blank trailing cells. Honor each clip's
`frame_count`; clips have different lengths. If a renderer uses bottom-left UVs,
invert the sheet row when selecting texture regions.

| ID | Prepared frames | Sheet grid | Preview rate | Action |
| --- | --- | --- | --- | --- |
| `karate_chop` | 25 | 5×5 | 12 fps | Folded arms → windup → open knife-hand chop → folded arms; blink on frames 7–9 |
| `always_rock` | 34 | 5×7 | 12 fps | Three closed-fist pumps → held rock reveal → folded arms; blink on frames 28–30 |
| `vulcan_salute` | 41 | 5×9 | 12 fps | Raise hand → hold five-finger salute → lower to folded arms; blink on frames 23–25 |
| `executive_recovery` | 25 | 5×5 | 12 fps | Emerald healing effect behind the approved crossed-arms sprite; blink on frames 17–19 |

Play attack/recovery clips once, then return to the idle. The review's loop
checkbox is for inspection, not an instruction to repeat damage. Frame rate is
presentation timing; damage, healing and interruption must be driven by the
host-authoritative rules. Schedule animation markers against those events rather
than applying effects from a rendering callback. Keep warning poses readable if
the encounter's timings are tuned.

The idle uses `open`, `half`, `closed`, `half` with durations 3250, 83, 84, 83 ms,
then repeats (3.5 seconds total). Clip blinks use half/closed/half for three frames,
250 ms at 12 fps. Both visual variants include all these states.

### Use prepared assets, not raw generations

Raw generations include known defects and are retained only as provenance:

- The raw rock reveal opened its hand. Prepared playback excludes those frames,
  repeats the closed-fist pump for the three-count, holds the fist and reverses
  the preparation to return to idle. **Adam always chooses rock.**
- PixelLab merged a salute finger. The prepared hand has **four separately
  visible upright fingertips arranged as two pairs, plus the thumb**. The wide
  gap is between middle and ring fingers. This correction appears throughout
  the raised portion and the return; do not replace it with the raw keyframe.
- Raw healing frames had a gray matte and damaged body pixels. Prepared healing
  keeps the emerald effect behind the approved crossed-arms sprite.
- Generated faces drifted. Prepared frames reuse H3's approved head artwork at
  the tracked head position. The optional head enlargement uses point sampling,
  not smoothed interpolation. Only the intended eyelid pixels change for blinks.

Reproduction tools: `refine_adam_gestures.py` → `prepare_adam_motion.py` →
`package_adam_animations.py adam_boss_h3_animations` → review/export. Regeneration
is unnecessary for normal integration. PixelLab submission scripts are separate
and potentially paid; do not rerun them just to load these approved assets.

## Requested encounter behavior

These requirements come from the user:

1. A hidden, ultimate Adam Fish boss that is **very hard to beat**.
2. Karate Chop, animated from and back to crossed arms.
3. Rock-paper-scissors attack in which Adam **always picks rock**.
4. The Vulcan Salute attack.
5. A fourth ability that heals Adam **to 75% of maximum health**. This is a target
   health level, not an addition of 75 percentage points or 75% of current HP.

The review proposes, but the user did not separately lock, the following tuning:

- Karate Chop: heavy single-target strike with a readable block/dodge tell.
- Rock: recognizable three-count, then a heavy fist strike.
- Vulcan Salute: party-wide psychic attack with a defensive warning window.
- **Executive Recovery:** once per fight when alive below 25% HP, telegraph the
  recovery, restore to 75% of max HP and enter a more aggressive second phase.
  Consume the recovery once; never resurrect after lethal damage.
- Phase two: shorter recovery gaps while preserving fair, readable warning poses.

Exact HP, damage, cooldowns, warning times, party scaling, heal interruption,
health rounding, unlock condition, rewards and any timer extension are still
integration/balance decisions. The secret unlock has **not** been specified.
Do not present the browser's suggested trigger or phase-two design as a tested
combat implementation. Make the fight difficult through coordinated defensive
play and sustained damage rather than an unbounded heal loop.

## Integration map for the next agent

Read the current `AGENTS.md`, project skills, `docs/STATUS.md` and `docs/guide/`
in the **main checkout**. Main contains newer, previously uncommitted boss,
telegraph, difficulty and themed-run work than the art worktree's baseline.
Preserve that work and build on it; do not restore the older worktree game code.

1. **Rules and data:** add the monster, abilities, room/wing linkage and numeric
   tuning to `balance/balance.json` and the corresponding schema/validation in
   `cpp/rules/src/catalog/Validation.cpp`. Use fresh unique wire IDs after inspecting
   current data; this handoff reserves none. Implement behavior in the shared C++
   rules, especially `cpp/rules/src/raid/` (then `Raid.kt`, `Abilities.kt`, `RunDraw.kt`).
   The host owns damage, healing, move selection and the once-only recovery flag.
2. **Art installation:** extend the current `tools/art/install_art.py` with an
   explicit approved animated-boss path or a dedicated installer. Keep the
   prepared PNGs as the source. The existing static-monster installer cannot
   represent these sequences just by adding one PNG. Avoid its broad deletion
   behavior removing new frames. It already contains uncommitted newer art sets;
   preserve them. Resource filenames and manifest paths must agree on both apps.
3. **Apple:** connect the boss states to `RRNet/RaidScene.swift`, its monster art
   loading in `RaidModel.swift`, and the host/shared adapters in
   `apple/RuneRaidHost/RuneRaidHostApp.swift`. Reuse nearest filtering and switch
   textures/sheet regions without replacing H3 with the generic monster lunge.
   Register any new resource directory in `apple/Packages/RRNet/Package.swift`;
   adding an arbitrary directory under `Resources/` alone does not register it.
4. **Android/parity:** update asset loading and the relevant monster/telegraph UI
   in `android/app/.../MainActivity.kt` plus shared catalogs as needed. Players
   must receive the same ability/heal/phase information as Apple players.
5. **Protocol, only if needed:** edit `proto/runeraid/v1/messages.proto`, regenerate
   fixtures with the fixture generator, and update both Swift/Kotlin adapters and
   stream consumers. Follow the networking skill. Do not hand-edit generated
   protobuf code or fixtures.
6. **Unlock and balance:** decide the hidden-encounter entry path, add a developer
   test route, and tune against current party-size/difficulty scaling. Keep
   actual game numbers in `balance/balance.json`, not the art manifest or UI.

## Verification and acceptance

Art handoff checks completed: 250 prepared frames across both visual variants
validated against their intended H3 open/half/closed head pixels; blink edits
confined to eye openings; frame dimensions, transparency channels, sheet counts
and bundle integrity checked; five-finger hand and blinking chop visually
reviewed; browser playback, frame stepping and the 75% health storyboard checked.

The latest H3 animation round cost **24 PixelLab generation credits** including
the salute repair. Finger cleanup, blinking and face preservation added no
generation charges. The approved outputs do not require a PixelLab connection.

**No native-game build, balance simulation or physical-device run is claimed for
this asset/document handoff.** The boss is not installed or verified on hardware.
For the playable integration, follow the repo's required order:

1. Shared rules tests, including target-75% healing, once-only behavior if adopted,
   lethal-damage precedence, rock determinism, interrupts and scaling.
2. `tools/build-all.sh` — all 12 checks pass.
3. `./gradlew :android:core:simulate` — balance gates pass, with Adam coverage added.
4. Install final builds on the physical iPad host, iPhone 14, Galaxy Z Fold5 and
   Pixel 10a; play against the iPad with at least one phone per platform.
5. Inspect all three attacks, heal, blinking, face readability at 220, return to
   idle, final kill and secret-encounter flow. Restore normal device settings;
   leave the physical iPad host launched with only `RR_HOST_CODE=LABX`.

Update the status/guide documentation after native integration. This document is
the agreed art/behavior handoff; the shared rules and balance file remain the
authoritative implementation.
