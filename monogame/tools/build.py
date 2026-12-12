#!/usr/bin/env python3
"""Produce a desktop game with target-native Ditto, rrfx, .NET and a private rules runtime."""
import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build"
SDK_REVISION = "0012ab6e9d8950a356a3b05a9c0bffc7310c1b02"


def run(*args, cwd=ROOT, **kwargs):
    subprocess.run([str(arg) for arg in args], cwd=cwd, check=True, **kwargs)


def host_rid():
    system = {"Windows": "win", "Linux": "linux", "Darwin": "osx"}[platform.system()]
    arch = {"x86_64": "x64", "amd64": "x64", "aarch64": "arm64", "arm64": "arm64"}[platform.machine().lower()]
    return f"{system}-{arch}"


def sdk_checkout(local_source):
    path = BUILD / "ditto-sdk"
    if not path.exists():
        check = subprocess.run(["git", "-C", local_source, "cat-file", "-e", SDK_REVISION], capture_output=True)
        if check.returncode:
            run("git", "-C", local_source, "fetch", "origin", "main")
        run("git", "-C", local_source, "worktree", "add", "--detach", path, SDK_REVISION)
    revision = subprocess.check_output(["git", "-C", path, "rev-parse", "HEAD"], text=True).strip()
    if revision != SDK_REVISION:
        raise SystemExit(f"Expected Ditto {SDK_REVISION} in {path}, found {revision}")
    return path


def native_libraries(source, rid):
    system = rid.split("-")[0]
    suffix = {"win": ".dll", "linux": ".so", "osx": ".dylib"}[system]
    prefix = "" if system == "win" else "lib"
    stage = BUILD / "desktop-native" / rid
    stage.mkdir(parents=True, exist_ok=True)
    fx = BUILD / "desktop-fx" / rid
    run("cmake", "-S", ROOT / "cpp/fx", "-B", fx, "-DRRFX_SHARED=ON", "-DCMAKE_BUILD_TYPE=Release")
    run("cmake", "--build", fx, "--config", "Release", "--parallel")
    run("ctest", "--test-dir", fx, "-C", "Release", "--output-on-failure")
    shutil.copy2(next(fx.rglob(f"{prefix}rrfx{suffix}")), stage)
    rules = BUILD / "desktop-rules-native" / rid
    run("cmake", "-S", ROOT / "cpp/rules", "-B", rules, "-DBUILD_SHARED_LIBS=ON",
        "-DRR_RULES_JNI=ON", "-DCMAKE_BUILD_TYPE=Release")
    run("cmake", "--build", rules, "--config", "Release", "--parallel")
    run("ctest", "--test-dir", rules, "-C", "Release", "--output-on-failure")
    shutil.copy2(next(rules.rglob(f"{prefix}rrrules{suffix}")), stage)
    if system == "osx":
        run("make", "-C", "crates/dittoffi", "build-dotnet-mac-aarch64", cwd=source)
        ffi = source / "sdks/dotnet/Ditto/libs/darwin-aarch64/libdittoffi.dylib"
    else:
        target = BUILD / "desktop-ditto" / rid
        run("cargo", "build", "--locked", "--release", "--lib", "-p", "dittoffi",
            "--features", "explicit-fs-storage,encryption", cwd=source,
            env=dict(os.environ, CARGO_TARGET_DIR=str(target)))
        ffi = target / "release" / f"{prefix}dittoffi{suffix}"
    shutil.copy2(ffi, stage)


