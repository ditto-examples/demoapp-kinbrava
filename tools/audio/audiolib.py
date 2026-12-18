#!/usr/bin/env -S uv run --script
# /// script
# dependencies = ["numpy", "soundfile"]
# ///
"""Rune Raid sound sets: the set files, the approval rules and the processing every take goes through.

A set is audio/<set>/<set>.json (prompts, takes, choices; committed). Raw takes and their processed previews live in
build/audio/takes/<set>/<id>/ (ignored); an approved take's preview is copied to build/audio/approved/<set>/<id>.wav.

Processing (see docs/superpowers/specs/2026-12-07-game-sound-design.md, section 4):
  music (loop: true)   crossfade the tail over the head so it loops without a click, then loudness to `lufs` (-18)
  everything else      trim silence, peak to -1 dBFS, 5 ms fades at both edges

tools/audio/audiolib.py --summary prints approved/total per set and exits 1 until every item has an approved file.
"""
from __future__ import annotations

import contextlib
import fcntl
import hashlib
import json
import os
import shutil
import re
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
import soundfile as sf

ROOT = Path(__file__).resolve().parents[2]
RATE = 44100
STATUSES = ("pending", "approved", "rejected")
SILENT_DB = -50.0      # a take whose peak is below this is silent
PEAK_DB = -1.0         # one-shots peak here
FADE_S = 0.005         # edge fades baked into one-shots
PRE_ROLL_S = 0.010     # kept before the first sound when trimming


# ── set files ──────────────────────────────────────────────────────────────────────────────────────────────────────

def set_path(name: str, root: Path = ROOT) -> Path:
    return Path(root) / "audio" / name / f"{name}.json"


def load_set(name: str, root: Path = ROOT) -> dict:
    return json.loads(set_path(name, root).read_text())


def save_set(data: dict, root: Path = ROOT) -> None:
    """Write atomically (temp file + rename), so a crash or two quick choices never leave half a file."""
    path = set_path(data["set"], root)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}.", suffix=".tmp")
    with os.fdopen(fd, "w") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")
    os.replace(tmp, path)


@contextlib.contextmanager
def locked_set(name: str, root: Path = ROOT):
    """Load a set under a file lock shared by every tool, and save it on a clean exit. Every read-change-write of a
    set goes through here, so the review page and make_audio never overwrite each other's changes."""
    lock = root / "build" / "audio" / "locks" / f"{name}.lock"
    lock.parent.mkdir(parents=True, exist_ok=True)
    with open(lock, "w") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        data = load_set(name, root)
        yield data
        save_set(data, root)


