# Game sound, plan 1: make and approve the sounds — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A `tools/audio` pipeline that generates every Rune Raid sound from prompt files with free, commercially usable
generators, processes it into the form the game will use, and lets the user listen to every take and approve or reject
it; ends with the music audition approved, then the full set.

**Architecture:** Prompt sets in `audio/<set>/<set>.json` (committed). Engines (ACE-Step 1.5 for music, MOSS-SoundEffect
v2 for effects, an in-repo sfxr port for 8-bit blips) write raw takes to `build/audio/takes/` (ignored); `audiolib.py`
processes each take (trim, normalize, loop) into a preview; a local review server plays them and writes each choice
back into the set JSON. Approved masters go to `build/audio/approved/<set>/<id>.wav`. Nothing reaches the apps in this
plan: the installer and the in-game work are plans 2–4 (`cpp/sfx` rules; players and settings; Raid wiring).

**Tech Stack:** Python 3 scripts run with `uv run` (PEP 723 inline deps: `numpy`, `soundfile`), `ffmpeg`/`ffprobe`
(loudness), pytest via `uv run --with pytest`. ACE-Step 1.5 (MIT) in `$RR_ACESTEP_HOME` (default
`~/Developer/ACE-Step-1.5`), MOSS-SoundEffect v2 (Apache 2.0) through `$TTRPG_SFX_HOME/moss-sfx` (default
`~/Developer/ttrpg-sfx`, already installed there).

**Spec:** `docs/superpowers/specs/2026-12-07-game-sound-design.md` (section 4, "The asset pipeline", and the track list)

## Global Constraints

- Only free, commercially usable generators: ACE-Step 1.5 (MIT) or v1 (Apache 2.0), MOSS-SoundEffect v2 (Apache 2.0),
  the sfxr algorithm (MIT, DrPetter). **Never** Stable Audio (any version), PixelLab, MusicGen/AudioGen, MMAudio, Woosh,
  or paid services. Each engine's license is read from its official LICENSE file in Task 2/5 and recorded in
  `audio/LICENSES.md`.
- Every sound is approved by ear: status `pending` / `approved` (with take) / `rejected` (with note). Only approved
  takes are copied to `build/audio/approved/`.
- Music: instrumental, modern production with 16-bit JRPG instrumentation, 90–150 s, seamless loop, −18 LUFS.
  Effects: 0.1–1.5 s, peak −1 dBFS, edge fades baked. Stings: one-shot, peak −1 dBFS, 2–8 s.
