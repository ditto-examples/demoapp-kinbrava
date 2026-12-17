#!/usr/bin/env python3
"""Produce a desktop game with target-native Ditto, shared C++ rules and effects, and .NET."""
import argparse
import hashlib
import json
import os
import platform
import re
import plistlib
import shutil
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "build"
# Ditto 5.4.0-preview.1: the commit the Ditto 5.4.0-preview.1 NuGet package names as its source
# (branch releases/release-5.4.0-preview.1). Keep equal to DittoSwiftPackage in apple/.
SDK_REVISION = "09b4c4869dc354a147081a5664524f43d2d0c82e"


DOTNET_VERSION = "11.0.101"
DOTNET_DIR = BUILD / f"dotnet-{DOTNET_VERSION}"


def _windows():
    """Whether this is Windows; one place, so tests can take the Windows branch without patching os.name."""
    return os.name == "nt"


def _dotnet_name():
    return "dotnet.exe" if _windows() else "dotnet"


def known_dotnet_roots():
    roots = [Path.home() / ".dotnet", Path("/usr/local/share/dotnet"), Path("/usr/share/dotnet")]
    if os.environ.get("ProgramFiles"):
        roots.append(Path(os.environ["ProgramFiles"]) / "dotnet")
    on_path = shutil.which("dotnet")
    if on_path:
        roots.append(Path(on_path).resolve().parent)
    return roots


def _has_sdk(root):
    """True when root holds the pinned SDK. Checked by directory, not by `dotnet --version`: that prints the
    newest SDK when the root holds several 11.x ones and global.json (in monogame/) does not apply."""
    return (root / "sdk" / DOTNET_VERSION).is_dir() and (root / _dotnet_name()).is_file()


def _is_link(path):
    is_junction = getattr(os.path, "isjunction", lambda _: False)
    return os.path.islink(path) or is_junction(path)


def _remove_link(path):
    """Remove a symlink or junction without touching its target."""
    if os.path.islink(path):
        os.unlink(path)
    else:
        os.rmdir(path)


def ensure_dotnet(runner=subprocess, fetch=urllib.request.urlopen):
    """Return the pinned .NET SDK's dotnet: the local one, a host SDK linked in, or a fresh install."""
    os.environ["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
    executable = DOTNET_DIR / _dotnet_name()

    def ready():
        os.environ["DOTNET_ROOT"] = str(DOTNET_DIR)
        return executable

    if _has_sdk(DOTNET_DIR):
        return ready()
    # A stale link must go before anything is linked or installed, or the installer would write through it
    # into a host SDK.
    if _is_link(DOTNET_DIR):
        try:
            _remove_link(DOTNET_DIR)
        except OSError as error:
            raise SystemExit(f"ensure_dotnet: removing the stale link {DOTNET_DIR} failed: {error}")
    for root in known_dotnet_roots():
        if DOTNET_DIR.exists() or not _has_sdk(root):
            continue
        try:
            DOTNET_DIR.parent.mkdir(parents=True, exist_ok=True)
            if _windows():
                runner.run(["cmd", "/c", "mklink", "/J", str(DOTNET_DIR), str(root)], check=True, capture_output=True)
            else:
                DOTNET_DIR.symlink_to(root, target_is_directory=True)
        except (OSError, subprocess.CalledProcessError):
            continue
        if _has_sdk(DOTNET_DIR):
            return ready()
        if _is_link(DOTNET_DIR):
            _remove_link(DOTNET_DIR)
    windows = _windows()
    name = "dotnet-install.ps1" if windows else "dotnet-install.sh"
    script = BUILD / name
    try:
        request = urllib.request.Request(f"https://dot.net/v1/{name}", headers={"User-Agent": "runeraid-build"})
        with fetch(request, timeout=60) as response:
            body = response.read()
        BUILD.mkdir(parents=True, exist_ok=True)
        script.write_bytes(body)
        script.chmod(0o755)
    except OSError as error:
        raise SystemExit(f"ensure_dotnet: downloading https://dot.net/v1/{name} failed: {error}")
    if windows:
        command = ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(script),
                   "-Version", DOTNET_VERSION, "-InstallDir", str(DOTNET_DIR), "-NoPath"]
    else:
        command = ["bash", str(script), "--version", DOTNET_VERSION, "--install-dir", str(DOTNET_DIR), "--no-path"]
    try:
        runner.run(command, check=True)
    except (OSError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"ensure_dotnet: running {name} failed: {error}")
    if not _has_sdk(DOTNET_DIR):
        raise SystemExit(f"ensure_dotnet: after install, {DOTNET_DIR} has no sdk/{DOTNET_VERSION} and {_dotnet_name()}")
    return ready()


