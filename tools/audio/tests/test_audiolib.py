import json
import threading

import numpy as np
import pytest

from audiolib import item_settings, load_set, loop_crossfade, process, record_choice, save_set


def _set():
    return {"set": "music", "engine": "acestep", "defaults": {"seconds": 120, "loop": True},
            "items": [{"id": "a", "takes": [{"n": 1}], "status": "pending", "approvedTake": None, "note": ""}]}


def test_save_set_round_trip(tmp_root):
    data = _set()
    save_set(data, tmp_root)
    assert load_set("music", tmp_root) == data


def test_item_settings_override():
    s = item_settings({"defaults": {"seconds": 120, "loop": True}}, {"seconds": 90})
    assert s["seconds"] == 90 and s["loop"] is True


def test_loop_crossfade_is_continuous(clicky_loop):
    src = clicky_loop.samples
    assert np.abs(src[-1] - src[0]).max() > 0.2  # the fixture really clicks
    out = loop_crossfade(src, 44100, 0.5)
    assert np.abs(out[-1] - out[0]).max() < 0.05
    assert len(out) == len(src) - int(0.5 * 44100)


def test_process_music_hits_lufs(sine_wav, tmp_path):
    r = process(sine_wav, tmp_path / "p.wav", {"loop": True, "lufs": -18, "xfade": 0.5})
    assert abs(r["lufs"] + 18) < 1.0


def test_process_effect_peak(sine_wav, tmp_path):
    r = process(sine_wav, tmp_path / "p.wav", {"loop": False})
    assert abs(r["peak_db"] + 1.0) < 0.1


def test_process_trims_silence(padded_wav, tmp_path):
    r = process(padded_wav, tmp_path / "p.wav", {"loop": False})
    assert r["seconds"] < 0.6


def test_silent_take_flagged(silence_wav, tmp_path):
    assert process(silence_wav, tmp_path / "p.wav", {"loop": False})["silent"] is True


def test_record_choice_rules():
    d = _set()
    assert record_choice(d, "a", "approved", 1, "")["items"][0]["approvedTake"] == 1
    with pytest.raises(ValueError):
        record_choice(d, "a", "approved", 2, "")
    with pytest.raises(ValueError):
        record_choice(d, "zz", "rejected", None, "x")
    with pytest.raises(ValueError):
        record_choice(d, "a", "maybe", None, "")
    r = record_choice(d, "a", "rejected", None, "too slow")
    assert r["items"][0]["status"] == "rejected" and r["items"][0]["approvedTake"] is None and r["items"][0]["note"] == "too slow"


def test_summary_counts(tmp_root, capsys):
    import hashlib
    from audiolib import approved_path, main, summary
    h = hashlib.sha256(b"RIFF").hexdigest()
    done = {"set": "ui", "items": [{"id": "tap", "status": "approved", "approvedTake": 1, "approvedSha256": h}]}
    part = {"set": "sfx", "items": [{"id": "heal", "status": "approved", "approvedTake": 2, "approvedSha256": h},
                                    {"id": "block", "status": "pending", "approvedTake": None},
                                    {"id": "ghost", "status": "approved", "approvedTake": 1,
                                     "approvedSha256": h},  # file missing
                                    {"id": "cut", "status": "approved", "approvedTake": 1,
                                     "approvedSha256": h}]}  # file cut short
    save_set(done, tmp_root)
    save_set(part, tmp_root)
    for s, i in (("ui", "tap"), ("sfx", "heal"), ("sfx", "cut")):
        p = approved_path(s, i, tmp_root)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(b"RI" if i == "cut" else b"RIFF")
    assert summary(tmp_root) == [("sfx", 1, 4, ["block", "ghost", "cut"]), ("ui", 1, 1, [])]
    assert main(["--summary"], tmp_root) == 1
    out = capsys.readouterr().out
    assert "sfx 1/4" in out and "block" in out and "ghost" in out and "ui 1/1" in out
    save_set({"set": "sfx", "items": part["items"][:1]}, tmp_root)
    assert main(["--summary"], tmp_root) == 0
    assert "all sets complete" in capsys.readouterr().out
