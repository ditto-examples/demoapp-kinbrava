"""install_audio: the approved sounds into both apps, encoded per platform; nothing unapproved, nothing stale."""
import json

import numpy as np
import pytest
import soundfile as sf

from audiolib import approved_path, install_approved, save_set

RATE = 44100


def _wav(path, seconds, channels):
    t = np.arange(int(seconds * RATE)) / RATE
    s = (0.3 * np.sin(2 * np.pi * 330 * t)).astype(np.float32)
    sf.write(path, np.stack([s] * channels, axis=1) if channels > 1 else s, RATE)


def _approve(root, set_name, item, seconds, channels):
    src = root / f"{set_name}-{item['id']}.wav"
    _wav(src, seconds, channels)
    item.update({"takes": [{"n": 1, "preview": {"seconds": seconds}}], "status": "approved", "approvedTake": 1,
                 "approvedSha256": install_approved(src, approved_path(set_name, item["id"], root))})
    return item


@pytest.fixture
def approved_root(tmp_root):
    save_set({"set": "music", "defaults": {"loop": True},
              "items": [_approve(tmp_root, "music", {"id": "menu", "cue": "music.menu"}, 2.0, 2)]}, tmp_root)
    save_set({"set": "sfx", "defaults": {"loop": False},
              "items": [_approve(tmp_root, "sfx", {"id": "heal", "cue": "sfx.heal"}, 0.3, 1)]}, tmp_root)
    return tmp_root


def _untouched(root):
    """The files a refused install must not write: the catalog and the manifest (bytes, or None when absent)."""
    paths = [root / "cpp" / "sfx" / "src" / "CatalogData.inc", root / "audio" / "installed.json"]
    return {p: p.read_bytes() if p.exists() else None for p in paths}


def _dirs(root):
    return root / "apple-sound", root / "android-sound"


def test_installs_every_cue_for_both_platforms(approved_root):
    from install_audio import install
    apple, android = _dirs(approved_root)
    sizes = install(approved_root, apple, android)
    assert sorted(p.name for p in apple.iterdir()) == ["music.menu.m4a", "sfx.heal.caf"]
    assert sorted(p.name for p in android.iterdir()) == ["music.menu.ogg", "sfx.heal.ogg"]
    for p in android.iterdir():
        data, rate = sf.read(p)
        assert rate == RATE and len(data) > 0
    assert sf.info(android / "music.menu.ogg").channels == 2
    assert sizes["apple"]["files"] == 2 and sizes["android"]["files"] == 2
    assert 0 < sizes["apple"]["music_bytes"] < sizes["apple"]["bytes"]
    assert (approved_root / "cpp" / "sfx" / "src" / "CatalogData.inc").exists()


def test_reinstall_skips_unchanged_files(approved_root):
    from install_audio import install
    apple, android = _dirs(approved_root)
    install(approved_root, apple, android)
    before = {p.name: p.read_bytes() for d in (apple, android) for p in d.iterdir()}
    sizes = install(approved_root, apple, android)
    assert sizes["apple"]["written"] == 0 and sizes["android"]["written"] == 0
    assert {p.name: p.read_bytes() for d in (apple, android) for p in d.iterdir()} == before


def test_refuses_unapproved_or_changed(approved_root):
    from install_audio import InstallError, install
    apple, android = _dirs(approved_root)
    # an approved file edited after approval
    with sf.SoundFile(approved_path("sfx", "heal", approved_root), "r+") as f:
        f.seek(0)
        f.write(np.zeros(100, dtype=np.float32))
    before = _untouched(approved_root)
    with pytest.raises(InstallError, match="heal"):
        install(approved_root, apple, android)
    assert not apple.exists() and not android.exists()
    assert _untouched(approved_root) == before