def run(*args, cwd=ROOT, **kwargs):
    subprocess.run([str(arg) for arg in args], cwd=cwd, check=True, **kwargs)


def host_rid():
    system = {"Windows": "win", "Linux": "linux", "Darwin": "osx"}[platform.system()]
    arch = {"x86_64": "x64", "amd64": "x64", "aarch64": "arm64", "arm64": "arm64"}[platform.machine().lower()]
    return f"{system}-{arch}"


def sdk_checkout(local_source):
    path = BUILD / "ditto-sdk"
    check = subprocess.run(["git", "-C", local_source, "cat-file", "-e", f"{SDK_REVISION}^{{commit}}"], capture_output=True)
    if check.returncode:
        # Release commits live on release branches, not main: fetch the commit itself.
        run("git", "-C", local_source, "fetch", "origin", SDK_REVISION)
    if not path.exists():
        # The Ditto tree has paths beyond Windows' 260-character limit.
        run("git", "-c", "core.longpaths=true", "-C", local_source, "worktree", "add", "--detach", path, SDK_REVISION)
    revision = subprocess.check_output(["git", "-C", path, "rev-parse", "HEAD"], text=True).strip()
    if revision != SDK_REVISION:
        # A worktree from an earlier pin: move it, unless it holds local changes.
        if subprocess.check_output(["git", "-C", path, "status", "--porcelain"], text=True).strip():
            raise SystemExit(f"{path} has local changes at {revision}; clean it to move to Ditto {SDK_REVISION}")
        run("git", "-c", "core.longpaths=true", "-C", path, "checkout", "--detach", SDK_REVISION)
        revision = subprocess.check_output(["git", "-C", path, "rev-parse", "HEAD"], text=True).strip()
    if revision != SDK_REVISION:
        raise SystemExit(f"Expected Ditto {SDK_REVISION} in {path}, found {revision}")
    return path


def game_libraries(rid, stage, fx, rules, sfx):
    system = rid.split("-")[0]
    suffix = {"win": ".dll", "linux": ".so", "osx": ".dylib"}[system]
    prefix = "" if system == "win" else "lib"
    stage.mkdir(parents=True, exist_ok=True)
    macos = [f"-DCMAKE_OSX_DEPLOYMENT_TARGET={MAC_MINIMUM}"] if system == "osx" else []
    run("cmake", "-S", ROOT / "cpp/fx", "-B", fx, "-DRRFX_SHARED=ON", "-DCMAKE_BUILD_TYPE=Release", *macos)
    run("cmake", "--build", fx, "--config", "Release", "--parallel")
    run("ctest", "--test-dir", fx, "-C", "Release", "--output-on-failure")
    shutil.copy2(next(fx.rglob(f"{prefix}rrfx{suffix}")), stage)
    run("cmake", "-S", ROOT / "cpp/rules", "-B", rules, "-DBUILD_SHARED_LIBS=ON",
        "-DRR_RULES_JNI=OFF", "-DCMAKE_BUILD_TYPE=Release", *macos)
    run("cmake", "--build", rules, "--config", "Release", "--parallel")
    run("ctest", "--test-dir", rules, "-C", "Release", "--output-on-failure")
    shutil.copy2(next(rules.rglob(f"{prefix}rrrules{suffix}")), stage)
    run("cmake", "-S", ROOT / "cpp/sfx", "-B", sfx, "-DRRSFX_SHARED=ON", "-DCMAKE_BUILD_TYPE=Release", *macos)
    run("cmake", "--build", sfx, "--config", "Release", "--parallel")
    run("ctest", "--test-dir", sfx, "-C", "Release", "--output-on-failure")
    shutil.copy2(next(sfx.rglob(f"{prefix}rrsfx{suffix}")), stage)


