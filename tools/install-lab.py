#!/usr/bin/env python3
"""Preview or install the debug builds produced by tools/build-all.sh on the connected lab."""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import json
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
PRODUCTS = ROOT / "build/DerivedData/Build/Products/Debug-iphoneos"
APK = ROOT / "android-cocos/app/build/outputs/apk/kotlinDitto/debug/app-kotlinDitto-debug.apk"
DEVICECTL = ["xcrun", "devicectl"]


def output(*cmd):
    return subprocess.check_output(cmd, text=True, timeout=30).strip()


def targets():
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "devices.json"
        output(*DEVICECTL, "list", "devices", "--json-output", path)
        devices = json.loads(path.read_text())["result"]["devices"]
    for device in devices:
        hw = device["hardwareProperties"]
        connection = device["connectionProperties"]
        if hw.get("reality") != "physical" or connection.get("tunnelState") != "connected":
            continue
        if hw.get("deviceType") not in ("iPhone", "iPad"):
            continue
        role = "Host" if hw["deviceType"] == "iPad" else "Player"
        app = PRODUCTS / f"RuneRaid{role}.app"
        cmd = DEVICECTL + ["device", "install", "app", "--device", hw["udid"], app]
        yield hw["marketingName"], app, cmd

    seen = set()
    for line in output("adb", "devices").splitlines():
        fields = line.split()
        if len(fields) != 2 or fields[1] != "device" or fields[0].startswith("emulator-"):
            continue
        adb = ["adb", "-s", fields[0]]
        props = adb + ["shell", "getprop"]
        if output(*props, "ro.kernel.qemu") == "1":
            continue
        # USB and wireless ADB can both list the same phone.
        serial = output(*props, "ro.serialno")
        if serial in ("", "unknown"):
            serial = fields[0]
        if serial in seen:
            continue
        seen.add(serial)
        yield output(*props, "ro.product.model"), APK, adb + ["install", "-r", APK]


def matches(app, balance):
    if app == APK:
        # :android:core:generateBalance embeds the JSON as a Kotlin string constant.
        with ZipFile(app) as archive:
            return any(balance in archive.read(name) for name in archive.namelist() if name.endswith(".dex"))
    return (app / "RRNet_RRNet.bundle/balance.json").read_bytes().strip() == balance


def install(cmd):
    result = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, timeout=240)
    if result.returncode or (cmd[0] == "adb" and "Success" not in result.stdout.splitlines()):
        raise RuntimeError(result.stdout.strip() or f"exit {result.returncode}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true", help="install on every listed device")
    parser.add_argument("--skip-model", action="append", default=[], metavar="MODEL",
                        help="leave this model in use, e.g. --skip-model 'Pixel 10' (repeatable)")
    args = parser.parse_args()
    devices = []
    for model, app, cmd in targets():
        if model in args.skip_model:
            print(f"SKIP  {model}")
        else:
            devices.append((model, app, cmd))
    if not devices:
        raise SystemExit("No connected lab devices selected.")
    for model, app, _ in devices:
        print(f"{model}  →  {app.name}", flush=True)

    balance = (ROOT / "balance/balance.json").read_bytes().strip()
    for app in {app for _, app, _ in devices}:
        if not app.exists() or not matches(app, balance):
            raise SystemExit(f"Missing or stale {app.name}. Run tools/build-all.sh first.")
    print(f"Balance {json.loads(balance)['version']} verified for {len(devices)} devices.", flush=True)
    if not args.install:
        return

    failures = 0
    with ThreadPoolExecutor(max_workers=12) as pool:
        jobs = {pool.submit(install, cmd): model for model, _, cmd in devices}
        for job in as_completed(jobs):
            try:
                job.result()
                print(f"PASS  {jobs[job]}", flush=True)
            except (OSError, RuntimeError, subprocess.TimeoutExpired) as error:
                failures += 1
                print(f"FAIL  {jobs[job]}  {error}", flush=True)
    if failures:
        raise SystemExit(f"{failures} installs failed.")


if __name__ == "__main__":
    main()
