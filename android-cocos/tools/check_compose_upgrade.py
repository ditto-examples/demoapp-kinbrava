#!/usr/bin/env python3
"""Check an in-place Compose → Cocos update on an offline emulator with a completed human Raid or Arena."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="disposable emulator with the debug Compose app and a registered prize")
    parser.add_argument("candidate", type=Path, help="debug kotlinDitto APK built with -PcocosPlayerUpgrade=true")
    args = parser.parse_args()
    sdk = Path(os.environ["ANDROID_HOME"])
    adb = str(sdk / "platform-tools/adb")
    aapt = str(sdk / "build-tools/36.0.0/aapt")
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("Use the serial of a disposable Android emulator.")

    serial = args.serial

    def device(*args):
        return subprocess.check_output([adb, "-s", serial, *args], text=True).strip()

    manifest = subprocess.check_output([aapt, "dump", "badging", args.candidate], text=True)
    apk = re.search(r"^package: name='([\w.]+)' versionCode='(\d+)'", manifest, re.MULTILINE)
    if not apk:
        raise RuntimeError("Could not read the candidate package and version")
    package, candidate_version = apk.groups()
    compose = package + "/com.ditto.runeraid.android.MainActivity"

    def launcher():
        return device("shell", "pm", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
                      "-c", "android.intent.category.LAUNCHER", package).splitlines()[-1]

    def installed_version():
        match = re.search(r"versionCode=(\d+)", device("shell", "dumpsys", "package", package))
        if not match:
            raise RuntimeError("Could not determine the installed version.")
        return int(match.group(1))

    def offline():
        output = device("shell", "dumpsys", "connectivity")
        if not re.search(r"Active default network:\s*none\b", output, re.I):
            raise RuntimeError("Disable Wi-Fi and mobile data to verify the existing local Ditto store.")

    def prefs():
        xml = device("exec-out", "run-as", package, "cat", "shared_prefs/runeraid.xml")
        keys = ("characters", "selectedCharacter", "claimCodes", "playerId", "deviceCode", "classId", "portraitId")
        values = {n.get("name"): n.get("value", n.text) for n in ET.fromstring(xml)}
        saved = {key: values[key] for key in keys}
        # Older installs can lack any of these until the user first changes the setting.
        for key in ("eventEnabled", "eventName", "effects", "botSkill", "botClass", "botJoin", "lastJoinCode"):
            saved[key] = values.get(key)
        return saved

    def visible_codes(activity, cocos=False):
        device("shell", "am", "start", "-S", "-W", "-n", activity, "--es", "stats", "codes", "--ez", "splash", "false")
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            device("shell", "uiautomator", "dump", "/data/local/tmp/rr-upgrade-ui.xml")
            raw = device("exec-out", "cat", "/data/local/tmp/rr-upgrade-ui.xml")
            labels = " ".join((n.get("text", "") + " " + n.get("content-desc", ""))
                              for n in ET.fromstring(raw).iter("node"))
            if "MY CODES" in labels:
                if not cocos and "Copy prize code " in labels:
                    raise RuntimeError("The Cocos player is already installed. Seed the Compose APK first.")
                prefix = "Copy prize code " if cocos else ""
                visible = {code for code in expected if prefix + code in labels}
                if visible:
                    return visible
            time.sleep(.25)
        raise RuntimeError("My Codes did not display a registered prize for the selected hero.")

    if launcher() != compose:
        raise RuntimeError("Install and seed the matching Compose package before running the upgrade check.")
    old_version = installed_version()
    if old_version >= int(candidate_version):
        raise RuntimeError("The candidate needs a higher version code than the installed Compose build.")
    offline()
    before = prefs()
    roster = json.loads(before["characters"])
    selected = before["selectedCharacter"]
    if not any(hero["id"] == selected for hero in roster):
        raise RuntimeError("The fixture needs a selected hero.")
    expected = {row["code"] for row in json.loads(before["claimCodes"])
                if row.get("heroId") == selected and row.get("recordId")}
    if not expected:
        raise RuntimeError("Complete a human Raid or Arena with the selected hero first.")
    try:
        registered = visible_codes(compose)
        uid = device("shell", "run-as", package, "id", "-u")
        device("shell", "am", "force-stop", package)
        result = device("install", "-r", str(args.candidate))
        if "Success" not in result or launcher() != compose:
            raise RuntimeError("The package update must preserve the original launcher component.")
        if installed_version() != int(candidate_version):
            raise RuntimeError("Installed version does not match the candidate.")
        if uid != device("shell", "run-as", package, "id", "-u"):
            raise RuntimeError("Package UID changed during replacement.")
        offline()
        if registered != visible_codes(compose, cocos=True):
            raise RuntimeError("My Codes displays different registered prizes after the update.")
        after = prefs()
        if after != before:
            raise RuntimeError("Changed preference fields: " + ", ".join(k for k in before if before[k] != after[k]))
        print(f"PASS {package} v{old_version} -> v{candidate_version}, UID {uid}, {len(roster)} heroes, selection, device identity, saved settings, "
              f"{len(json.loads(after['claimCodes']))} saved claims, {len(registered)} visible registered prize(s) offline")
    finally:
        device("shell", "rm", "-f", "/data/local/tmp/rr-upgrade-ui.xml")


if __name__ == "__main__":
    main()