def native_libraries(source, rid):
    system = rid.split("-")[0]
    stage = BUILD / "desktop-native" / rid
    game_libraries(rid, stage, BUILD / "desktop-fx" / rid, BUILD / "desktop-rules-native" / rid,
                   BUILD / "desktop-sfx" / rid)
    if system == "osx":
        run("make", "-C", "crates/dittoffi", "build-dotnet-mac-aarch64", cwd=source)
        ffi = source / "sdks/dotnet/Ditto/libs/darwin-aarch64/libdittoffi.dylib"
    else:
        target = BUILD / "desktop-ditto" / rid
        run("cargo", "build", "--locked", "--release", "--lib", "-p", "dittoffi",
            "--features", "explicit-fs-storage,encryption", cwd=source,
            env=dict(os.environ, CARGO_TARGET_DIR=str(target)))
        ffi = target / "release" / ("dittoffi.dll" if system == "win" else "libdittoffi.so")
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
        if rid == "osx-arm64":
            (stage / "libaccesskit.dylib").write_bytes(bundle.read(f"{root}/lib/macos/arm64/shared/libaccesskit.dylib"))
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
        "-v", f"{ROOT / 'balance'}:/balance:ro",
        "-v", f"{access}:/access:ro", "-v", f"{script}:/compile.sh:ro",
        "-v", f"{stage}:/output", "-v", f"{cache}:/tool",
        "ubuntu:24.04", "bash", "/compile.sh", rid)


def check_staged_sdk(library, reuse):
    # The managed and native FFI bindings must come from the same SDK commit.
    stamp = library.parent / "ditto-sdk-build.txt"
    with library.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    expected = f"{SDK_REVISION} {digest.hexdigest()}\n"
    if reuse:
        if not stamp.is_file() or stamp.read_text() != expected:
            raise SystemExit(f"Rebuild the native Ditto SDK for {library.parent.name} from source before "
                             "using --staged-native. The library does not match a recorded build of the pinned SDK.")
    else:
        stamp.write_text(expected)


def windows_runtime(stage):
    # AccessKit links the Microsoft C runtime. Keep the app-local DLL alongside the game.
    url = ("https://download.microsoft.com/download/4/7/c/47c6134b-d61f-4024-83bd-b9c9ea951c25/"
           "Microsoft.VCLibs.x64.14.00.Desktop.appx")
    digest = "b56a9101f706f9d95f815f5b7fa6efbac972e86573d378b96a07cff5540c5961"
    package = BUILD / "vclibs-x64.appx"
    if not package.exists() or hashlib.sha256(package.read_bytes()).hexdigest() != digest:
        with urllib.request.urlopen(url) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("Microsoft VC runtime package failed checksum verification")
        package.write_bytes(data)
    with zipfile.ZipFile(package) as bundle:
        (stage / "vcruntime140.dll").write_bytes(bundle.read("vcruntime140.dll"))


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


MAC_BUNDLE = Path("Kinbrava Mesh.app/Contents")
# The oldest macOS the bundle runs on: the .NET 10 runtime's floor. The game's own C++ libraries are built for it too.
MAC_MINIMUM = "14.0"


def app_version():
    """CFBundleShortVersionString and CFBundleVersion, from the one source in RuneRaid.csproj."""
    project = (ROOT / "monogame/Game/RuneRaid.csproj").read_text()
    version = re.search(r"<Version>([^<]+)</Version>", project)
    build = re.search(r"<KinbravaBuildNumber>([^<]+)</KinbravaBuildNumber>", project)
    if not version or not build:
        raise SystemExit("RuneRaid.csproj has no <Version> or <KinbravaBuildNumber>")
    return version.group(1).strip(), build.group(1).strip()


