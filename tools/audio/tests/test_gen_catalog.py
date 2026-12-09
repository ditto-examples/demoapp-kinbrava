"""gen_catalog: cpp/sfx/src/CatalogData.inc from the approved set JSONs."""
from audiolib import save_set


def _take(n, seconds):
    return {"n": n, "preview": {"seconds": seconds}}


def _sets(root, ui_extra=None):
    save_set({"set": "music", "defaults": {"loop": True},
              "items": [{"id": "crypt", "cue": "music.wing.crypt", "takes": [_take(1, 99.0), _take(2, 120.4996)],
                         "status": "approved", "approvedTake": 2}]}, root)
    save_set({"set": "sfx", "defaults": {"loop": False},
              "items": [{"id": "heal", "cue": "sfx.heal", "takes": [_take(1, 0.5)], "status": "approved",
                         "approvedTake": 1, "gainDb": -2}]}, root)
    ui = [{"id": "tap", "cue": "ui.tap", "takes": [_take(1, 0.0877)], "status": "approved", "approvedTake": 1}]
    save_set({"set": "ui", "defaults": {"loop": False}, "items": ui + (ui_extra or [])}, root)


def test_catalog_lines(tmp_root):
    from gen_catalog import render
    _sets(tmp_root)
    text = render(tmp_root)
    assert "do not edit" in text and "tools/audio/gen_catalog.py" in text
    lines = [l.strip() for l in text.splitlines() if l.strip().startswith("{")]
    assert lines == [
        '{"music.wing.crypt", Category::Music, 0.0f, true, 120500},',
        '{"sfx.heal", Category::Effect, -2.0f, false, 500},',
        '{"ui.tap", Category::Ui, -10.0f, false, 88},',
    ]


def test_catalog_is_deterministic(tmp_root):
    from gen_catalog import render
    _sets(tmp_root)
    assert render(tmp_root) == render(tmp_root)


def test_catalog_refuses_an_item_with_no_approved_take(tmp_root):
    import pytest
    from gen_catalog import render
    _sets(tmp_root, ui_extra=[{"id": "back", "cue": "ui.back", "takes": [_take(1, 0.1)], "status": "pending",
                               "approvedTake": None}])
    with pytest.raises(ValueError, match="ui.back"):
        render(tmp_root)


def test_catalog_check(tmp_root, capsys):
    from gen_catalog import inc_path, main
    _sets(tmp_root)
    assert main([], tmp_root) == 0
    assert main(["--check"], tmp_root) == 0
    inc_path(tmp_root).write_text(inc_path(tmp_root).read_text() + "// changed\n")
    assert main(["--check"], tmp_root) == 1
    assert main([], tmp_root) == 0
    assert main(["--check"], tmp_root) == 0
