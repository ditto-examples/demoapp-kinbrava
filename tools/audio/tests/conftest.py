"""Shared fixtures: a throwaway repo root and synthetic WAVs."""
import sys
from pathlib import Path
from types import SimpleNamespace

import numpy as np
import pytest
import soundfile as sf

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

RATE = 44100


def _tone(seconds, freq=440.0, amp=0.3):
    t = np.arange(int(seconds * RATE)) / RATE
    return (amp * np.sin(2 * np.pi * freq * t)).astype(np.float32)


@pytest.fixture
def tmp_root(tmp_path):
    (tmp_path / "audio").mkdir()
    return tmp_path


@pytest.fixture
def sine_wav(tmp_path):
    p = tmp_path / "sine.wav"
    sf.write(p, np.stack([_tone(3.0)] * 2, axis=1), RATE)
    return p


@pytest.fixture
def padded_wav(tmp_path):
    p = tmp_path / "padded.wav"
    z = np.zeros(int(0.75 * RATE), dtype=np.float32)
    sf.write(p, np.concatenate([z, _tone(0.5), z]), RATE)
    return p


@pytest.fixture
def silence_wav(tmp_path):
    p = tmp_path / "silence.wav"
    sf.write(p, np.zeros(RATE, dtype=np.float32), RATE)
    return p


@pytest.fixture
def clicky_loop():
    # 2 s of a 440 Hz tone that ends on a peak while it starts at zero: a hard jump at the seam.
    s = _tone(2.0 + 0.25 / 440 + 1 / RATE)
    return SimpleNamespace(samples=np.stack([s, s], axis=1))
