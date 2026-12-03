"""Build Cocos v4's missing Intel Android archives with the project's Android NDK."""
from __future__ import annotations

import fcntl
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile

from bootstrap import download, sha256


# Source build output -> directory and archive name expected by Cocos.
ARCHIVES = {
    "box2d/libbox2d.a": "Box2D/libbox2d.a",
    **{f"bullet/src/{name}/lib{name}.a": f"bullet/lib{name}.a"
       for name in ("BulletCollision", "BulletDynamics", "BulletMultiThreaded", "LinearMath", "MiniCL")},
    "chipmunk/src/libchipmunk.a": "chipmunk/libchipmunk.a",
    "curl/lib/.libs/libcurl.a": "curl/libcurl.a",
    "freetype/libfreetype.a": "freetype2/libfreetype.a",
    "jpeg/.libs/libjpeg.a": "jpeg/libjpeg.a",
    "openssl/libcrypto.a": "openssl/libcrypto.a",
    "openssl/libssl.a": "openssl/libssl.a",
    "png/libpng16.a": "png/libpng.a",
    "uv/libuv_a.a": "uv/libuv_a.a",
    "webp/src/.libs/libwebp.a": "webp/libwebp.a",
    "websockets/lib/libwebsockets.a": "websockets/libwebsockets.a",
    "zlib/libz.a": "zlib/libz.a",
}


def configure_sources(work: Path, cache: Path, lockfile: Path) -> None:
    for line in lockfile.read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        name, digest, url = line.split()
        archive = cache / f"{name}.tar.gz"
        if not archive.exists() or sha256(archive) != digest:
            download(url, archive)
        if sha256(archive) != digest:
            raise RuntimeError(f"Unexpected SHA-256 for {name}")
        source = work / "src" / name
        source.mkdir(parents=True)
        subprocess.run(["tar", "-xzf", archive, "--strip-components=1", "-C", source], check=True)

    # These are the upstream ABI patches used to produce the headers in the binary pack.
    for name, patch in (("box2d", "cocos2d"), ("bullet", "cocos2d"), ("chipmunk", "cocos2d"),
                        ("uv", "android_remove_pthread_rt"), ("websockets", "remove-werror")):
        source = work / "src" / name
        # Give git apply an independent root even when the build runs inside a parent Git worktree.
        subprocess.run(["git", "init", "-q"], cwd=source, check=True)
        patchfile = work / "src/patches/contrib/src" / name / f"{patch}.patch"
        subprocess.run(["git", "apply", "--whitespace=nowarn", patchfile], cwd=source, check=True)

    # Modern Perl exports :glob in place of the historical glob alias.
    for name in ("Configure", "test/build.info"):
        script = work / "src/openssl" / name
        script.write_text(script.read_text().replace("qw/glob/", "qw/:glob/"))


