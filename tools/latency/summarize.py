#!/usr/bin/env python3
"""Summarize Rune Raid RTT CSVs (written by StreamHub on every device).

Usage:  tools/latency/summarize.py rtt-*.csv [--markdown]

Groups samples by (device, peer, transports) and prints count, median, p95 and max RTT.
Columns: wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports

Getting the files:
  Android: adb shell run-as com.ditto.runeraid ls files/latency
           adb shell run-as com.ditto.runeraid cat files/latency/<file> > <file>
  iPhone/iPad: xcrun devicectl device copy from --device <UDID> --domain-type appDataContainer \
           --domain-identifier com.ditto.runeraid.player --source Documents/latency --destination ./rtt
  Mac: ~/Library/Containers/com.ditto.runeraid.<host|player>/Data/Documents/latency (open in Finder)
"""
import csv
import sys
from collections import defaultdict


def percentile(sorted_values, p):
    if not sorted_values:
        return None
    k = (len(sorted_values) - 1) * p
    lo, hi = int(k), min(int(k) + 1, len(sorted_values) - 1)
    return sorted_values[lo] + (sorted_values[hi] - sorted_values[lo]) * (k - lo)


def main(argv):
    markdown = "--markdown" in argv
    paths = [a for a in argv if not a.startswith("--")]
    if not paths:
        print(__doc__)
        return 2
    groups = defaultdict(list)
    for path in paths:
        with open(path, newline="") as f:
            for row in csv.DictReader(f):
                try:
                    rtt = int(row["rtt_ms"])
                except (KeyError, ValueError):
                    continue
                key = (f'{row["local_device"]} ({row["role"]})', row["peer_device"], row["transports"])
                groups[key].append(rtt)
    rows = []
    for (device, peer, transports), values in sorted(groups.items()):
        values.sort()
        rows.append((device, peer, transports, len(values), percentile(values, 0.5), percentile(values, 0.95), values[-1]))
    if markdown:
        print("| Device | Peer | Transports | Samples | Median ms | p95 ms | Max ms |")
        print("| --- | --- | --- | --- | --- | --- | --- |")
        for d, p, t, n, med, p95, mx in rows:
            print(f"| {d} | {p} | {t} | {n} | {med:.0f} | {p95:.0f} | {mx} |")
    else:
        for d, p, t, n, med, p95, mx in rows:
            print(f"{d:32} → {p:24} {t:32} n={n:<5} median={med:6.0f}  p95={p95:6.0f}  max={mx}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