def test_refuses_a_pending_item(approved_root):
    from install_audio import InstallError, install
    path = approved_root / "audio" / "sfx" / "sfx.json"
    data = json.loads(path.read_text())
    apple, android = _dirs(approved_root)
    install(approved_root, apple, android)  # a previous good install: catalog and manifest exist
    for d in (apple, android):
        for f in d.iterdir():
            f.unlink()
        d.rmdir()
    data["items"].append({"id": "block", "cue": "sfx.block", "takes": [], "status": "pending", "approvedTake": None})
    path.write_text(json.dumps(data))
    before = _untouched(approved_root)
    assert all(v is not None for v in before.values())
    with pytest.raises(InstallError, match="block"):
        install(approved_root, apple, android)
    assert not apple.exists() and not android.exists()
    assert _untouched(approved_root) == before


def test_removes_stale_files(approved_root):
    from install_audio import install
    apple, android = _dirs(approved_root)
    apple.mkdir()
    android.mkdir()
    (apple / "sfx.old_name.caf").write_bytes(b"x")
    (apple / "sfx.heal.m4a").write_bytes(b"x")  # right cue, wrong format
    (android / "sfx.old_name.ogg").write_bytes(b"x")
    install(approved_root, apple, android)
    assert sorted(p.name for p in apple.iterdir()) == ["music.menu.m4a", "sfx.heal.caf"]
    assert sorted(p.name for p in android.iterdir()) == ["music.menu.ogg", "sfx.heal.ogg"]


def test_check_finds_missing_and_extra(approved_root):
    from install_audio import check, install
    apple, android = _dirs(approved_root)
    install(approved_root, apple, android)
    assert check(approved_root, apple, android) == []
    (apple / "sfx.heal.caf").unlink()
    (android / "sfx.ghost.ogg").write_bytes(b"x")
    problems = check(approved_root, apple, android)
    assert any("sfx.heal" in p and "missing" in p for p in problems)
    assert any("sfx.ghost.ogg" in p for p in problems)
    inc = approved_root / "cpp" / "sfx" / "src" / "CatalogData.inc"
    inc.write_text(inc.read_text() + "// changed\n")
    assert any("CatalogData.inc" in p for p in check(approved_root, apple, android))


def test_check_finds_an_approval_newer_than_the_install(approved_root):
    from install_audio import check, install
    apple, android = _dirs(approved_root)
    install(approved_root, apple, android)
    path = approved_root / "audio" / "sfx" / "sfx.json"
    data = json.loads(path.read_text())
    src = approved_root / "new.wav"
    _wav(src, 0.4, 1)
    data["items"][0]["approvedSha256"] = install_approved(src, approved_path("sfx", "heal", approved_root))
    path.write_text(json.dumps(data))
    assert any("sfx.heal" in p and "out of date" in p for p in check(approved_root, apple, android))


def test_cli_check_exit_code(approved_root, monkeypatch):
    import install_audio
    apple, android = _dirs(approved_root)
    monkeypatch.setattr(install_audio, "default_dirs", lambda root: (apple, android))
    assert install_audio.main(["--check"], approved_root) == 1
    assert install_audio.main([], approved_root) == 0
    assert install_audio.main(["--check"], approved_root) == 0


def test_long_loop_encodes_to_vorbis(tmp_path):
    from install_audio import encode_android
    src, out = tmp_path / "long.wav", tmp_path / "long.ogg"
    _wav(src, 130.0, 2)
    encode_android(src, out)
    info = sf.info(out)
    assert info.channels == 2 and abs(info.duration - 130.0) < 0.1


def test_check_ignores_hidden_files_only(approved_root):
    """Finder's .DS_Store is not a stray sound; a real stray file still fails the check."""
    from install_audio import check, install
    apple, android = _dirs(approved_root)
    install(approved_root, apple, android)
    (apple / ".DS_Store").write_bytes(b"x")
    (android / ".DS_Store").write_bytes(b"x")
    assert check(approved_root, apple, android) == []
    (apple / "stray.caf").write_bytes(b"x")
    assert check(approved_root, apple, android) == ["apple: stray.caf has no cue"]