def accesskit(stage, rid, staged, vm=False):
    version = "0.24.0"
    archive = BUILD / "accesskit.zip"
    if not archive.exists():
        request = urllib.request.Request(
            "https://api.github.com/repos/AccessKit/accesskit-c/releases/assets/842495126",
            headers={"Accept": "application/octet-stream", "User-Agent": "kinbrava-desktop-build"})
        with urllib.request.urlopen(request) as response, archive.with_suffix(".part").open("wb") as output:
            shutil.copyfileobj(response, output)
        archive.with_suffix(".part").replace(archive)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != "648da01c966ad94aef91d15b3af3ffb1f988c137368608b441e3ca4e949cc186":
        raise SystemExit(f"AccessKit archive checksum mismatch in {archive}")
    root = f"accesskit-c-{version}"
    source = BUILD / root
    with zipfile.ZipFile(archive) as bundle:
        for member in ("LICENSE-MIT", "LICENSE-APACHE"):
            bundle.extract(f"{root}/{member}", BUILD)
        name = "accesskit.dll" if rid.startswith("win-") else "libaccesskit.so"
        if rid.startswith("osx-"):
            return source
        if staged:
            if not (stage / name).is_file():
                raise SystemExit(f"Missing {stage / name}")
        elif rid == "linux-arm64":
            for member in bundle.namelist():
                if member.startswith(f"{root}/src/") or member in (f"{root}/Cargo.toml", f"{root}/Cargo.lock"):
                    bundle.extract(member, BUILD)
            if vm:
                return source
            run("cargo", "build", "--locked", "--release", cwd=source)
            shutil.copy2(source / "target/release" / name, stage)
        else:
            arch = "windows/x86_64/msvc" if rid == "win-x64" else "linux/x86_64"
            (stage / name).write_bytes(bundle.read(f"{root}/lib/{arch}/shared/{name}"))
    return source


def vm_native(source, rid, stage, access):
    cache = BUILD / {"linux-arm64": "linux-toolchain", "linux-x64": "linux-x64-toolchain", "win-x64": "win-x64-toolchain"}[rid]
    cache.mkdir(parents=True, exist_ok=True)
    script = ROOT / "monogame/tools/vm-native.sh"
    run("docker", "run", "--rm", "--platform", "linux/arm64",
        "-v", f"{source}:/code:ro", "-v", f"{ROOT / 'cpp'}:/cpp:ro",
        "-v", f"{access}:/access:ro", "-v", f"{script}:/compile.sh:ro",
        "-v", f"{stage}:/output", "-v", f"{cache}:/tool",
        "ubuntu:24.04", "bash", "/compile.sh", rid)


def notices(dest, ditto, access):
    out = dest / "Notices"
    out.mkdir(exist_ok=True)
    shutil.copy2(ROOT / "cpp/rules/third_party/nlohmann/LICENSE.MIT", out / "nlohmann-json.txt")
    shutil.copy2(ditto / "sdks/dotnet/Ditto/License.md", out / "Ditto.md")
    for name in ("LICENSE-MIT", "LICENSE-APACHE"):
        shutil.copy2(access / name, out / f"AccessKit-{name}")
    assets = json.loads((ROOT / "monogame/Game/obj/project.assets.json").read_text())
    packages = [Path(path) for path in assets["packageFolders"]]
    for package, metadata in assets["libraries"].items():
        if metadata["type"] != "package":
            continue
        for folder in packages:
            directory = folder / metadata["path"]
            if directory.is_dir():
                for file in directory.iterdir():
                    if file.is_file() and file.name.lower().startswith(("license", "third-party-notices", "thirdpartynotices")):
                        shutil.copy2(file, out / (package.replace("/", "-") + "-" + file.name))
                break


