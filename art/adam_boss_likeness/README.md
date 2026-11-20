# Adam likeness — second pass

The user preferred original variant C's direction but found the first pass's
likeness insufficient. This set keeps C as the body/pose and pixel-style reference,
and uses tight photographic head crops to focus generation on facial structure.
The monster style reference, office background reference and standing photograph
were removed from the generation inputs. Office Main is still used in previews.

- C1: casual portrait, broad smile and swept hair.
- C2: business portrait, shorter hair and fuller face.
- C3: both portraits, combined facial structure and smiling expression.

All three keep the open-hand gesture, black shirt, blue jeans and clean-shaven
requirement. The model retained much of C's original framing; the changes are
concentrated in the smile, cheeks, jaw and hairline. They remain draft likeness
studies for the user to assess, not an approved likeness.

Generated 2026-11-20 with `create_image_pro`: 10 credits each, 30 for this pass.
The JSON manifest records exact prompts, seeds, job IDs, cost and photo crop
coordinates. Original C and all first-pass assets are preserved.

Rebuild review: `python3 tools/art/review_adam_boss.py adam_boss_likeness` →
`build/art/adam_boss_likeness.html`. It includes enlarged face pixels from original
C and each new sprite, the cropped photos, full sprites and Office Main previews.

Resume existing jobs: `python3 tools/art/make_adam_boss.py adam_boss_likeness`.
Do not clear saved job IDs to initiate additional paid attempts without an
authorized budget.

The photo preparation uses `sips`: first crop, then resize in a separate command.
Casual photo: crop height 320, width 260, top offset 0, left offset 140. Business
photo: crop height 800, width 620, top offset 20, left offset 250. Resize each
photographic crop to longest side 256. Output PNGs live in
`build/art/adam_likeness_refs/{fish_face,business_face}.png`. Generated pixel art
is not resized or altered; enlarged faces on the webpage are CSS previews only.

Validation: all three are 256×256 RGBA PNGs with transparent corners and over
53,000 fully transparent pixels each. Inspected all sprites and the browser face
comparison. No app integration or hardware verification is claimed.
