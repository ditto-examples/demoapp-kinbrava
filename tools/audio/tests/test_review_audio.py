import json
import threading

import numpy as np
import pytest
import soundfile as sf

import review_audio
from audiolib import approved_path, load_set, save_set, take_paths


def _set(silent=False):
    takes = [{"n": n, "seed": n, "engine": "moss", "preview": {"seconds": 1.0, "silent": silent and n == 2}}
             for n in (1, 2, 3)]
    return {"set": "sfx", "engine": "moss", "defaults": {"loop": False},
            "items": [{"id": "a", "cue": "sfx.a", "prompt": "a sword hit", "takes": takes, "status": "pending",
                       "approvedTake": None, "note": ""},
                      {"id": "b", "cue": "sfx.b", "prompt": "a heal", "takes": [], "status": "pending",
                       "approvedTake": None, "note": ""}]}


@pytest.fixture
def stocked(tmp_root):
    save_set(_set(), tmp_root)
    for n in (1, 2, 3):
        _, preview = take_paths("sfx", "a", n, tmp_root)
        preview.parent.mkdir(parents=True, exist_ok=True)
        sf.write(preview, np.full(100, 0.1 * n, dtype=np.float32), 44100)
    return tmp_root


def test_page_lists_every_take():
    html = review_audio.build_page(_set())
    assert html.count("data-take=") == 3 and "a sword hit" in html and "sfx.a" in html


def test_page_marks_silent():
    assert "SILENT" in review_audio.build_page(_set(silent=True))
    assert "SILENT" not in review_audio.build_page(_set())


def test_page_summary_line():
    assert "2 pending · 0 approved · 0 rejected" in review_audio.build_page(_set())


def test_music_loops_with_web_audio():
    d = _set()
    d["defaults"]["loop"] = True
    html = review_audio.build_page(d)
    assert "AudioContext" in html and "<audio loop" not in html


def test_approve_copies_preview(stocked):
    review_audio.handle_choice("sfx", {"id": "a", "status": "approved", "take": 2, "note": ""}, root=stocked)
    dest = approved_path("sfx", "a", stocked)
    assert dest.exists() and np.allclose(sf.read(dest)[0][:5], 0.2, atol=1e-3)
    assert load_set("sfx", stocked)["items"][0]["approvedTake"] == 2


def test_approve_records_file_hash(stocked):
    """The approved copy's sha256 goes in the set, so a cut-short copy is caught; no temp file is left behind."""
    import hashlib
    review_audio.handle_choice("sfx", {"id": "a", "status": "approved", "take": 2, "note": ""}, root=stocked)
    dest = approved_path("sfx", "a", stocked)
    it = load_set("sfx", stocked)["items"][0]
    assert it["approvedSha256"] == hashlib.sha256(dest.read_bytes()).hexdigest()
    assert [p.name for p in dest.parent.iterdir()] == ["a.wav"]
    review_audio.handle_choice("sfx", {"id": "a", "status": "rejected", "take": None, "note": ""}, root=stocked)
    assert "approvedSha256" not in load_set("sfx", stocked)["items"][0]


def test_reject_removes_approved_copy(stocked):
    review_audio.handle_choice("sfx", {"id": "a", "status": "approved", "take": 1, "note": ""}, root=stocked)
    review_audio.handle_choice("sfx", {"id": "a", "status": "rejected", "take": None, "note": "too thin"},
                               root=stocked)
    it = load_set("sfx", stocked)["items"][0]
    assert not approved_path("sfx", "a", stocked).exists()
    assert it["status"] == "rejected" and it["note"] == "too thin"


def test_bad_choice_is_refused(stocked):
    with pytest.raises(ValueError):
        review_audio.handle_choice("sfx", {"id": "a", "status": "approved", "take": 9, "note": ""}, root=stocked)


def test_record_choice_atomic(stocked):
    def worker(k):
        for i in range(10):
            status = "approved" if (i + k) % 2 else "rejected"
            review_audio.handle_choice("sfx", {"id": "a", "status": status, "take": 1 if status == "approved" else None,
                                               "note": ""}, root=stocked)
    threads = [threading.Thread(target=worker, args=(k,)) for k in range(20)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    it = load_set("sfx", stocked)["items"][0]
    assert it["status"] in ("approved", "rejected")
    assert approved_path("sfx", "a", stocked).exists() == (it["status"] == "approved")


# ── The local server: only its own page may make choices; a failed choice is a clear error ──

import http.client
from http.server import ThreadingHTTPServer


@pytest.fixture
def server(stocked):
    srv = ThreadingHTTPServer(("127.0.0.1", 0), review_audio.make_handler("sfx", stocked))
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    yield srv.server_address[1], stocked
    srv.shutdown()
    srv.server_close()


def _post(port, body, headers=None):
    h = {"Content-Type": "application/json", "Host": f"127.0.0.1:{port}", "Origin": f"http://127.0.0.1:{port}"}
    h.update(headers or {})
    h = {k: v for k, v in h.items() if v is not None}
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    conn.putrequest("POST", "/choice", skip_host=True)
    data = json.dumps(body).encode()
    for k, v in {**h, "Content-Length": str(len(data))}.items():
        conn.putheader(k, v)
    conn.endheaders(data)
    r = conn.getresponse()
    out = r.status, r.read()
    conn.close()
    return out


APPROVE = {"id": "a", "status": "approved", "take": 2, "note": ""}


def test_server_takes_its_own_page_choice(server):
    port, root = server
    status, body = _post(port, APPROVE)
    assert status == 200 and json.loads(body)["item"]["status"] == "approved"
    assert approved_path("sfx", "a", root).exists()


@pytest.mark.parametrize("headers", [
    {"Origin": "https://evil.example"},
    {"Content-Type": "text/plain"},
    {"Content-Type": None},
    {"Host": "evil.example:8790", "Origin": None},
])
def test_server_refuses_cross_origin_choice(server, headers):
    port, root = server
    status, _ = _post(port, APPROVE, headers)
    assert status == 403
    assert not approved_path("sfx", "a", root).exists()
    assert load_set("sfx", root)["items"][0]["status"] == "pending"


def test_approve_with_missing_preview_is_a_clear_error(server):
    port, root = server
    take_paths("sfx", "a", 3, root)[1].unlink()
    status, body = _post(port, {**APPROVE, "take": 3})
    assert status == 400 and "preview" in json.loads(body)["error"]
    assert load_set("sfx", root)["items"][0]["status"] == "pending"
    assert not approved_path("sfx", "a", root).exists()
