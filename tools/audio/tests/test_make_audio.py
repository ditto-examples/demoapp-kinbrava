import numpy as np
import pytest
import soundfile as sf

import engines
import make_audio
from audiolib import load_set, save_set, take_paths


@pytest.fixture
def fake_engine(monkeypatch):
    made = []

    def fake_batch(engine, jobs):
        for j in jobs:
            t = np.arange(int(44100 * 1.0)) / 44100
            sf.write(j["out"], (0.3 * np.sin(2 * np.pi * 330 * t)).astype(np.float32), 44100)
            made.append((engine, j))

    monkeypatch.setattr(engines, "generate_batch", fake_batch)
    return made


def _music(tmp_root, items):
    save_set({"set": "sfx", "engine": "moss", "defaults": {"seconds": 1, "loop": False, "takes": 2}, "items": items},
             tmp_root)


def _item(i, status="pending", takes=(), note=""):
    return {"id": i, "cue": f"sfx.{i}", "prompt": "p", "takes": [{"n": n, "seed": n, "engine": "moss"} for n in takes],
            "status": status, "approvedTake": takes[0] if status == "approved" else None, "note": note}


def test_new_takes_keep_approved(fake_engine, tmp_root):
    _music(tmp_root, [_item("a", "approved", (1,)), _item("b")])
    make_audio.run(["sfx", "--takes", "2"], root=tmp_root)
    d = load_set("sfx", tmp_root)
    assert d["items"][0]["status"] == "approved" and len(d["items"][0]["takes"]) == 1
    assert [t["n"] for t in d["items"][1]["takes"]] == [1, 2]
    raw, preview = take_paths("sfx", "b", 2, tmp_root)
    assert raw.exists() and preview.exists()
    assert d["items"][1]["takes"][1]["preview"]["silent"] is False


def test_rejected_item_gets_new_takes_and_keeps_note(fake_engine, tmp_root):
    _music(tmp_root, [_item("a", "rejected", (1, 2), note="too soft")])
    make_audio.run(["sfx"], root=tmp_root)  # defaults.takes = 2
    it = load_set("sfx", tmp_root)["items"][0]
    assert [t["n"] for t in it["takes"]] == [1, 2, 3, 4]
    assert it["status"] == "pending" and it["note"] == "too soft"


def test_only_named_ids(fake_engine, tmp_root):
    _music(tmp_root, [_item("a"), _item("b")])
    make_audio.run(["sfx", "b", "--takes", "1"], root=tmp_root)
    d = load_set("sfx", tmp_root)
    assert d["items"][0]["takes"] == [] and len(d["items"][1]["takes"]) == 1


def test_item_engine_overrides_set(fake_engine, tmp_root):
    it = _item("a")
    it["engine"] = "sfxr"
    _music(tmp_root, [it])
    make_audio.run(["sfx", "--takes", "1"], root=tmp_root)
    assert fake_engine[0][0] == "sfxr" and load_set("sfx", tmp_root)["items"][0]["takes"][0]["engine"] == "sfxr"


def test_unknown_id_fails(fake_engine, tmp_root):
    _music(tmp_root, [_item("a")])
    with pytest.raises(SystemExit):
        make_audio.run(["sfx", "zz"], root=tmp_root)


def test_page_choice_during_run_survives(monkeypatch, tmp_root):
    """A choice saved on the review page while takes are generating is not overwritten by make_audio's saves."""
    _music(tmp_root, [_item("a"), _item("b", takes=(1,))])

    def batch_with_page_approval(engine, jobs):
        for j in jobs:
            t = np.arange(44100) / 44100
            sf.write(j["out"], (0.3 * np.sin(2 * np.pi * 330 * t)).astype(np.float32), 44100)
        d = load_set("sfx", tmp_root)  # the page approves b mid-run
        b = next(i for i in d["items"] if i["id"] == "b")
        b.update(status="approved", approvedTake=1, note="page")
        save_set(d, tmp_root)

    monkeypatch.setattr(engines, "generate_batch", batch_with_page_approval)
    make_audio.run(["sfx", "a", "--takes", "1"], root=tmp_root)
    d = load_set("sfx", tmp_root)
    b = next(i for i in d["items"] if i["id"] == "b")
    assert b["status"] == "approved" and b["approvedTake"] == 1 and b["note"] == "page"
    assert [t["n"] for t in d["items"][0]["takes"]] == [1]


def test_stale_raw_is_not_overwritten(fake_engine, tmp_root):
    """A raw file left by a crashed run (never recorded) keeps its number; the new take goes after it."""
    _music(tmp_root, [_item("b")])
    raw1, _ = take_paths("sfx", "b", 1, tmp_root)
    raw1.parent.mkdir(parents=True)
    raw1.write_bytes(b"old")
    make_audio.run(["sfx", "--takes", "1"], root=tmp_root)
    assert raw1.read_bytes() == b"old"
    assert [t["n"] for t in load_set("sfx", tmp_root)["items"][0]["takes"]] == [2]


def test_take_records_what_made_it(fake_engine, tmp_root):
    """Each take keeps its prompt and settings, so a lost master can be made again from its seed."""
    _music(tmp_root, [dict(_item("b"), bpm=120)])
    make_audio.run(["sfx", "--takes", "1"], root=tmp_root)
    t = load_set("sfx", tmp_root)["items"][0]["takes"][0]
    assert t["prompt"] == "p" and t["seconds"] == 1 and t["bpm"] == 120 and t["engine"] == "moss"
