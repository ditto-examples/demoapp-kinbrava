# Adam Fish — hidden boss motion studies

Art review for the selected C3 likeness, black shirt, jeans, clean-shaven face,
and crossed-arms idle. Render the 256×256 sprite canvas at **220 scene pixels**
in the 480×360 Office Main composition (uniform scale, nearest-neighbor sampling).

Four PixelLab `animate_image_pixminimax` studies, each with the selected idle
as its first and target final frame, 24 generated frames plus the input frame.
Quoted cost: 3 generation credits per clip, 12 total. Prompts, seeds, receipts'
job IDs and frame filenames are recorded in `adam_boss_animations.json`.
Generation may alter facial details or gesture anatomy between frames; review
the motion and the hand shapes before installing assets.

## Encounter design (proposed, not game rules yet)

- **Karate Chop:** crossed arms → knife-hand windup → heavy single-target chop
  → crossed arms. Block or dodge the telegraphed strike.
- **Rock. Every time.:** three-count preparation → closed-fist rock reveal
  → crossed arms. Always chooses rock; never random paper/scissors.
- **Vulcan Salute:** raise palm with the middle/ring finger split → party-wide
  psychic attack → crossed arms. Keep the warning pose legible at 220 px.
- **Executive Recovery:** once per encounter, when living HP first falls below
  25% of maximum, telegraph recovery, then set HP to 75% of maximum (not +75%).
  Never revive after lethal damage. Consume the heal once, then enter phase two.

For the intended very hard encounter, phase two should shorten the recovery
between moves while preserving readable warning poses. Heavy attacks demand
coordinated defenses, and the recovery requires another sustained damage push.
Exact HP, damage and timing must be tuned against the current shared combat
engine and party-size scaling; they are not set by this art reviewer.

These are browser motion studies, not a native-game implementation. The
`ditto-office` worktree baseline predates the main checkout's newer, uncommitted
boss/telegraph engine. No native rules, balance data or original-checkout edits
were changed. Integration must use `balance/balance.json` and the shared C++
rules (`cpp/rules`), preserve Apple/Android parity, and run the repo's required build,
simulation and physical-device checks before declaring the encounter ready.

## Reproduce

`python3 tools/art/animate_adam_boss.py collect` retrieves existing jobs without
generating again. `submit` skips known job IDs and refuses uncertain retries.

`python3 tools/art/review_adam_animations.py` creates the self-contained
`build/art/adam_boss_animations.html` and frame bundle
`build/art/adam_boss_animations.zip`. The browser supports clip selection,
pause, frame scrubbing, playback speed, room dimming and size adjustment.
The health bar is a storyboard of the proposed recovery, not a combat simulator.
