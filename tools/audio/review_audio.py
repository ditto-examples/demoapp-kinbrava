#!/usr/bin/env -S uv run --script
# /// script
# dependencies = ["numpy", "soundfile"]
# ///
"""Listen to every take of a sound set and approve or reject it: tools/audio/review_audio.py <set> [--port 8790] [--open]

Serves a page on 127.0.0.1 only, and takes choices only from that page (JSON, its own Host and Origin). Each item
shows its cue, prompt and status, and a player per take (the processed preview, i.e. exactly what the game will play;
looping music plays through its seam, with Web Audio, so a click at the seam is heard here). APPROVE on a take copies its preview to build/audio/approved/<set>/<id>.wav; REJECT (with a
note for the next prompt) or going back to pending removes that copy. Choices are written into audio/<set>/<set>.json
at once. Make more takes with tools/audio/make_audio.py <set> [ids].
"""
from __future__ import annotations

import argparse
import html
import json
import shutil
import sys
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from audiolib import (ROOT, approved_path, install_approved, item_settings, load_set, locked_set,  # noqa: E402
                      record_choice, take_paths)

_lock = threading.Lock()


def handle_choice(set_name: str, body: dict, root: Path = ROOT) -> dict:
    """Apply one choice from the page; returns the updated item. Raises ValueError for a choice that can't be."""
    take = body.get("take")
    take = int(take) if take not in (None, "") else None
    with _lock, locked_set(set_name, root) as data:
        record_choice(data, body.get("id", ""), body.get("status", ""), take, body.get("note", ""))
        item = next(i for i in data["items"] if i["id"] == body["id"])
        dest = approved_path(set_name, item["id"], root)
        if item["status"] == "approved":
            preview = take_paths(set_name, item["id"], take, root)[1]
            if not preview.is_file():  # raised inside locked_set: the set is not saved
                raise ValueError(f"{item['id']}: take {take} has no preview file; make it again with "
                                 f"tools/audio/make_audio.py {set_name} {item['id']}")
            item["approvedSha256"] = install_approved(preview, dest)
        else:
            item.pop("approvedSha256", None)
            if dest.exists():
                dest.unlink()
        return item


def _summary(data: dict) -> str:
    c = {s: sum(1 for i in data["items"] if i.get("status") == s) for s in ("pending", "approved", "rejected")}
    return f"{c['pending']} pending · {c['approved']} approved · {c['rejected']} rejected"


def _item_html(data: dict, item: dict) -> str:
    e = html.escape
    s = item_settings(data, item)
    prompt = item["prompt"] if isinstance(item["prompt"], str) else json.dumps(item["prompt"])
    rows = []
    for t in item.get("takes", []):
        p = t.get("preview", {})
        silent = ' <span class="silent">SILENT</span>' if p.get("silent") else ""
        chosen = " chosen" if item.get("approvedTake") == t["n"] else ""
        rows.append(
            f'<div class="take{chosen}" data-take="{t["n"]}">'
            f'<button class="play" data-src="/take/{e(data["set"])}/{e(item["id"])}/{t["n"]}">▶ take {t["n"]}</button>'
            f'<span class="meta">{p.get("seconds", 0):.1f} s · {e(t.get("engine", ""))} · seed {t.get("seed")}</span>'
            f'{silent}<button class="approve">APPROVE</button></div>')
    takes = "".join(rows) or '<div class="meta">no takes yet: tools/audio/make_audio.py ' \
                             f'{e(data["set"])} {e(item["id"])}</div>'
    return (f'<section class="item {e(item.get("status", "pending"))}" data-id="{e(item["id"])}" '
            f'data-loop="{1 if s.get("loop") else 0}">'
            f'<h2>{e(item["id"])} <span class="cue">{e(item.get("cue", ""))}</span>'
            f'<span class="status">{e(item.get("status", "pending")).upper()}</span></h2>'
            f'<p class="prompt">{e(prompt)}</p>{takes}'
            f'<div class="reject"><input class="note" placeholder="what to change" value="{e(item.get("note", ""))}">'
            f'<button class="rejectbtn">REJECT</button><button class="pendbtn">BACK TO PENDING</button></div>'
            f'</section>')


