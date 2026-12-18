#!/usr/bin/env -S uv run --script
# /// script
# dependencies = ["numpy", "soundfile"]
# ///
"""Installs the approved sounds into both apps, encoded per platform (spec section 4).

  Apple    apple/Packages/RRNet/Sources/RRNet/Resources/Sound/<cue>.m4a   music and stings, AAC ~96 kbps
                                                            <cue>.caf   effects and UI, 16-bit LPCM (no AAC delay)
  Android  android/player-resources/assets/sound/<cue>.ogg               everything, Ogg Vorbis ~q3

Only approved takes go in, and only when every set is complete (`audiolib.py --summary`: approved, file present,
sha256 as recorded); otherwise nothing is written. Each file is written under a temp name and renamed. Files in the
two sound folders that no cue owns are removed. cpp/sfx/src/CatalogData.inc is regenerated when it is stale.
audio/installed.json records which approved file (sha256) each installed file was made from, so an unchanged sound
is not encoded again (Vorbis output differs run to run, which would churn git).

  tools/audio/install_audio.py           install, print the sizes
  tools/audio/install_audio.py --check   exit 1 on a missing, extra or out-of-date file, or a stale catalog
                                         (hidden files such as .DS_Store are not extra)

Needs ffmpeg (AAC, CAF). Vorbis is written with soundfile/libsndfile: Homebrew's ffmpeg 9 has no libvorbis.
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import soundfile as sf  # noqa: E402

import gen_catalog  # noqa: E402
from audiolib import ROOT, approved_path, file_sha256, load_set, summary  # noqa: E402

BLOCK_FRAMES = 32768          # one big write segfaults libsndfile 1.2.2 on a 2-minute loop (seen 2026-12-09)
VORBIS_QUALITY = 0.7          # soundfile's compression_level: 0.7 ≈ Vorbis q3
AAC_BITRATE = "96k"
# Part of each installed file's record: changing the encoding re-encodes everything.
ENCODING = f"apple:aac-{AAC_BITRATE}/caf-s16;android:vorbis-{VORBIS_QUALITY}"


class InstallError(Exception):
    pass


def default_dirs(root: Path = ROOT) -> tuple[Path, Path]:
    root = Path(root)
    return (root / "apple" / "Packages" / "RRNet" / "Sources" / "RRNet" / "Resources" / "Sound",
            root / "android" / "player-resources" / "assets" / "sound")


def manifest_path(root: Path = ROOT) -> Path:
    return Path(root) / "audio" / "installed.json"


def apple_ext(category: str) -> str:
    return "m4a" if category in ("Music", "Sting") else "caf"


def wanted(entries: list[dict]) -> dict[str, dict[str, dict]]:
    """Per platform: file name → its catalog entry."""
    return {"apple": {f"{e['cue']}.{apple_ext(e['category'])}": e for e in entries},
            "android": {f"{e['cue']}.ogg": e for e in entries}}


def _tmp_beside(dest: Path) -> Path:
    # Hidden, with the real extension last so ffmpeg picks the muxer from it.
    fd, tmp = tempfile.mkstemp(dir=dest.parent, prefix=f".{dest.stem}.", suffix=dest.suffix)
    os.close(fd)
    return Path(tmp)


def _atomic(dest: Path, write) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = _tmp_beside(dest)
    try:
        write(tmp)
        os.replace(tmp, dest)
    finally:
        if tmp.exists():
            tmp.unlink()


def encode_apple(src: Path, dest: Path, category: str) -> None:
    codec = ["-c:a", "aac", "-b:a", AAC_BITRATE] if apple_ext(category) == "m4a" else ["-c:a", "pcm_s16le"]

    def write(tmp: Path) -> None:
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(src), *codec, str(tmp)], check=True)

    _atomic(dest, write)


def encode_android(src: Path, dest: Path) -> None:
    def write(tmp: Path) -> None:
        with sf.SoundFile(src) as inp, sf.SoundFile(tmp, "w", samplerate=inp.samplerate, channels=inp.channels,
                                                   format="OGG", subtype="VORBIS",
                                                   compression_level=VORBIS_QUALITY) as out:
            for block in inp.blocks(blocksize=BLOCK_FRAMES, dtype="float32", always_2d=True):
                out.write(block)

    _atomic(dest, write)


def _load_manifest(root: Path) -> dict:
    p = manifest_path(root)
    return json.loads(p.read_text()) if p.exists() else {}


def _save_manifest(root: Path, data: dict) -> None:
    p = manifest_path(root)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(dict(sorted(data.items())), indent=2) + "\n")


def _record(e: dict) -> str:
    return f"{e['sha256']}|{ENCODING}"


def _entries(root: Path) -> list[dict]:
    """The catalog entries with their approved file and its sha256; InstallError unless every set is complete."""
    missing = [f"{name}: {', '.join(ids)}" for name, _, _, ids in summary(root) if ids]
    if missing:
        raise InstallError("not every sound is approved (audiolib.py --summary): " + "; ".join(missing))
    try:
        entries = gen_catalog.entries(root)
    except ValueError as err:
        raise InstallError(str(err)) from err
    shas = {(name, i["id"]): i.get("approvedSha256") for name, *_ in gen_catalog.SETS
            if gen_catalog.set_path(name, root).exists() for i in load_set(name, root)["items"]}
    for e in entries:
        e["src"] = approved_path(e["set"], e["id"], root)
        e["sha256"] = shas[(e["set"], e["id"])]
    return entries


def install(root: Path = ROOT, apple_dir: Path | None = None, android_dir: Path | None = None) -> dict:
    root = Path(root)
    d_apple, d_android = default_dirs(root)
    dirs = {"apple": Path(apple_dir or d_apple), "android": Path(android_dir or d_android)}
    entries = _entries(root)  # refuses before anything is written

    inc = gen_catalog.inc_path(root)
    text = gen_catalog.render(root)
    if not inc.exists() or inc.read_text() != text:
        inc.parent.mkdir(parents=True, exist_ok=True)
        inc.write_text(text)

    manifest = _load_manifest(root)
    result = {}
    for platform, files in wanted(entries).items():
        folder = dirs[platform]
        folder.mkdir(parents=True, exist_ok=True)
        for stale in folder.iterdir():
            if stale.is_file() and stale.name not in files:
                stale.unlink()
                manifest.pop(f"{platform}/{stale.name}", None)
        written = 0
        for name, e in files.items():
            dest, key = folder / name, f"{platform}/{name}"
            if dest.exists() and manifest.get(key) == _record(e):
                continue
            if platform == "apple":
                encode_apple(e["src"], dest, e["category"])
            else:
                encode_android(e["src"], dest)
            manifest[key] = _record(e)
            written += 1
        sizes = {name: (folder / name).stat().st_size for name in files}
        result[platform] = {"files": len(files), "written": written, "bytes": sum(sizes.values()),
                            "music_bytes": sum(s for n, s in sizes.items() if files[n]["category"] == "Music")}
    _save_manifest(root, {k: v for k, v in manifest.items()
                          if k.split("/", 1)[0] in result})
    return result


def check(root: Path = ROOT, apple_dir: Path | None = None, android_dir: Path | None = None) -> list[str]:
    root = Path(root)
    d_apple, d_android = default_dirs(root)
    dirs = {"apple": Path(apple_dir or d_apple), "android": Path(android_dir or d_android)}
    problems = []
    try:
        entries = _entries(root)
    except InstallError as err:
        return [str(err)]
    inc = gen_catalog.inc_path(root)
    if not inc.exists() or inc.read_text() != gen_catalog.render(root):
        problems.append(f"{inc.relative_to(root)} is out of date (run tools/audio/gen_catalog.py)")
    manifest = _load_manifest(root)
    for platform, files in wanted(entries).items():
        folder = dirs[platform]
        # Hidden files (Finder's .DS_Store) are not stray sounds; any other extra file is.
        present = {p.name for p in folder.iterdir()
                   if p.is_file() and not p.name.startswith(".")} if folder.exists() else set()
        for name, e in files.items():
            if name not in present:
                problems.append(f"{platform}: {e['cue']} missing ({name})")
            elif manifest.get(f"{platform}/{name}") != _record(e):
                problems.append(f"{platform}: {e['cue']} out of date (its approved file changed since the install)")
        for name in sorted(present - files.keys()):
            problems.append(f"{platform}: {name} has no cue")
    return problems


def _mb(n: int) -> str:
    return f"{n / 1e6:.1f} MB"


def main(argv: list[str], root: Path = ROOT) -> int:
    apple, android = default_dirs(root)
    if argv == ["--check"]:
        problems = check(root, apple, android)
        for p in problems:
            print(p, file=sys.stderr)
        return 1 if problems else 0
    if argv:
        print(__doc__)
        return 2
    try:
        result = install(root, apple, android)
    except InstallError as err:
        print(f"install_audio: {err}", file=sys.stderr)
        return 1
    for platform, r in result.items():
        print(f"{platform}: {r['files']} files ({r['written']} written), {_mb(r['bytes'])}, "
              f"music {_mb(r['music_bytes'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
