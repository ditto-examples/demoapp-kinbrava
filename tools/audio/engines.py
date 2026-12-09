"""The sound generators Rune Raid may use: only free, commercially usable ones (audio/LICENSES.md).

  acestep  ACE-Step 1.5 (MIT), music, in $RR_ACESTEP_HOME (default ~/Developer/ACE-Step-1.5), MLX on Apple Silicon
  moss     MOSS-SoundEffect v2 (Apache 2.0), effects, in $TTRPG_SFX_HOME (default ~/Developer/ttrpg-sfx), on MPS
  sfxr     the 8-bit synth in sfxr.py (MIT), in-process

Never Stable Audio, PixelLab, MusicGen/AudioGen, MMAudio, Woosh or a paid service
(docs/superpowers/specs/2026-12-07-game-sound-design.md).
"""
from __future__ import annotations

import json
import os
import subprocess
import tempfile
from pathlib import Path

import soundfile as sf

import sfxr

HERE = Path(__file__).resolve().parent
ENGINES = ("acestep", "moss", "sfxr")


class EngineMissing(RuntimeError):
    pass


def _home(var: str, default: str) -> Path:
    return Path(os.environ.get(var) or os.path.expanduser(default))


def _need(path: Path, var: str, what: str) -> None:
    if not path.exists():
        raise EngineMissing(f"{what} not found at {path}; install it or point {var} at it")


def acestep_home() -> Path:
    return _home("RR_ACESTEP_HOME", "~/Developer/ACE-Step-1.5")


def _acestep(jobs: list[dict]) -> None:
    home = acestep_home()
    python = home / ".venv" / "bin" / "python"
    _need(python, "RR_ACESTEP_HOME", "ACE-Step 1.5 (run `uv sync` in it)")
    fd, path = tempfile.mkstemp(suffix=".json", prefix="acestep-jobs-")
    with os.fdopen(fd, "w") as f:
        json.dump([{"caption": j["prompt"], "seconds": j["seconds"], "seed": j["seed"], "bpm": j.get("bpm"),
                    "out": str(Path(j["out"]).resolve())} for j in jobs], f)
    # One process for the whole batch: the models load once.
    subprocess.run([str(python), str(HERE / "acestep_run.py"), path], cwd=str(home), check=True)


def _moss(jobs: list[dict]) -> None:
    home = _home("TTRPG_SFX_HOME", "~/Developer/ttrpg-sfx")
    moss_dir = home / "MOSS-TTS" / "moss_soundeffect_v2"
    python, model = moss_dir / ".venv" / "bin" / "python", home / "models" / "MOSS-SoundEffect-v2.0"
    _need(python, "TTRPG_SFX_HOME", "MOSS-SoundEffect v2 (ttrpg-sfx `./setup.sh --with-moss`)")
    _need(model, "TTRPG_SFX_HOME", "the MOSS-SoundEffect-v2.0 weights")
    # As ttrpg-sfx's moss-sfx wrapper, plus a seed, in one process for the whole batch (the model loads once); our
    # runner writes the WAV itself because torchaudio.save goes through torchcodec, which can't load Homebrew's ffmpeg 9.
    env = {**os.environ, "PYTORCH_ENABLE_MPS_FALLBACK": "1", "TORCHDYNAMO_DISABLE": "1"}
    fd, path = tempfile.mkstemp(suffix=".json", prefix="moss-jobs-")
    with os.fdopen(fd, "w") as f:
        json.dump({"model_dir": str(model), "device": "mps", "torch_dtype": "float32",
                   "jobs": [{"prompt": j["prompt"], "seconds": j["seconds"], "seed": j["seed"],
                             "steps": j.get("steps", 100), "out": str(Path(j["out"]).resolve())} for j in jobs]}, f)
    subprocess.run([str(python), str(HERE / "moss_run.py"), path], cwd=str(moss_dir), env=env, check=True)


def _sfxr(jobs: list[dict]) -> None:
    for j in jobs:
        sf.write(j["out"], sfxr.render(j["prompt"], j["seed"]), 44100)


def generate_batch(engine: str, jobs: list[dict]) -> None:
    """jobs: {"prompt", "seconds", "seed", "out", "bpm"?}. Each out is written as a WAV; a failure raises."""
    if engine not in ENGINES:
        raise ValueError(f"unknown engine {engine!r}; one of {ENGINES}")
    for j in jobs:
        Path(j["out"]).parent.mkdir(parents=True, exist_ok=True)
    {"acestep": _acestep, "moss": _moss, "sfxr": _sfxr}[engine](jobs)


def generate(engine: str, prompt, seconds: float, seed: int, out: Path, bpm: int | None = None) -> None:
    generate_batch(engine, [{"prompt": prompt, "seconds": seconds, "seed": seed, "out": out, "bpm": bpm}])
