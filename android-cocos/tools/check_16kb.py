#!/usr/bin/env python3
"""Check that every ELF shared library packaged in an APK supports 16 KB pages."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

POC_ROOT = Path(__file__).resolve().parents[1]


def readelf() -> Path:
    versions = {}
    for line in (POC_ROOT / "versions.manifest").read_text().splitlines():
        if line and not line.startswith("#"):
            key, value = line.split("=", 1)
            versions[key] = value
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
    tool = (
        sdk
        / "ndk"
        / versions["android.ndk"]
        / "toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf"
    )
    if not tool.is_file():
        raise RuntimeError(f"Pinned NDK llvm-readelf not found: {tool}")
    return tool


def zipalign() -> Path:
    versions = {}
    for line in (POC_ROOT / "versions.manifest").read_text().splitlines():
        if line and not line.startswith("#"):
            key, value = line.split("=", 1)
            versions[key] = value
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
    tool = sdk / "build-tools" / versions["android.buildTools"] / "zipalign"
    if not tool.is_file():
        raise RuntimeError(f"Pinned build-tools zipalign not found: {tool}")
    return tool


def load_alignments(tool: Path, library: Path) -> list[int]:
    result = subprocess.run(
        [str(tool), "-lW", str(library)],
        check=True,
        capture_output=True,
        text=True,
    )
    alignments = []
    for line in result.stdout.splitlines():
        if re.match(r"^\s*LOAD\s", line):
            alignments.append(int(line.split()[-1], 16))
    if not alignments:
        raise RuntimeError(f"No ELF LOAD segments found in {library}")
    return alignments


def check_upgrade_abis(candidate: zipfile.ZipFile, compose_path: Path) -> None:
    """Ditto itself ships Intel libraries, so check the renderer in each Compose ABI."""
    with zipfile.ZipFile(compose_path) as original:
        required = {match[1] for path in original.namelist()
                    if (match := re.fullmatch(r"lib/([^/]+)/[^/]+\.so", path))}
    if not required:
        raise RuntimeError(f"No native ABIs found in {compose_path}. Use the universal Compose APK.")
    entries = set(candidate.namelist())
    missing = sorted(abi for abi in required if f"lib/{abi}/libruneraid_cocos.so" not in entries)
    if missing:
        raise RuntimeError("Missing Cocos renderer for Compose ABIs: " + ", ".join(missing))
    print("PASS: Cocos renderer covers Compose ABIs " + ", ".join(sorted(required)))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--upgrade-from", type=Path, metavar="COMPOSE_APK",
                        help="also verify renderer coverage for every ABI in the universal Compose APK")
    arguments = parser.parse_args()
    tool = readelf()
    subprocess.run(
        [str(zipalign()), "-c", "-P", "16", "4", str(arguments.apk)],
        check=True,
        capture_output=True,
        text=True,
    )
    print("PASS: APK ZIP entries support 16 KB page alignment")
    failures = []
    checked = 0
    with zipfile.ZipFile(arguments.apk) as apk, tempfile.TemporaryDirectory() as temporary:
        if arguments.upgrade_from:
            check_upgrade_abis(apk, arguments.upgrade_from)
        for entry in apk.infolist():
            if not entry.filename.startswith("lib/") or not entry.filename.endswith(".so"):
                continue
            checked += 1
            library = Path(temporary) / Path(entry.filename).name
            library.write_bytes(apk.read(entry))
            alignments = load_alignments(tool, library)
            minimum = min(alignments)
            status = "PASS" if minimum >= 0x4000 else "FAIL"
            print(f"{status} {entry.filename}: LOAD alignments "
                  + ", ".join(hex(value) for value in alignments))
            if minimum < 0x4000:
                failures.append(entry.filename)
    if checked == 0:
        raise RuntimeError(f"No shared libraries found in {arguments.apk}")
    if failures:
        raise RuntimeError("Libraries without 16 KB LOAD alignment: " + ", ".join(failures))
    print(f"PASS: {checked} shared libraries support 16 KB pages")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (RuntimeError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        print(f"16 KB check failed: {error}", file=sys.stderr)
        sys.exit(1)