_STYLE = """
body{background:#14121c;color:#e8e2d0;font:15px/1.4 -apple-system,system-ui,sans-serif;margin:24px;max-width:980px}
h1{font-size:22px} .summary{color:#b9a978;margin-bottom:12px} .filters button{margin-right:6px}
section{border:2px solid #3a3450;border-radius:8px;padding:10px 14px;margin:12px 0;background:#1d1a28}
section.approved{border-color:#4f8a4f} section.rejected{border-color:#9a4a4a}
h2{font-size:17px;margin:0 0 4px} .cue{color:#8a84a0;font-weight:normal;font-size:13px;margin-left:8px}
.status{float:right;font-size:12px;padding:2px 8px;border-radius:4px;background:#3a3450}
.approved .status{background:#4f8a4f} .rejected .status{background:#9a4a4a}
.prompt{color:#c8c0e0;margin:4px 0 8px} .take{display:flex;gap:10px;align-items:center;padding:4px 6px;border-radius:5px}
.take.chosen{background:#24402a} .meta{color:#8a84a0;font-size:13px;flex:1} .silent{color:#ff6b6b;font-weight:bold}
button{background:#3a3450;color:#e8e2d0;border:0;border-radius:5px;padding:6px 10px;cursor:pointer;font-weight:600}
button.play.on{background:#b9a978;color:#14121c} button.approve{background:#2f5f35} .rejectbtn{background:#6b2f2f}
.reject{display:flex;gap:8px;margin-top:8px} .note{flex:1;background:#14121c;color:#e8e2d0;border:1px solid #3a3450;
border-radius:5px;padding:6px} .hidden{display:none}
"""

_SCRIPT = """
const ctx = new (window.AudioContext || window.webkitAudioContext)();
const cache = {}; let current = null, currentBtn = null;
function stop(){ if(current){ try{current.stop()}catch(e){} current=null } if(currentBtn){currentBtn.classList.remove('on'); currentBtn=null} }
async function play(btn){
  const same = currentBtn === btn; stop(); if(same) return;
  await ctx.resume();
  const src = btn.dataset.src;
  if(!cache[src]){ const r = await fetch(src + '?v=' + Date.now()); cache[src] = await ctx.decodeAudioData(await r.arrayBuffer()); }
  const node = ctx.createBufferSource(); node.buffer = cache[src];
  // Music loops on the audio graph (gapless), so the seam is heard exactly as the game will play it.
  node.loop = btn.closest('section').dataset.loop === '1';
  node.connect(ctx.destination); node.onended = () => { if(current === node) stop() };
  node.start(); current = node; currentBtn = btn; btn.classList.add('on');
}
async function choose(section, status, take){
  const note = section.querySelector('.note').value;
  const r = await fetch('/choice', {method:'POST', headers:{'Content-Type':'application/json'},
    body: JSON.stringify({id: section.dataset.id, status, take, note})});
  const j = await r.json();
  if(!r.ok){ alert(j.error); return }
  section.className = 'item ' + j.item.status;
  section.querySelector('.status').textContent = j.item.status.toUpperCase();
  section.querySelectorAll('.take').forEach(t => t.classList.toggle('chosen', +t.dataset.take === j.item.approvedTake));
  document.querySelector('.summary').textContent = j.summary;
  applyFilter();
}
let filter = 'all';
function applyFilter(){ document.querySelectorAll('section').forEach(s =>
  s.classList.toggle('hidden', filter !== 'all' && !s.classList.contains(filter))) }
document.addEventListener('click', e => {
  const b = e.target.closest('button'); if(!b) return;
  const s = b.closest('section');
  if(b.classList.contains('play')) play(b);
  else if(b.classList.contains('approve')) choose(s, 'approved', +b.closest('.take').dataset.take);
  else if(b.classList.contains('rejectbtn')) choose(s, 'rejected', null);
  else if(b.classList.contains('pendbtn')) choose(s, 'pending', null);
  else if(b.dataset.filter){ filter = b.dataset.filter; applyFilter() }
});
document.addEventListener('keydown', e => { if(e.key === 'Escape') stop() });
"""