def compile_libraries(work: Path, sdk: Path, config: dict[str, str]) -> None:
    ndk = sdk / "ndk" / config["android.ndk"]
    cmake_bin = sdk / "cmake" / config["android.cmake"] / "bin"
    llvm_bins = list((ndk / "toolchains/llvm/prebuilt").glob("*/bin"))
    if len(llvm_bins) != 1 or not (cmake_bin / "cmake").is_file():
        raise RuntimeError(f"Install NDK {config['android.ndk']} and CMake {config['android.cmake']} in {sdk}")
    llvm = llvm_bins[0]
    triple = "x86_64-linux-android"
    cc = llvm / f"{triple}29-clang"
    prefix = work / "prefix"
    env = dict(os.environ, CC=str(cc), CXX=str(cc) + "++", AR=str(llvm / "llvm-ar"),
               RANLIB=str(llvm / "llvm-ranlib"), NM=str(llvm / "llvm-nm"), STRIP=str(llvm / "llvm-strip"),
               CFLAGS="-O2 -fPIC", CXXFLAGS="-O2 -fPIC", PATH=f"{llvm}:{os.environ['PATH']}",
               PKG_CONFIG_LIBDIR=str(prefix / "lib/pkgconfig"), PKG_CONFIG_PATH="")
    jobs = str(min(12, os.cpu_count() or 1))
    machine = "aarch64" if platform.machine() == "arm64" else platform.machine()
    host = f"{machine}-{'apple-darwin' if platform.system() == 'Darwin' else 'linux-gnu'}"

    def run(name, *args):
        build = work / "out" / name
        build.mkdir(parents=True, exist_ok=True)
        subprocess.run(args, cwd=build, env=env, check=True)

    def cmake(name, targets, *options):
        run(name, cmake_bin / "cmake", "-S", work / "src" / name, "-B", ".", "-G", "Ninja",
            f"-DCMAKE_MAKE_PROGRAM={cmake_bin}/ninja", f"-DCMAKE_TOOLCHAIN_FILE={ndk}/build/cmake/android.toolchain.cmake",
            "-DANDROID_ABI=x86_64", "-DANDROID_PLATFORM=android-29", "-DCMAKE_BUILD_TYPE=Release",
            "-DCMAKE_POSITION_INDEPENDENT_CODE=ON", "-DCMAKE_CXX_STANDARD=11", *options)
        run(name, cmake_bin / "cmake", "--build", ".", "--parallel", jobs, "--target", *targets)

    def configure(name, *options):
        run(name, work / "src" / name / "configure", f"--host={triple}", f"--build={host}",
            "--enable-static", "--disable-shared", "--with-pic", *options)

    cmake("box2d", ["box2d"])
    cmake("bullet", ["BulletCollision", "BulletDynamics", "LinearMath", "BulletMultiThreaded", "MiniCL"],
          "-DBUILD_CPU_DEMOS=OFF", "-DBUILD_EXTRAS=OFF", "-DBUILD_UNIT_TESTS=OFF",
          "-DBUILD_DEMOS=OFF", "-DBUILD_MULTITHREADING=ON")
    cmake("chipmunk", ["chipmunk_static"], "-DBUILD_DEMOS=OFF", "-DBUILD_SHARED=OFF")
    cmake("freetype", ["freetype"])
    cmake("png", ["png16_static"], "-DSKIP_INSTALL_ALL=ON", "-DPNG_SHARED=OFF", "-DPNG_TESTS=OFF")
    cmake("uv", ["uv_a"], "-DBUILD_TESTING=OFF")
    cmake("zlib", ["zlibstatic"])
    configure("jpeg")
    run("jpeg", "make", "-j" + jobs, "libjpeg.la")
    configure("webp")
    run("webp", "make", "-C", "src", "-j" + jobs)

    run("openssl", "perl", work / "src/openssl/Configure", "linux-x86_64", "no-shared", "no-asm",
        "no-unit-test", "--prefix=/usr", "--openssldir=/system/etc/security", "--libdir=lib", "-fPIC")
    run("openssl", "make", "-j" + jobs, "build_libs")
    run("openssl", "make", f"DESTDIR={prefix}", "install_dev")
    ssl = prefix / "usr"
    # OpenSSL installs its .pc files with prefix=/usr under the Android staging root.
    env["PKG_CONFIG_SYSROOT_DIR"] = str(prefix)
    configure("curl", f"--with-ssl={ssl}", "--without-libidn", "--without-librtmp", "--disable-ldap",
              "--disable-ldaps", "--without-ca-bundle", "--with-ca-path=/system/etc/security/cacerts")
    run("curl", "make", "-C", "lib", "-j" + jobs)
    cmake("websockets", ["websockets"], "-DLWS_WITH_LIBUV=ON", "-DLWS_WITH_SSL=ON", "-DLWS_WITH_SHARED=OFF",
          "-DLWS_WITHOUT_TESTAPPS=ON", "-DLWS_IPV6=ON", "-DLWS_WITHOUT_DAEMONIZE=ON",
          f"-DLWS_OPENSSL_LIBRARIES={ssl}/lib/libssl.a;{ssl}/lib/libcrypto.a",
          f"-DLWS_OPENSSL_INCLUDE_DIRS={ssl}/include", f"-DLWS_LIBUV_LIBRARIES={work}/out/uv/libuv_a.a",
          f"-DLWS_LIBUV_INCLUDE_DIRS={work}/src/uv/include")


def prepare(engine: Path, config: dict[str, str], check: bool) -> None:
    deps = engine.parent
    cache = deps / "x86_64"
    lockfile = Path(__file__).resolve().parents[1] / "x86_64-sources.lock"
    fingerprint = hashlib.sha256(lockfile.read_bytes() + Path(__file__).read_bytes()
                                 + json.dumps(config, sort_keys=True).encode()).hexdigest()
    cache.mkdir(exist_ok=True)
    stamp = cache / "installed.json"
    with (cache / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if stamp.is_file():
            state = json.loads(stamp.read_text())
            if state["recipe"] == fingerprint and all(
                (deps / path).is_file() and sha256(deps / path) == digest for path, digest in state["files"].items()
            ):
                return
        if check:
            raise RuntimeError("Intel Android dependencies are missing or stale. Run bootstrap.py --kotlin-only --android-x86-64")
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        if not sdk:
            raise RuntimeError("Set ANDROID_HOME to the Android SDK installation")
        with tempfile.TemporaryDirectory(dir=cache) as temporary:
            work = Path(temporary)
            configure_sources(work, cache, lockfile)
            compile_libraries(work, Path(sdk).resolve(), config)
            headers = work / "include"
            shutil.copytree(work / "prefix/usr/include/openssl", headers / "openssl")
            curl_headers = headers / "curl"
            curl_headers.mkdir()
            for header in (work / "src/curl/include/curl").glob("*.h"):
                shutil.copy2(header, curl_headers)
            shutil.copy2(work / "out/curl/include/curl/curlbuild.h", curl_headers)
            shutil.copytree(work / "out/websockets/include", headers, dirs_exist_ok=True)
            outputs = {p: cache / p.relative_to(work) for p in headers.rglob("*.h")}
            for src, dst in ARCHIVES.items():
                folder, filename = dst.split("/")
                outputs[work / "out" / src] = engine / "external" / folder / "prebuilt/android/x86_64" / filename

            # Publish only after every output exists. A failed or interrupted build can be retried.
            files = {str(dst.relative_to(deps)): sha256(src) for src, dst in outputs.items()}
            stamp.unlink(missing_ok=True)
            for src, dst in outputs.items():
                dst.parent.mkdir(parents=True, exist_ok=True)
                src.replace(dst)
            temp_stamp = work / "installed.json"
            temp_stamp.write_text(json.dumps({"recipe": fingerprint, "files": files}, indent=2) + "\n")
            temp_stamp.replace(stamp)
