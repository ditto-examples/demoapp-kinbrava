# Approved H3 — attack animation studies

Source: `art/adam_boss_hires/adam_h3.png`, explicitly selected by the user for
likeness. Background: Ditto Office Cubes. Sprite display size: 220 scene pixels
in a 480×360 scene. The four clips are Karate Chop, Rock (always a closed fist),
Vulcan Salute, and Executive Recovery (self-heal to 75% of maximum health).

PixelLab `animate_image_pixminimax`: each call generates 24 frames plus the
unchanged input frame, with H3 also supplied as the target ending. Cost: 3
generation credits per clip, 12 total for the first H3 batch. A hand-only salute correction (10) and a new 16-frame raise to that target (2) bring the round to 24 credits. Prompts, seeds,
jobs and filenames are in `adam_boss_h3_animations.json`. Raw downloaded frames
are retained locally as provenance, while the review bundle contains the prepared sequences. The earlier C3 animation jobs are a separate, superseded study.

The browser preview supports looping, pause, per-frame scrubbing, adjustable
speed, size and room dimming. Its health bar illustrates the proposed one-time
recovery from below 25% HP to 75% of maximum, opening a second phase. The trigger,
once-per-fight restriction and phase-two tuning are design proposals; only the
75% heal target was explicitly specified by the user.

The frame bundle includes the approved idle, prepared transparent PNG sequences,
row-major sprite sheets and manifest. `prepared/original` reuses H3's original
head pixels at the tracked head position; `prepared/detail` enlarges that same
head by 12% with nearest-neighbor sampling and a neck anchor. No face colors are
repainted or interpolated. Both options keep the 220 px body display scale.

The rock sequence excludes the raw open-hand frames, repeats the closed-fist
pump for a three-count, holds the fist reveal, and reverses into the idle.
The salute holds a corrected paired-finger keyframe, then reverses the raise.
The recovery uses the emerald effect from PixelLab behind the approved idle;
its raw gray matte and damaged body rendering are excluded. These processing
steps are deterministic in `prepare_adam_motion.py`; originals remain intact.

Commands from the worktree root:

```
python3 tools/art/animate_adam_boss.py collect --set adam_boss_h3_animations
python3 tools/art/refine_adam_gestures.py
python3 tools/art/prepare_adam_motion.py
python3 tools/art/package_adam_animations.py adam_boss_h3_animations
python3 tools/art/review_adam_animations.py adam_boss_h3_animations
```

`submit --set adam_boss_h3_animations` skips recorded jobs and refuses uncertain
paid retries. Collection, packaging and review do not generate new art.

These are review assets. No native game code, balance data or installed app
assets are changed. Native integration and the required full build, balance
simulation and physical-device run remain separate work after motion review.

## Gesture cleanup and blinking

The user identified a missing salute finger. The prepared animation now uses a
hand patch with four individually visible upright fingertips in two pairs, plus
a separate thumb. It is applied across the held pose and its raise/return frames.
`refine_adam_gestures.py` records the pixel geometry and existing skin palette.
This cleanup adds no generation cost.

Every clip includes a three-frame half/closed/half blink (250 ms at 12 fps),
followed by the original open eyes. Only the two eye openings change; the rest
of H3 remains unchanged. The idle also blinks every 3.5 seconds. Both head-size
options include the blinking frames and separate idle eye states.