def archive_game(game):
    folder = BUILD / "desktop-downloads"
    folder.mkdir(exist_ok=True)
    windows = game.name.startswith("win-")
    archive = folder / ("kinbrava-" + game.name + (".zip" if windows else ".tar.gz"))
    with tempfile.TemporaryDirectory(dir=folder) as temp:
        staged = Path(temp) / archive.name
        if windows:
            with zipfile.ZipFile(staged, "w", zipfile.ZIP_DEFLATED, compresslevel=5) as bundle:
                for path in sorted(game.rglob("*")):
                    if path.is_file():
                        bundle.write(path, path.relative_to(game.parent))
            with zipfile.ZipFile(staged) as bundle:
                if error := bundle.testzip():
                    raise RuntimeError(f"Archive verification failed at {error}")
        else:
            with tarfile.open(staged, "w:gz", compresslevel=5) as bundle:
                bundle.add(game, arcname=game.name)
            with tarfile.open(staged) as bundle:
                if not bundle.getmember(f"{game.name}/RuneRaid").mode & 0o111:
                    raise RuntimeError("Archive lost executable permissions")
        staged.replace(archive)
    return archive


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ditto-repo", type=Path, default=Path.home() / "Developer/ditto")
    parser.add_argument("--rid", default=host_rid(), choices=["osx-arm64", "linux-arm64", "linux-x64", "win-x64"])
    native_mode = parser.add_mutually_exclusive_group()
    native_mode.add_argument("--vm-native", action="store_true",
                             help="Build target libraries from source inside an ARM64 Linux Docker VM.")
    native_mode.add_argument("--staged-native", action="store_true",
                        help="Use target libraries already built in build/desktop-native/<rid>.")
    parser.add_argument("--archive", action="store_true", help="Also create a complete portable archive.")
    parser.add_argument("--runtime", type=Path, help="A Java 17 runtime image or JRE for the requested target")
    args = parser.parse_args()
    if args.vm_native and args.rid.startswith("osx"):
        parser.error("The Linux guest builds Linux and Windows targets.")
    if args.rid != host_rid() and not ((args.staged_native or args.vm_native) and args.runtime):
        parser.error("Cross-publishing needs --vm-native or --staged-native, and a --runtime built for the target.")
    BUILD.mkdir(exist_ok=True)
    source = sdk_checkout(args.ditto_repo.resolve())
    native = BUILD / "desktop-native" / args.rid
    native.mkdir(parents=True, exist_ok=True)
    access = accesskit(native, args.rid, args.staged_native, vm=args.vm_native)
    if args.vm_native:
        vm_native(source, args.rid, native, access)
    elif not args.staged_native:
        native_libraries(source, args.rid)
    suffix = {"win": ".dll", "linux": ".so", "osx": ".dylib"}[args.rid.split("-")[0]]
    for name in ["rrfx", "rrrules", "dittoffi"]:
        file = native / (("" if args.rid.startswith("win") else "lib") + name + suffix)
        if not file.is_file():
            raise SystemExit(f"Missing target library {file}")
    gradle = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    run(gradle, ":monogame:rules:stage")
    dest = BUILD / "desktop" / args.rid
    dest.parent.mkdir(parents=True, exist_ok=True)
    # Stage an entire depot so a failed publish preserves the last working build.
    with tempfile.TemporaryDirectory(prefix=f".{args.rid}-", dir=dest.parent) as temp:
        stage = Path(temp) / "game"
        run("dotnet", "publish", "Game/RuneRaid.csproj", "-c", "Release", "-r", args.rid,
            "--self-contained", "-o", stage, cwd=ROOT / "monogame")
        executable = "java.exe" if args.rid.startswith("win-") else "java"
        if args.runtime:
            if not (args.runtime / "bin" / executable).is_file():
                raise SystemExit(f"Missing {executable} in {args.runtime}/bin")
            shutil.copytree(args.runtime, stage / "runtime", symlinks=True)
        else:
            run("jlink", "--add-modules", "java.base,jdk.unsupported", "--strip-debug",
                "--no-header-files", "--no-man-pages", "--output", stage / "runtime")
        if args.rid == "win-x64":
            # AccessKit imports this DLL in the game process, outside the bundled JVM.
            vc_runtime = stage / "runtime/bin/vcruntime140.dll"
            if not (stage / "vcruntime140.dll").is_file():
                if not vc_runtime.is_file():
                    raise SystemExit("The Windows depot requires an x64 vcruntime140.dll. "
                                     "Use a target JRE that includes it or stage its redistributable in desktop-native/win-x64.")
                shutil.copy2(vc_runtime, stage)
        notices(stage, source, access)
        if args.rid == host_rid():
            binary = stage / ("RuneRaid.exe" if os.name == "nt" else "RuneRaid")
            run(binary, "--check-fixtures", ROOT / "proto/fixtures")
        previous = Path(temp) / "previous"
        if dest.exists():
            dest.rename(previous)
        try:
            stage.rename(dest)
        except OSError:
            if previous.exists():
                previous.rename(dest)
            raise
    print(dest)
    if args.archive:
        print(archive_game(dest))


if __name__ == "__main__":
    main()
