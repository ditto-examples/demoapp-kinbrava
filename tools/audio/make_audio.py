#!/usr/bin/env -S uv run --script
# /// script
# dependencies = ["numpy", "soundfile"]
# ///
"""Make new takes for a sound set: tools/audio/make_audio.py <set> [ids…] [--takes N]

Adds N takes (default: the set's defaults.takes, else 3) to every item that isn't approved (or only to the ids
given), each with a fresh random seed, then processes each into the preview the review page plays. Approved items
are never touched; a rejected item keeps its takes and note and goes back to pending. Listen with
tools/audio/review_audio.py <set> --open.
"""
from __future__ import annotations

import argparse
import datetime
import random
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import engines  # noqa: E402
from audiolib import ROOT, find_item, item_settings, load_set, locked_set, process, take_paths  # noqa: E402


def run(argv: list[str], root: Path = ROOT) -> None:
    ap = argparse.ArgumentParser(prog="make_audio.py")
    ap.add_argument("set")
    ap.add_argument("ids", nargs="*")
    ap.add_argument("--takes", type=int)
    a = ap.parse_args(argv)
    data = load_set(a.set, root)
    known = {i["id"] for i in data["items"]}
    unknown = [i for i in a.ids if i not in known]
    if unknown:
        sys.exit(f"no such ids in {a.set}: {', '.join(unknown)}")
    count = a.takes or data.get("defaults", {}).get("takes", 3)
    today = datetime.date.today().isoformat()
    planned = []  # (item, settings, take record, raw, preview)
    for item in data["items"]:
        if (a.ids and item["id"] not in a.ids) or item.get("status") == "approved":
            continue
        s = item_settings(data, item)
        engine = item.get("engine", data["engine"])
        # After every recorded take and every raw file on disk: a crashed run's unrecorded files are never overwritten.
        on_disk = [int(p.stem.split("_")[1]) for p in take_paths(a.set, item["id"], 1, root)[0].parent.glob("take_*.wav")
                   if p.stem.split("_")[1].isdigit()]
        start = max([t["n"] for t in item["takes"]] + on_disk, default=0) + 1
        for n in range(start, start + count):
            raw, preview = take_paths(a.set, item["id"], n, root)
            raw.parent.mkdir(parents=True, exist_ok=True)
            # The take keeps what made it (prompts change after a rejection), so a lost master can be made again.
            take = {"n": n, "seed": random.randrange(1, 2**31), "engine": engine, "made": today,
                    "prompt": s["prompt"], "seconds": s.get("seconds", 2)}
            if s.get("bpm") is not None:
                take["bpm"] = s["bpm"]
            planned.append((item, s, take, raw, preview))
    for engine in dict.fromkeys(p[2]["engine"] for p in planned):
        batch = [p for p in planned if p[2]["engine"] == engine]
        jobs = [{"prompt": s["prompt"], "seconds": s.get("seconds", 2), "seed": t["seed"], "out": raw,
                 "bpm": s.get("bpm")} for _, s, t, raw, _ in batch]
        print(f"{engine}: {len(jobs)} take(s)…", flush=True)
        failure = None
        try:
            engines.generate_batch(engine, jobs)
        except Exception as e:  # keep whatever finished before the failure
            failure = e
        for item, s, take, raw, preview in batch:
            if not Path(raw).exists():
                continue
            take["preview"] = process(raw, preview, s)
            # Reload under the lock and add only this take: the page may have saved choices meanwhile.
            with locked_set(a.set, root) as now:
                cur = find_item(now, item["id"])
                cur["takes"].append(take)
                if cur.get("status") != "approved":
                    cur["status"] = "pending"
                    cur["approvedTake"] = None
            flag = "  SILENT" if take["preview"]["silent"] else ""
            print(f"  {item['id']} take {take['n']}: {take['preview']['seconds']:.2f} s{flag}", flush=True)
        if failure:
            raise failure


if __name__ == "__main__":
    run(sys.argv[1:])
