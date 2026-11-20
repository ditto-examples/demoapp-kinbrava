# Adam Fish — high-resolution photo likeness round

The user requested another face round using `adam_fish_headshot.jpg`,
`adam1.jpg` and `adam2.jpg`, found in `~/Downloads/adam/`. Priorities are
recognizable facial shape, bone structure and hair. Keep the face clean-shaven,
the black short-sleeve shirt, blue jeans, folded arms and 220 px display size.

Three PixelLab `create_image_pro` studies:

- **H1 — Headshot structure:** frontal blue-shirt headshot anchors facial
  outline, forehead, eye/nose placement and relaxed smile.
- **H2 — Natural smile:** adam1 anchors cheek and jaw shape while smiling,
  the asymmetric smile, hair part and swept top.
- **H3 — Combined structure:** all three views inform forehead and temples,
  nose projection, jaw/chin depth, hairline and restrained smile.

Each variant uses all three photographs as 768 px close-up crops. C3 supplies
the body and pixel treatment with its top 68 rows transparent, excluding the
old head from both the body reference and style reference. The model is asked
to reconstruct likeness from the photographs rather than preserve C3's face.
Whole sprites are regenerated, so body pixels are not guaranteed identical.
All originals and the previously selected C3 are preserved.

The manifest records prompts, seeds, crop coordinates, reference roles and
job IDs. Cost is 10 generation credits per variant, 30 total. These are art
review candidates only; no game rules, installed assets or animation jobs are
modified by this round.

## Reproduce the review

1. `python3 tools/art/prepare_adam_hires_refs.py` prepares the photo crops and
   head-excluded body reference with ImageMagick; it does not alter originals.
2. `python3 tools/art/make_adam_boss.py adam_boss_hires` resumes recorded jobs
   and skips downloaded results. It refuses ambiguous submission retries.
3. `python3 tools/art/review_adam_hires.py` writes the self-contained local
   `build/art/adam_boss_hires.html`.

The page compares C3/H1/H2/H3 enlarged face pixels, shows the three source
crops, and composes each sprite over Ditto Office Cubes at 220 scene pixels in
a 480×360 scene. It includes face/scene enlargement, size adjustment, room
dimming and individual transparent PNG downloads. Likeness selection remains
the user's decision.