def mac_bundle(depot):
    contents = depot / MAC_BUNDLE
    executable_dir = contents / "MacOS"
    payload = list(depot.iterdir())
    executable_dir.mkdir(parents=True)
    resources = contents / "Resources"
    resources.mkdir()
    frameworks = contents / "Frameworks"
    frameworks.mkdir()
    for file in payload:
        if file.suffix == ".dylib":
            file.rename(frameworks / file.name)
            (resources / file.name).symlink_to(Path("../Frameworks") / file.name)
        elif file.name == "RuneRaid":
            file.rename(executable_dir / file.name)
        else:
            file.rename(resources / file.name)
    # The apphost resolves the managed entry point to Resources, beside its runtime and assets.
    (executable_dir / "RuneRaid.dll").symlink_to("../Resources/RuneRaid.dll")
    short_version, build_number = app_version()
    with (contents / "Info.plist").open("wb") as output:
        plistlib.dump({
            "CFBundleName": "Kinbrava Mesh",
            "CFBundleDisplayName": "Kinbrava Mesh",
            "CFBundleIdentifier": "com.ditto.runeraid.monogame",
            "CFBundleExecutable": "RuneRaid",
            "CFBundleIconFile": "KinbravaMesh.icns",
            "CFBundlePackageType": "APPL",
            "CFBundleInfoDictionaryVersion": "6.0",
            "CFBundleShortVersionString": short_version,
            "CFBundleVersion": build_number,
            "LSMinimumSystemVersion": MAC_MINIMUM,
            "LSApplicationCategoryType": "public.app-category.role-playing-games",
            "NSHighResolutionCapable": True,
            "NSBluetoothAlwaysUsageDescription": "Kinbrava Mesh uses Bluetooth to play with nearby players without the internet.",
            "NSLocalNetworkUsageDescription": "Kinbrava Mesh uses your local network to play with nearby players.",
            "NSBonjourServices": ["_http-alt._tcp.", "_http-alt._udp."],
            "NSCameraUsageDescription": "Kinbrava Mesh scans prize QR codes to look up a run and mark its prize claimed.",
        }, output)
    if platform.system() == "Darwin":
        run("codesign", "--force", "--deep", "--sign", "-", contents.parent)
        run("codesign", "--verify", "--deep", "--strict", contents.parent)
    # Existing CLI and Steam launch paths still start the bundled executable.
    (depot / "RuneRaid").symlink_to(MAC_BUNDLE / "MacOS/RuneRaid")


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
                binary = MAC_BUNDLE / "MacOS/RuneRaid" if game.name.startswith("osx-") else Path("RuneRaid")
                if not bundle.getmember(f"{game.name}/{binary.as_posix()}").mode & 0o111:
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
    args = parser.parse_args()
    if args.vm_native and args.rid.startswith("osx"):
        parser.error("The Linux guest builds Linux and Windows targets.")
    if args.rid != host_rid() and not (args.staged_native or args.vm_native):
        parser.error("Cross-publishing requires --vm-native or --staged-native.")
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
    prefix = "" if args.rid.startswith("win") else "lib"
    for name in ["rrfx", "rrrules", "rrsfx", "dittoffi"]:
        file = native / f"{prefix}{name}{suffix}"
        if not file.is_file():
            raise SystemExit(f"Missing target library {file}")
    check_staged_sdk(native / f"{prefix}dittoffi{suffix}", args.staged_native)
    dest = BUILD / "desktop" / args.rid
    dest.parent.mkdir(parents=True, exist_ok=True)
    # Stage an entire depot so a failed publish preserves the last working build.
    with tempfile.TemporaryDirectory(prefix=f".{args.rid}-", dir=dest.parent) as temp:
        stage = Path(temp) / "game"
        run(ensure_dotnet(), "publish", "Game/RuneRaid.csproj", "-c", "Release", "-r", args.rid,
            "--self-contained", "-o", stage, cwd=ROOT / "monogame")
        if args.rid == "win-x64":
            windows_runtime(stage)
        notices(stage, source, access)
        if args.rid.startswith("osx-"):
            mac_bundle(stage)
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
