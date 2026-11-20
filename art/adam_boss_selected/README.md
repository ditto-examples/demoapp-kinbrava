# Selected C3 — folded arms and taller preview

The user selected C3's facial likeness and requested more height and crossed
hands, interpreted as arms folded across the chest.

`adam_c3_crossed.png` is a 256×256 transparent PNG, edited with PixelLab
`inpaint_image` from `art/adam_boss_likeness/adam_c3.png`. Only the rectangle
x=48, y=64, width=144, height=80 was editable. Decoded RGBA comparison verified
4,021 changed pixels inside it and **zero changed pixels outside it**. The
selected face, hair, legs and shoes are pixel-identical to C3.

Actual cost: 10 generation credits, confirmed by the account balance delta.
The manifest records the prompt, mask, seed, job ID, cost and verification.

The taller appearance is uniform display scaling: 220 scene pixels (selected by the user) instead of
210 (4.76% larger), in a 480×360 composition over Office Main. The sprite is
not stretched. No game code or balance data has been changed.

Rebuild the before/after review page:
`python3 tools/art/review_selected_adam.py` → `build/art/adam_boss_selected.html`.
It includes the selected face comparison, PNG download and scale slider.

`python3 tools/art/edit_adam_boss.py` resumes the existing job or skips the
downloaded result; it must not be used to initiate unapproved additional edits.

Visually reviewed the sprite and browser office composition. This revision is
pending user review and is not installed or verified on hardware.
