# Adam Fish — hidden boss concepts

Three first-pass PixelLab Pro sprite candidates, generated 2026-11-20 from the
user's `adam-fish.jpg`, `adam-business.png`, and `adam-standing.jpg` references.
All three use a black short-sleeve shirt, blue jeans and a clean-shaven face.

- `adam_a.png`: folded arms, relaxed confidence, slightly caricatured proportions.
- `adam_b.png`: battle-ready stance, broader build, determined expression.
- `adam_c.png`: open-hand gesture, hand on hip, slimmer silhouette.

Each is a transparent 256×256 PNG. Exact cost: 10 generation credits per image,
30 total. `adam_boss.json` records prompts, seeds, references, job IDs and costs.
The existing Bone Knight provides pixel styling only; Ditto Office Main provides
lighting context. Original photographs remain outside the repository.

Rebuild the local review page with `python3 tools/art/review_adam_boss.py`:
`build/art/adam_boss.html`. The page includes each sprite composited over the
office room, original transparent PNG downloads, enlarged sprite and scene
views, background dimming and a shared size slider. Default size is a 210-pixel
sprite box in 480×360 scene coordinates, based on the current main checkout's
boss rendering; placement is adjusted to the foreground floor. It is a browser
composition, not an exact running-game screenshot.

`make_adam_boss.py` resumes saved job IDs and skips downloaded images. Additional
generation beyond this three-variant first pass requires an authorized budget.

Review: all three inspected at native resolution and in the browser room
compositions; shirt, jeans, clean-shaven face and full-body framing are present.
These are drafts awaiting the user's likeness/pose selection. They are not
installed, assigned a monster wire ID, or connected to boss rules. No app or
hardware testing is claimed.
