# Ditto office room concepts

Three draft backgrounds generated with PixelLab `create_image_pro` on 2026-11-20.
The user authorized one first pass for all three rooms, within 75 generation credits.
Each submitted job quoted 25 credits and one 576×432 image.

`office_rooms.json` records the prompts, seed, source photo paths, style settings,
job IDs and costs. Source photos remain in `~/Downloads/adam`; they are not copied
into the repository. The photos are used only for architecture and landmarks;
the prompts explicitly remove all people and human reflections and provide clear
battle floor space. The generated images are drafts, not approved game assets.

The style reference is `references/great_hall.png`, copied unchanged from the
current main checkout's `art/castle_rooms/castle_great_hall.png`. It supplies
outline, detail and shading, while office colors come from the photos and prompt.
`references/jungle_courtyard.png` is copied unchanged from
`art/jungle_rooms/jungle_temple_courtyard.png` for review comparison only. These
references were newer uncommitted assets in the main checkout when this worktree
was created.

## Review

Run `python3 tools/art/review_office_rooms.py` from this worktree to rebuild
`build/art/office_rooms.html`. The page embeds all images and works locally without
a server. It includes the original photos, downloads, click-to-enlarge artwork,
existing game backgrounds, 28% game-style dimming and an optional existing-monster
overlay. The overlay is a composition mockup, not a running-game screenshot.

`python3 tools/art/make_office_rooms.py` resumes existing receipts and skips images
already downloaded. Receipts live in `build/art/office_receipts`. Do not delete
receipts or submission markers to retry a job with an uncertain status; inspect
the existing job first. Additional paid attempts require a new authorized budget.

These rooms have not been added to balance data, installed in either app, or
verified in the running game or on hardware.