def file_sha256(path: Path) -> str:
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def install_approved(src: Path, dest: Path) -> str:
    """Copy a take's preview to its approved place atomically (temp file + rename); returns the copy's sha256."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=dest.parent, prefix=f".{dest.name}.", suffix=".tmp")
    os.close(fd)
    try:
        shutil.copyfile(src, tmp)
        os.replace(tmp, dest)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    return file_sha256(dest)


def approved_ok(set_name: str, item: dict, root: Path = ROOT) -> bool:
    """Approved, and the approved file is there with the sha256 recorded when it was approved."""
    path = approved_path(set_name, item["id"], root)
    return (item.get("status") == "approved" and path.exists()
            and item.get("approvedSha256") == file_sha256(path))


def item_settings(data: dict, item: dict) -> dict:
    return {**data.get("defaults", {}), **{k: v for k, v in item.items() if k not in ("takes",)}}


def take_paths(set_name: str, item_id: str, n: int, root: Path = ROOT) -> tuple[Path, Path]:
    d = Path(root) / "build" / "audio" / "takes" / set_name / item_id
    return d / f"take_{n}.wav", d / f"take_{n}.preview.wav"


def approved_path(set_name: str, item_id: str, root: Path = ROOT) -> Path:
    return Path(root) / "build" / "audio" / "approved" / set_name / f"{item_id}.wav"


def find_item(data: dict, item_id: str) -> dict:
    for item in data["items"]:
        if item["id"] == item_id:
            return item
    raise ValueError(f"no item {item_id!r} in set {data.get('set')!r}")


def record_choice(data: dict, item_id: str, status: str, take: int | None, note: str) -> dict:
    """The only way a status changes. Returns the updated data (also changed in place)."""
    if status not in STATUSES:
        raise ValueError(f"status must be one of {STATUSES}, not {status!r}")
    item = find_item(data, item_id)
    if status == "approved":
        if take not in {t["n"] for t in item.get("takes", [])}:
            raise ValueError(f"{item_id}: no take {take!r} to approve")
        item["approvedTake"] = take
    else:
        item["approvedTake"] = None
    item["status"] = status
    item["note"] = note or ""
    return data


# ── processing ─────────────────────────────────────────────────────────────────────────────────────────────────────

def _db(x: float) -> float:
    return 20 * np.log10(x) if x > 0 else float("-inf")


def _peak(samples: np.ndarray) -> float:
    return float(np.abs(samples).max()) if samples.size else 0.0


def loop_crossfade(samples: np.ndarray, rate: int, xfade_s: float = 3.0) -> np.ndarray:
    """Equal-power crossfade of the last `xfade_s` over the first, so the end flows into the start.

    The result is `xfade_s` shorter: it starts with the blended head and ends on the sample just before the tail
    began, which is the sample before the result's first one.
    """
    x = int(xfade_s * rate)
    if x <= 0 or len(samples) <= 2 * x:
        raise ValueError(f"clip of {len(samples) / rate:.2f} s is too short for a {xfade_s} s crossfade")
    t = (np.arange(x) / x).reshape(-1, *([1] * (samples.ndim - 1)))
    fade_in, fade_out = np.sin(t * np.pi / 2), np.cos(t * np.pi / 2)
    head, tail = samples[:x], samples[-x:]
    return np.concatenate([head * fade_in + tail * fade_out, samples[x:-x]]).astype(samples.dtype)


def _trim(samples: np.ndarray, rate: int) -> np.ndarray:
    level = np.abs(samples).max(axis=1) if samples.ndim > 1 else np.abs(samples)
    loud = np.nonzero(level > 10 ** (SILENT_DB / 20))[0]
    if not loud.size:
        return samples
    start = max(0, loud[0] - int(PRE_ROLL_S * rate))
    return samples[start:loud[-1] + 1]


def _fade_edges(samples: np.ndarray, rate: int) -> np.ndarray:
    n = min(int(FADE_S * rate), len(samples) // 2)
    if n:
        ramp = np.linspace(0, 1, n).reshape(-1, *([1] * (samples.ndim - 1)))
        samples = samples.copy()
        samples[:n] *= ramp
        samples[-n:] *= ramp[::-1]
    return samples


def measure_lufs(path: Path) -> float | None:
    """Integrated loudness (EBU R128) by ffmpeg's loudnorm; None when ffmpeg can't measure it (too short or silent)."""
    out = subprocess.run(["ffmpeg", "-hide_banner", "-nostats", "-i", str(path), "-af", "loudnorm=print_format=json",
                          "-f", "null", "-"], capture_output=True, text=True).stderr
    m = re.search(r'"input_i"\s*:\s*"(-?[\d.inf]+)"', out)
    if not m:
        return None
    v = float(m.group(1))
    return v if np.isfinite(v) else None


def _write(path: Path, samples: np.ndarray, rate: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    sf.write(path, samples, rate, subtype="PCM_24")


def _resample(samples: np.ndarray, rate: int) -> np.ndarray:
    if rate == RATE:
        return samples
    n = int(round(len(samples) * RATE / rate))
    src, dst = np.arange(len(samples)), np.linspace(0, len(samples) - 1, n)
    if samples.ndim == 1:
        return np.interp(dst, src, samples).astype(np.float32)
    return np.stack([np.interp(dst, src, samples[:, c]) for c in range(samples.shape[1])], axis=1).astype(np.float32)


def process(raw: Path, out: Path, settings: dict) -> dict:
    """Turn a raw take into the form the game will use. Returns its seconds, peak, loudness and whether it is silent."""
    samples, rate = sf.read(raw, dtype="float32", always_2d=False)
    samples, rate = _resample(samples, rate), RATE
    silent = _db(_peak(samples)) < SILENT_DB
    if not silent:
        if settings.get("loop"):
            samples = loop_crossfade(samples, rate, float(settings.get("xfade", 3.0)))
            _write(out, samples, rate)
            lufs = measure_lufs(out)
            if lufs is not None:
                gain = 10 ** ((float(settings.get("lufs", -18)) - lufs) / 20)
                ceiling = 10 ** (PEAK_DB / 20)
                samples = samples * min(gain, ceiling / max(_peak(samples), 1e-9))
        else:
            samples = _trim(samples, rate)
            samples = samples * (10 ** (PEAK_DB / 20) / _peak(samples))
            samples = _fade_edges(samples, rate)
    _write(out, samples, rate)
    return {"seconds": len(samples) / rate, "peak_db": round(_db(_peak(samples)), 2),
            "lufs": measure_lufs(out), "silent": bool(silent)}


def summary(root: Path = ROOT) -> list[tuple[str, int, int, list[str]]]:
    """Per set under audio/: (set, approved, total, ids still missing). An item counts only when it is approved
    and its approved file exists with the recorded sha256."""
    rows = []
    for path in sorted((root / "audio").glob("*/*.json")):
        if path.stem != path.parent.name:
            continue
        data = load_set(path.stem, root)
        missing = [i["id"] for i in data["items"] if not approved_ok(path.stem, i, root)]
        rows.append((path.stem, len(data["items"]) - len(missing), len(data["items"]), missing))
    return rows


def main(argv: list[str], root: Path = ROOT) -> int:
    if argv != ["--summary"]:
        print(__doc__)
        return 0
    rows = summary(root)
    for name, ok, total, missing in rows:
        print(f"{name} {ok}/{total}" + (f"  missing: {', '.join(missing)}" if missing else ""))
    if rows and all(not m for *_, m in rows):
        print("all sets complete")
        return 0
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