def build_page(data: dict) -> str:
    items = "".join(_item_html(data, i) for i in data["items"])
    filters = "".join(f'<button data-filter="{f}">{f.upper()}</button>'
                      for f in ("all", "pending", "approved", "rejected"))
    return (f'<!DOCTYPE html><html><head><meta charset="utf-8"><title>Rune Raid sound · {html.escape(data["set"])}'
            f'</title><style>{_STYLE}</style></head><body><h1>Rune Raid sound · {html.escape(data["set"])}</h1>'
            f'<div class="summary">{_summary(data)}</div><div class="filters">{filters}</div>{items}'
            f'<script>{_SCRIPT}</script></body></html>')


def make_handler(set_name: str, root: Path = ROOT) -> type[BaseHTTPRequestHandler]:
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def _send(self, code: int, body: bytes, ctype: str) -> None:
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            path = self.path.split("?")[0]
            if path == "/":
                return self._send(200, build_page(load_set(set_name, root)).encode(), "text/html; charset=utf-8")
            parts = path.strip("/").split("/")
            if len(parts) == 4 and parts[0] == "take" and parts[1] == set_name and parts[3].isdigit():
                ids = {i["id"] for i in load_set(set_name, root)["items"]}
                if parts[2] in ids:
                    f = take_paths(set_name, parts[2], int(parts[3]), root)[1]
                    if f.exists():
                        return self._send(200, f.read_bytes(), "audio/wav")
            self._send(404, b"not found", "text/plain")

        def _from_own_page(self) -> bool:
            # Another site's page in the same browser can reach 127.0.0.1 too: a choice must come from this page.
            # JSON forces a CORS preflight (never answered), the Host check stops DNS rebinding.
            port = self.server.server_address[1]
            hosts = (f"127.0.0.1:{port}", f"localhost:{port}")
            ctype = self.headers.get("Content-Type", "").split(";")[0].strip().lower()
            origin = self.headers.get("Origin")
            return (ctype == "application/json" and self.headers.get("Host") in hosts
                    and (origin is None or origin in tuple(f"http://{h}" for h in hosts)))

        def do_POST(self):
            if self.path != "/choice":
                return self._send(404, b"not found", "text/plain")
            if not self._from_own_page():
                return self._send(403, json.dumps({"error": "forbidden: not this page"}).encode(), "application/json")
            try:
                body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
                item = handle_choice(set_name, body, root)
                out = {"item": item, "summary": _summary(load_set(set_name, root))}
                self._send(200, json.dumps(out).encode(), "application/json")
            except (ValueError, KeyError, TypeError, AttributeError) as e:
                self._send(400, json.dumps({"error": str(e)}).encode(), "application/json")
            except OSError as e:  # the page shows it; the connection is never dropped without an answer
                self._send(500, json.dumps({"error": str(e)}).encode(), "application/json")

    return Handler


def serve(set_name: str, port: int, root: Path = ROOT, open_browser: bool = False) -> None:
    server = ThreadingHTTPServer(("127.0.0.1", port), make_handler(set_name, root))
    url = f"http://127.0.0.1:{port}/"
    print(f"Reviewing {set_name}: {url}  (Ctrl-C to stop)", flush=True)
    if open_browser:
        webbrowser.open(url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    ap = argparse.ArgumentParser(prog="review_audio.py")
    ap.add_argument("set")
    ap.add_argument("--port", type=int, default=8790)
    ap.add_argument("--open", action="store_true")
    a = ap.parse_args()
    serve(a.set, a.port, open_browser=a.open)
