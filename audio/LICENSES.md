# Rune Raid sound: where each sound comes from

Every sound in the game is made by one of these generators and approved by ear (`tools/audio/review_audio.py`).
Only free, commercially usable generators are allowed. Stable Audio (any version) is **not** cleared for Ditto, and
PixelLab, MusicGen/AudioGen, MMAudio, Woosh and paid services are not used
(`docs/superpowers/specs/2026-12-07-game-sound-design.md`).

| Generator | Used for | License | Version checked | Checked where | Date |
|---|---|---|---|---|---|
| ACE-Step 1.5 | music, stings | MIT (code and models) | `ace-step/ACE-Step-1.5` commit `ca1e85f` | `LICENSE` in the repo; model cards on Hugging Face (`ACE-Step/Ace-Step1.5`) say generated music may be used commercially | 2026-12-07 |
| MOSS-SoundEffect v2.0 | combat and monster effects | Apache 2.0 | `OpenMOSS/MOSS-TTS` commit `ad99ec5`; weights `MOSS-SoundEffect-v2.0` | `MOSS-TTS/LICENSE`; model card `license: apache-2.0` | 2026-12-07 |
| sfxr (Python port in `tools/audio/sfxr.py`) | UI blips, card sounds, chip layers | MIT, © 2007 Tomas Pettersson | original sfxr | notice kept in `sfxr.py` | 2026-12-07 |

Each take records its generator and seed in its set file (`audio/<set>/<set>.json`).