- Generation is never part of a build (`tools/build-all.sh` is not touched).
- Raw takes and approved masters live under `build/` (ignored); only prompts, seeds and choices are committed
  *(plan's call: ~60 MB of masters stays out of git; a lost master is regenerated from its recorded seed, or re-picked)*.
- Commits only when the user asks; the steps below say "Commit" where a commit belongs once they do.

## Review Focus

1. Music loop seam: the preview loops through its seam (end → start) so a click is heard in review, not in the game —
   test `test_loop_crossfade_is_continuous` (Task 1).
2. Re-running generation must never overwrite an approved take or its status — `test_new_takes_keep_approved`
   (Task 2).
3. The review page is the only writer of status, and two quick clicks must not corrupt the JSON (atomic write) —
   `test_record_choice_atomic` (Task 3).
4. A silent or near-silent take (engines sometimes return silence) is flagged in review, not approved blindly —
   `test_silent_take_flagged` (Task 1).
5. A missing engine install fails with one clear line naming the env var, not a stack trace —
   `test_missing_engine_message` (Task 2).

---

## File Structure

| File | Responsibility |
|---|---|
| `audio/<set>/<set>.json` | prompts, per-item settings, takes (seed, engine), status (committed) |
| `audio/LICENSES.md` | each engine, its license, version, where checked |
| `tools/audio/audiolib.py` | set JSON load/save (atomic), status rules, processing (trim, peak, LUFS, loop, silence check) |
| `tools/audio/engines.py` | `acestep`, `moss`, `sfxr` adapters behind one `generate()` |
| `tools/audio/sfxr.py` | the sfxr synth (numpy port), parameters → WAV |
| `tools/audio/make_audio.py` | CLI: `make_audio.py <set> [ids] [--takes N]` |
| `tools/audio/review_audio.py` | CLI: `review_audio.py <set> --open`, local server on 127.0.0.1, approve/reject |
| `tools/audio/tests/test_*.py` | pytest |

Set JSON shape (every task uses it):

```json
{
  "set": "music", "engine": "acestep",
  "defaults": {"seconds": 120, "loop": true, "lufs": -18, "takes": 3},
  "items": [{
    "id": "wing_crypt", "cue": "music.wing.crypt", "prompt": "…", "bpm": 92,
    "takes": [{"n": 1, "seed": 4127, "engine": "acestep", "made": "2026-12-07"}],
    "status": "pending", "approvedTake": null, "note": ""
  }]
}
```

Item fields override `defaults`. Sets: `music`, `stings`, `sfx`, `ui`. Engines per set: `music` acestep; `stings`
acestep or sfxr per item (`"engine"` on the item); `sfx` moss (sfxr where the item says so); `ui` sfxr.

---

### Task 1: `audiolib` — set files, status rules, processing

**Files:**
- Create: `tools/audio/audiolib.py`, `tools/audio/tests/test_audiolib.py`, `tools/audio/tests/conftest.py` (writes
  synthetic WAVs: sine, silence, clicky loop)

**Interfaces:**
- Produces:
  - `load_set(name: str, root: Path = ROOT) -> dict`; `save_set(data: dict, root: Path = ROOT) -> None` (write temp
    file + `os.replace`)
  - `item_settings(data: dict, item: dict) -> dict` (defaults merged with item)
  - `take_paths(set_name: str, item_id: str, n: int) -> tuple[Path, Path]` → (`build/audio/takes/<set>/<id>/take_<n>.wav`,
    `…/take_<n>.preview.wav`)
  - `process(raw: Path, out: Path, settings: dict) -> dict` returns `{"seconds": float, "peak_db": float, "lufs": float,
    "silent": bool}`; music: loop + LUFS; others: trim + peak + 5 ms fades
  - `loop_crossfade(samples: np.ndarray, rate: int, xfade_s: float = 3.0) -> np.ndarray`
  - `record_choice(data: dict, item_id: str, status: str, take: int | None, note: str) -> dict` (pure; raises
    `ValueError` for an unknown id, a status not in `pending/approved/rejected`, or `approved` without an existing take)
  - `ROOT` = repo root

- [ ] **Step 1: Write the failing tests**

```python
def test_save_set_round_trip(tmp_root): data = {...}; save_set(data, tmp_root); assert load_set("music", tmp_root) == data
def test_item_settings_override(): assert item_settings({"defaults": {"seconds": 120, "loop": True}}, {"seconds": 90})["seconds"] == 90
def test_loop_crossfade_is_continuous(clicky_loop):  # 2 s of sine with a hard jump at the seam
    out = loop_crossfade(clicky_loop.samples, 44100, 0.5)
    seam = np.abs(out[-1] - out[0]); assert seam < 0.05          # end flows into start
    assert len(out) == len(clicky_loop.samples) - int(0.5 * 44100)
def test_process_music_hits_lufs(sine_wav, tmp_path): r = process(sine_wav, tmp_path/"p.wav", {"loop": True, "lufs": -18}); assert abs(r["lufs"] + 18) < 1.0
def test_process_effect_peak(sine_wav, tmp_path): r = process(sine_wav, tmp_path/"p.wav", {"loop": False}); assert abs(r["peak_db"] + 1.0) < 0.1
def test_process_trims_silence(padded_wav, tmp_path): r = process(padded_wav, tmp_path/"p.wav", {"loop": False}); assert r["seconds"] < 0.6  # 0.5 s tone in 2 s of silence
def test_silent_take_flagged(silence_wav, tmp_path): assert process(silence_wav, tmp_path/"p.wav", {"loop": False})["silent"] is True
def test_record_choice_rules():
    d = {"items": [{"id": "a", "takes": [{"n": 1}], "status": "pending", "approvedTake": None, "note": ""}]}
    assert record_choice(d, "a", "approved", 1, "")["items"][0]["approvedTake"] == 1
    with pytest.raises(ValueError): record_choice(d, "a", "approved", 2, "")
    with pytest.raises(ValueError): record_choice(d, "zz", "rejected", None, "x")
```

- [ ] **Step 2: Run, expect FAIL** — `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests/test_audiolib.py -q` → import error.
- [ ] **Step 3: Implement `audiolib.py`.** Silence: peak below −50 dBFS. LUFS by `ffmpeg -af loudnorm` two-pass
  (measure, then apply) on music; peak normalize in numpy. Trim: drop leading/trailing samples below −50 dBFS, keep
  10 ms before the first sound. Loop: equal-power crossfade of the last `xfade_s` over the first.
- [ ] **Step 4: Run, expect PASS** (same command, 8 passed).
- [ ] **Step 5: Commit** — `tools/audio/audiolib.py tools/audio/tests/` "Add tools/audio processing and set files".

### Task 2: engines and `make_audio.py`

**Files:**
- Create: `tools/audio/engines.py`, `tools/audio/sfxr.py`, `tools/audio/make_audio.py`,
  `tools/audio/tests/test_engines.py`, `tools/audio/tests/test_make_audio.py`, `audio/LICENSES.md`

**Interfaces:**
- Consumes: Task 1 (`load_set`, `save_set`, `item_settings`, `take_paths`, `process`).
- Produces:
  - `generate(engine: str, prompt: str | dict, seconds: float, seed: int, out: Path, bpm: int | None = None) -> None`
    (`prompt` is a dict of sfxr parameters for `sfxr`); raises `EngineMissing(msg)` naming the env var
  - `sfxr.render(params: dict, seed: int, rate: int = 44100) -> np.ndarray` (presets: `blip`, `pickup`, `powerup`,
    `hit`, `jump`, `laser`, `explosion` as base dicts the item may override)
  - CLI `make_audio.py <set> [ids…] [--takes N] [--dry-run]`: for each item (all, or the given ids) whose status is not
    `approved`, add N new takes (next free `n`, random seed recorded), generate, process to preview, append to
    `takes`, set status `pending`, save after each take (a crash keeps finished takes)

- [ ] **Step 1: Write the failing tests**

```python
def test_sfxr_deterministic(): a = sfxr.render(sfxr.PRESETS["blip"], 7); assert np.array_equal(a, sfxr.render(sfxr.PRESETS["blip"], 7))
def test_sfxr_seeds_differ(): assert not np.array_equal(sfxr.render(sfxr.PRESETS["hit"], 1), sfxr.render(sfxr.PRESETS["hit"], 2))
def test_acestep_command(monkeypatch): # captures the subprocess argv: instrumental, seconds, seed, bpm, out path present
def test_moss_command(monkeypatch):    # argv == [TTRPG_SFX_HOME/moss-sfx, prompt, out, str(seconds)] with seed passed the way moss supports
def test_missing_engine_message(monkeypatch, tmp_path):
    monkeypatch.setenv("RR_ACESTEP_HOME", str(tmp_path / "nope"))
    with pytest.raises(EngineMissing, match="RR_ACESTEP_HOME"): generate("acestep", "x", 10, 1, tmp_path / "o.wav")
def test_new_takes_keep_approved(fake_engine, tmp_root):  # item a approved take 1, item b pending
    run(["music", "--takes", "2"]); d = load_set("music", tmp_root)
    assert d["items"][0]["status"] == "approved" and len(d["items"][0]["takes"]) == 1
    assert [t["n"] for t in d["items"][1]["takes"]] == [1, 2]
def test_rejected_item_gets_new_takes_and_keeps_note(fake_engine, tmp_root): ...  # takes 1,2 kept; 3,4 added; status pending; note kept
```

- [ ] **Step 2: Run, expect FAIL** — `uv run --with pytest --with numpy --with soundfile pytest tools/audio/tests -q`.
- [ ] **Step 3: Install ACE-Step 1.5** following its official `docs/en/INSTALL.md` (macOS script, MLX backend) into
  `~/Developer/ACE-Step-1.5`; read its LICENSE and the model card's output terms; generate one 20 s test clip by hand;
  note the exact command (instrumental mode, duration, seed, bpm flags) — the adapter uses it. Read
  `ttrpg-sfx/MOSS-TTS/moss_soundeffect_v2` LICENSE and the model card. Write `audio/LICENSES.md` (engine, license,
  version/commit, date, link) including the sfxr port's MIT notice.
- [ ] **Step 4: Implement `engines.py`, `sfxr.py`, `make_audio.py`.** `sfxr.py` is a numpy port of the sfxr synth
  (square/saw/sine/noise, envelope, frequency slide, vibrato, arpeggio, duty sweep, low/high-pass), with the MIT
  notice in its header. Engines run as subprocesses; outputs not at 44.1 kHz are resampled in `process`.
- [ ] **Step 5: Run, expect PASS.**
- [ ] **Step 6: Commit** — "Add audio engines (ACE-Step, MOSS, sfxr) and make_audio".

### Task 3: the review server

**Files:**
- Create: `tools/audio/review_audio.py`, `tools/audio/tests/test_review_audio.py`

**Interfaces:**
- Consumes: Task 1 (`load_set`, `save_set`, `record_choice`, `take_paths`).
- Produces: CLI `review_audio.py <set> [--port 8790] [--open]`; `build_page(data: dict) -> str`;
  `handle_choice(set_name: str, body: dict) -> dict` (POST `/choice` body `{"id", "status", "take", "note"}`).

Page, per item: id, cue, prompt, status badge; one player per take (the **preview** file; music players loop through
the seam with Web Audio, not `<audio loop>`); per take APPROVE; one REJECT with a note box; a SILENT badge on silent
takes; filter buttons (pending / approved / rejected / all); a one-line summary ("12 pending · 30 approved · 2
rejected"). Approving copies the take's preview to `build/audio/approved/<set>/<id>.wav`; rejecting or un-approving
deletes it. Binds 127.0.0.1 only.

- [ ] **Step 1: Write the failing tests**

```python
def test_page_lists_every_take(sample_set): html = build_page(sample_set); assert html.count('data-take=') == 3
def test_page_marks_silent(sample_set_with_silent): assert 'SILENT' in build_page(sample_set_with_silent)
def test_approve_copies_preview(tmp_root): handle_choice("sfx", {"id": "a", "status": "approved", "take": 2, "note": ""}); assert (tmp_root/"build/audio/approved/sfx/a.wav").exists()
def test_reject_removes_approved_copy(tmp_root): ...  # approve then reject → file gone, status rejected, note saved
def test_record_choice_atomic(tmp_root): # 20 threads alternating approve/reject on two ids → load_set parses, each id has a valid status
```

- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** with `http.server.ThreadingHTTPServer`; a module lock around read-modify-write; the page
  is one HTML string with inline JS; audio served from `build/audio/takes/`.
- [ ] **Step 4: Run, expect PASS.** Then by hand: `tools/audio/review_audio.py ui --open` on a two-item sfxr test
  set, approve one, reject one, reload — choices persist.
- [ ] **Step 5: Commit** — "Add the audio review page".

### Task 4: music audition (user checkpoint)

**Files:**
- Create: `audio/music/music.json` with two items only: `wing_crypt` and `arena`.

Prompts follow the spec's style brief: modern production, 16-bit JRPG instrumentation (square/pulse lead, SNES-style
strings, harp arpeggios, timpani, light chip percussion), instrumental. `wing_crypt`: slow-mid tempo (~88–96 BPM), low
pipe organ, tolling bells, minor key, dungeon-crawl adventure. `arena`: fast (~150 BPM) duel theme, driving pulse bass,
heroic lead, chip snare. 120 s, loop.

- [ ] **Step 1:** `tools/audio/make_audio.py music --takes 4` — expect 8 takes, 8 previews, no SILENT.
- [ ] **Step 2:** `tools/audio/review_audio.py music --open` and **stop: the user listens and approves or rejects
  with notes.** Do not continue until they have judged every take.
- [ ] **Step 3:** If rejected: rewrite prompts from the notes, `make_audio.py music <ids> --takes 4`, back to Step 2.
  After two rejected rounds, offer ACE-Step v1 for one round (engine `acestep_v1`, add to `engines.py` and
  `LICENSES.md`).
- [ ] **Step 4: Commit** — `audio/music/music.json` "Music audition: Crypt and Arena approved".

### Task 5: the full sets (user checkpoints)

**Files:**
- Modify: `audio/music/music.json` (add the rest), Create: `audio/stings/stings.json`, `audio/sfx/sfx.json`,
  `audio/ui/ui.json`

Items (ids; `cue` = the spec's ids, e.g. `music.wing.<wing id>`):
- **music:** `menu`, `wing_<id>` for all 13 wing ids in `balance/balance.json` `wings` (`crypt` … `office_cubes`;
  moods per the spec; boss wings `lava_throne`, `castle_throne_room`, `jungle_boss_crater` as boss themes,
  `office_cubes` a playful boss theme), `arena`, `tourney_lobby`, `champion`.
- **stings** (`loop: false`): `victory`, `defeat`, `youre_up`, `run_start`.
- **sfx** (moss unless noted): `hit_fire`, `hit_ice`, `hit_holy`, `hit_poison`, `hit_physical`, `hit_weakness`
  (sfxr layer), `heal`, `shield`, `block`, `knockout`, `no_power` (sfxr), `poison_tick`, `power_gift`,
  `monster_windup`, `monster_hit`, `monster_death`, `boss_enter`, `room_cleared` (sfxr), `enrage`, `loot_pickup`
  (sfxr). 3 takes each.
- **ui** (sfxr): `tap`, `back`, `join`, `ready`, `card_pickup`, `card_drag`, `card_cast`, `card_return`, `card_draw`.
  4 takes each.

Batches keep each review short (user's checkpoints):
- [ ] **Step 1:** music, remaining 15 items: `make_audio.py music --takes 3`; review; regenerate rejects until every
  item is approved.
- [ ] **Step 2:** stings: same loop.
- [ ] **Step 3:** sfx: same loop.
- [ ] **Step 4:** ui: same loop.
- [ ] **Step 5:** Check: `uv run tools/audio/audiolib.py --summary` (add a `--summary` main that prints per set
  `approved/total` and fails if any item is not approved; test `test_summary_counts`) prints all sets complete; total
  size of `build/audio/approved/music` noted against the ~25–30 MB target after encoding (plan 2 encodes).
- [ ] **Step 6: Commit** — the four set JSONs "Approve every game sound".

## After this plan

Plan 2: `cpp/sfx` (catalog from the approved set JSONs, mapping, limiter, gain math) and `tools/audio/install_audio.py`
(approved only, AAC for `apple/Packages/RRNet/Sources/RRNet/Resources/Sound`, Ogg Vorbis for
`android/player-resources/assets/sound`, fails on a cue without an approved file). Plan 3: Apple and Cocos players and
the SOUND settings and switches. Plan 4: Raid wiring.
