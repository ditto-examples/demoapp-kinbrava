#!/usr/bin/env python3
"""Fetch the pinned Cocos2d-x source and prebuilt dependencies without distutils."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

POC_ROOT = Path(__file__).resolve().parents[1]
MANIFEST = POC_ROOT / "versions.manifest"
DEPS_ROOT = POC_ROOT / "build" / "deps"


def settings() -> dict[str, str]:
    result: dict[str, str] = {}
    for line in MANIFEST.read_text().splitlines():
        if line and not line.startswith("#"):
            key, value = line.split("=", 1)
            result[key] = value
    return result


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def download(url: str, destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as output:
        temporary = Path(output.name)
        try:
            with urllib.request.urlopen(url) as response:
                shutil.copyfileobj(response, output)
            output.close()
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)


def checkout_source(config: dict[str, str], destination: Path) -> None:
    expected = config["cocos2dx.sha"]
    if not destination.exists():
        destination.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(
            [
                "git",
                "clone",
                "--no-checkout",
                config["cocos2dx.repository"],
                str(destination),
            ],
            check=True,
        )
        subprocess.run(["git", "-C", str(destination), "checkout", expected], check=True)
    actual = subprocess.run(
        ["git", "-C", str(destination), "rev-parse", "HEAD"],
        check=True,
        capture_output=True,
        text=True,
    ).stdout.strip()
    if actual != expected:
        raise RuntimeError(f"Cocos2d-x is at {actual}, expected pinned {expected}")
    if subprocess.run(
        ["git", "-C", str(destination), "status", "--porcelain"],
        check=True,
        capture_output=True,
        text=True,
    ).stdout:
        raise RuntimeError(f"Generated Cocos2d-x checkout has local edits: {destination}")


def install_prebuilts(config: dict[str, str], source: Path, archive: Path) -> None:
    expected_hash = config["cocos2dx.dependencies.sha256"]
    if not archive.exists() or sha256(archive) != expected_hash:
        download(config["cocos2dx.dependencies.url"], archive)
    actual_hash = sha256(archive)
    if actual_hash != expected_hash:
        archive.unlink(missing_ok=True)
        raise RuntimeError(f"Dependency archive SHA-256 mismatch: {actual_hash}")

    version = config["cocos2dx.dependencies.version"]
    version_file = source / "external" / "version.json"
    if version_file.exists():
        installed = json.loads(version_file.read_text()).get("prebuilt_libs_version")
        if installed == version:
            return

    external = source / "external"
    with tempfile.TemporaryDirectory(dir=DEPS_ROOT) as temporary:
        extract = Path(temporary)
        with zipfile.ZipFile(archive) as zipped:
            zipped.extractall(extract)
        unpacked = extract / f"cocos2d-x-3rd-party-libs-bin-{version}"
        if not unpacked.is_dir():
            raise RuntimeError(f"Dependency archive has no expected root: {unpacked.name}")
        staged = extract / "external"
        shutil.copytree(unpacked, staged)
        for child in external.iterdir():
            if child.name == "config.json":
                continue
            shutil.rmtree(child) if child.is_dir() else child.unlink()
        shutil.copytree(staged, external, dirs_exist_ok=True)

    engine_config = json.loads((external / "config.json").read_text())
    for name, destination_directory in engine_config.get("move_dirs", {}).items():
        target = source / destination_directory / name
        if target.exists():
            shutil.rmtree(target)
        shutil.move(str(external / name), str(target))
    version_file.write_text(json.dumps({"prebuilt_libs_version": version}, indent=2) + "\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="verify the existing generated checkout without fetching missing inputs",
    )
    parser.add_argument(
        "--kotlin-only", action="store_true",
        help="prepare the Cocos renderer for the kotlinDitto flavor without the private C++ SDK",
    )
    parser.add_argument(
        "--ditto-aar",
        type=Path,
        help="install the pinned draft C++ Android AAR built by make -j build-cpp-android",
    )
    parser.add_argument(
        "--ditto-ffi",
        type=Path,
        help="install the matching arm64 libdittoffi.so omitted by the draft AAR",
    )
    parser.add_argument(
        "--ditto-support-aar",
        type=Path,
        action="append",
        default=[],
        help="install a pinned draft transports/rustls/util/cinterop AAR; repeat for each",
    )
    parser.add_argument("--android-x86-64", action="store_true",
                        help="build or verify the additional Intel libraries for the Compose package upgrade")
    arguments = parser.parse_args()
    config = settings()
    source = DEPS_ROOT / "cocos2d-x"
    archive = DEPS_ROOT / f"cocos-deps-{config['cocos2dx.dependencies.version']}.zip"

    if arguments.check:
        if not source.is_dir():
            raise RuntimeError("Cocos2d-x checkout is missing. Run bootstrap.py before --check")
        checkout_source(config, source)
        version_file = source / "external" / "version.json"
        if not version_file.exists():
            raise RuntimeError("Cocos2d-x prebuilt dependencies are not installed")
        installed = json.loads(version_file.read_text()).get("prebuilt_libs_version")
        if installed != config["cocos2dx.dependencies.version"]:
            raise RuntimeError(f"Installed prebuilt dependencies are {installed!r}")
        if sha256(archive) != config["cocos2dx.dependencies.sha256"]:
            raise RuntimeError("Pinned dependency archive is missing or corrupt")
    else:
        checkout_source(config, source)
        install_prebuilts(config, source, archive)

    if arguments.android_x86_64:
        from x86_64_deps import prepare
        prepare(source, config, arguments.check)

    if arguments.kotlin_only:
        print(f"Cocos2d-x renderer ready: {source}")
        return 0

    ditto_aar = DEPS_ROOT / "ditto-cpp" / "ditto-cpp-release.aar"
    if arguments.ditto_aar is not None:
        source_aar = arguments.ditto_aar.expanduser().resolve()
        if not source_aar.is_file():
            raise RuntimeError(f"C++ Android AAR does not exist: {source_aar}")
        if sha256(source_aar) != config["ditto.android.aar.sha256"]:
            raise RuntimeError("C++ Android AAR does not match the pinned stack artifact")
        ditto_aar.parent.mkdir(parents=True, exist_ok=True)
        if source_aar != ditto_aar:
            shutil.copy2(source_aar, ditto_aar)
    if not ditto_aar.is_file() or sha256(ditto_aar) != config["ditto.android.aar.sha256"]:
        raise RuntimeError(
            "Pinned C++ Android AAR is missing or corrupt; pass --ditto-aar "
            "sdks/kotlin/api/ditto-cpp/build/outputs/aar/ditto-cpp-release.aar"
        )
    support = ditto_aar.parent / "support"
    support.mkdir(parents=True, exist_ok=True)
    support_hashes = {
        "transports-release.aar": config["ditto.android.transports.sha256"],
        "rustls-release.aar": config["ditto.android.rustls.sha256"],
        "util-release.aar": config["ditto.android.util.sha256"],
        "ditto-cinterop-release.aar": config["ditto.android.cinterop.sha256"],
    }
    for argument in arguments.ditto_support_aar:
        source_support = argument.expanduser().resolve()
        expected_hash = support_hashes.get(source_support.name)
        if expected_hash is None or not source_support.is_file() or sha256(source_support) != expected_hash:
            raise RuntimeError(f"Unsupported or non-matching Ditto support AAR: {source_support}")
        destination = support / source_support.name
        if source_support != destination:
            shutil.copy2(source_support, destination)
    for filename, expected_hash in support_hashes.items():
        installed = support / filename
        if not installed.is_file() or sha256(installed) != expected_hash:
            raise RuntimeError(f"Matching {filename} is required; pass --ditto-support-aar")
    package = ditto_aar.parent / "package"
    if package.exists():
        shutil.rmtree(package)
    with zipfile.ZipFile(ditto_aar) as zipped:
        zipped.extractall(package)
    ffi = ditto_aar.parent / "extra-jni" / "arm64-v8a" / "libdittoffi.so"
    if arguments.ditto_ffi is not None:
        source_ffi = arguments.ditto_ffi.expanduser().resolve()
        if not source_ffi.is_file() or sha256(source_ffi) != config["ditto.android.arm64.dittoffi.sha256"]:
            raise RuntimeError("libdittoffi.so does not match the pinned arm64 build")
        ffi.parent.mkdir(parents=True, exist_ok=True)
        if source_ffi != ffi:
            shutil.copy2(source_ffi, ffi)
    if not ffi.is_file() or sha256(ffi) != config["ditto.android.arm64.dittoffi.sha256"]:
        raise RuntimeError("Matching arm64 libdittoffi.so is required; pass --ditto-ffi")

    print(f"Cocos2d-x: {config['cocos2dx.sha']}")
    print(f"Prebuilt dependencies: {config['cocos2dx.dependencies.version']}")
    print(f"Ditto C++ stack: {config['ditto.stack.sha']}")
    print(f"Generated location: {source}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (KeyError, RuntimeError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        print(f"bootstrap failed: {error}", file=sys.stderr)
        sys.exit(1)
