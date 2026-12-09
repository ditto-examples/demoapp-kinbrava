import json
import subprocess

import numpy as np
import pytest

import engines
import sfxr
from engines import EngineMissing, generate


def test_sfxr_deterministic():
    spec = {"preset": "blip"}
    assert np.array_equal(sfxr.render(spec, 7), sfxr.render(spec, 7))


def test_sfxr_seeds_differ():
    spec = {"preset": "hit"}
    assert not np.array_equal(sfxr.render(spec, 1), sfxr.render(spec, 2))


def test_sfxr_overrides_apply():
    assert sfxr.params_for({"preset": "blip", "params": {"base_freq": 0.9}}, 3)["base_freq"] == 0.9


def test_sfxr_every_preset_makes_sound():
    for preset in sfxr.PRESETS:
        s = sfxr.render({"preset": preset}, 11)
        assert 0 < len(s) <= 44100 * 4 and np.abs(s).max() > 0.01, preset


def test_sfxr_engine_writes_wav(tmp_path):
    out = tmp_path / "b.wav"
    generate("sfxr", {"preset": "pickup"}, 1.0, 5, out)
    assert out.exists() and out.stat().st_size > 1000


@pytest.fixture
def captured(monkeypatch, tmp_path):
    calls = []

    def fake_run(argv, **kw):
        calls.append((argv, kw))
        return subprocess.CompletedProcess(argv, 0, "", "")

    monkeypatch.setattr(engines.subprocess, "run", fake_run)
    home = tmp_path / "home"
    (home / ".venv" / "bin").mkdir(parents=True)
    (home / ".venv" / "bin" / "python").touch()
    return calls, home


def test_acestep_command(captured, monkeypatch, tmp_path):
    calls, home = captured
    monkeypatch.setenv("RR_ACESTEP_HOME", str(home))
    out = tmp_path / "t.wav"
    generate("acestep", "16-bit adventure theme", 120, 42, out, bpm=96)
    argv, kw = calls[0]
    assert argv[0] == str(home / ".venv" / "bin" / "python")
    assert argv[1].endswith("tools/audio/acestep_run.py")
    jobs = json.loads(open(argv[2]).read())
    assert jobs == [{"caption": "16-bit adventure theme", "seconds": 120, "seed": 42, "bpm": 96, "out": str(out)}]
    assert kw.get("cwd") == str(home) and kw.get("check") is True


def test_moss_command(captured, monkeypatch, tmp_path):
    calls, home = captured
    moss_dir = home / "MOSS-TTS" / "moss_soundeffect_v2"
    (moss_dir / ".venv" / "bin").mkdir(parents=True)
    (moss_dir / ".venv" / "bin" / "python").touch()
    (home / "models" / "MOSS-SoundEffect-v2.0").mkdir(parents=True)
    monkeypatch.setenv("TTRPG_SFX_HOME", str(home))
    out = tmp_path / "m.wav"
    monkeypatch.chdir(tmp_path)
    generate("moss", "a sword hitting a shield", 1.5, 9, "rel/m.wav")
    argv, kw = calls[0]
    # One batch process in the MOSS venv; our runner writes the WAV (torchaudio.save needs an ffmpeg torchcodec
    # can load, which a newer Homebrew ffmpeg breaks).
    assert argv[0] == str(moss_dir / ".venv" / "bin" / "python") and argv[1].endswith("tools/audio/moss_run.py")
    cfg = json.loads(open(argv[2]).read())
    assert cfg["model_dir"] == str(home / "models" / "MOSS-SoundEffect-v2.0")
    assert cfg["device"] == "mps" and cfg["torch_dtype"] == "float32"
    assert cfg["jobs"] == [{"prompt": "a sword hitting a shield", "seconds": 1.5, "seed": 9, "steps": 100,
                            "out": str(tmp_path / "rel" / "m.wav")}]
    assert kw["env"]["PYTORCH_ENABLE_MPS_FALLBACK"] == "1" and kw["cwd"] == str(moss_dir)


def test_missing_engine_message(monkeypatch, tmp_path):
    monkeypatch.setenv("RR_ACESTEP_HOME", str(tmp_path / "nope"))
    with pytest.raises(EngineMissing, match="RR_ACESTEP_HOME"):
        generate("acestep", "x", 10, 1, tmp_path / "o.wav")
    monkeypatch.setenv("TTRPG_SFX_HOME", str(tmp_path / "nope"))
    with pytest.raises(EngineMissing, match="TTRPG_SFX_HOME"):
        generate("moss", "x", 1, 1, tmp_path / "o.wav")


def test_unknown_engine(tmp_path):
    with pytest.raises(ValueError):
        generate("stable-audio", "x", 1, 1, tmp_path / "o.wav")


def test_acestep_out_is_absolute(captured, monkeypatch, tmp_path):
    calls, home = captured
    monkeypatch.setenv("RR_ACESTEP_HOME", str(home))
    monkeypatch.chdir(tmp_path)
    generate("acestep", "x", 20, 1, "rel/t.wav")  # the runner works in the ACE-Step checkout, not here
    job = json.loads(open(calls[0][0][2]).read())[0]
    assert job["out"] == str(tmp_path / "rel" / "t.wav")
