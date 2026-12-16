#!/bin/bash
# Runs inside a disposable ARM64 Ubuntu container. /code is the pinned Ditto
# worktree and /tool contains only this target's Rust cache and build products.
set -euo pipefail
rid=$1
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq curl ca-certificates build-essential cmake git libclang-dev clang pkg-config libssl-dev libdbus-1-dev libudev-dev protobuf-compiler libbluetooth-dev python3 perl libsqlite3-dev
export RUSTUP_HOME=/tool/rustup CARGO_HOME=/tool/cargo PATH=/tool/cargo/bin:$PATH CARGO_TARGET_DIR=/tool/target
toolchain=$(cat /code/rust-toolchain)
if ! command -v rustup >/dev/null; then
    curl --proto '=https' --tlsv1.2 -fsSL https://sh.rustup.rs -o /tmp/rustup
    sh /tmp/rustup -y --profile minimal --default-toolchain "$toolchain"
fi
rustup toolchain install "$toolchain" --profile minimal
cmake_args=()
target_args=()
output=release
ffi=libdittoffi.so
fx=librrfx.so
case "$rid" in
linux-arm64) ;;
linux-x64)
    dpkg --add-architecture amd64
    sed -i '/^URIs:.*ports.ubuntu.com/i Architectures: arm64' /etc/apt/sources.list.d/ubuntu.sources
    cat > /etc/apt/sources.list.d/desktop-amd64.list <<'SOURCES'
deb [arch=amd64] http://archive.ubuntu.com/ubuntu noble main universe
deb [arch=amd64] http://archive.ubuntu.com/ubuntu noble-updates main universe
deb [arch=amd64] http://security.ubuntu.com/ubuntu noble-security main universe
SOURCES
    apt-get update -qq
    apt-get install -y -qq g++-x86-64-linux-gnu libssl-dev:amd64 libdbus-1-dev:amd64 libudev-dev:amd64 libbluetooth-dev:amd64
    triple=x86_64-unknown-linux-gnu
    export CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER=x86_64-linux-gnu-gcc CC_x86_64_unknown_linux_gnu=x86_64-linux-gnu-gcc CXX_x86_64_unknown_linux_gnu=x86_64-linux-gnu-g++
    export PKG_CONFIG_ALLOW_CROSS=1 PKG_CONFIG_PATH_x86_64_unknown_linux_gnu=/usr/lib/x86_64-linux-gnu/pkgconfig
    cmake_args=(-DCMAKE_SYSTEM_NAME=Linux -DCMAKE_C_COMPILER=x86_64-linux-gnu-gcc -DCMAKE_CXX_COMPILER=x86_64-linux-gnu-g++)
    ;;
win-x64)
    apt-get install -y -qq g++-mingw-w64-x86-64-posix nasm
    triple=x86_64-pc-windows-gnu
    ffi=dittoffi.dll
    fx=rrfx.dll
    export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=x86_64-w64-mingw32-gcc-posix CC_x86_64_pc_windows_gnu=x86_64-w64-mingw32-gcc-posix CXX_x86_64_pc_windows_gnu=x86_64-w64-mingw32-g++-posix
    cmake_args=(-DCMAKE_SYSTEM_NAME=Windows -DCMAKE_C_COMPILER=x86_64-w64-mingw32-gcc-posix -DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++-posix '-DCMAKE_SHARED_LINKER_FLAGS=-static-libgcc -static-libstdc++ -static' -DCMAKE_SHARED_LIBRARY_PREFIX=)
    ;;
*) exit 2 ;;
esac
if [[ -n ${triple:-} ]]; then
    rustup target add --toolchain "$toolchain" "$triple"
    target_args=(--target "$triple")
    output="$triple/release"
fi
cd /code
cargo build --locked --release -j 4 -p dittoffi --features encryption "${target_args[@]}"
cp "/tool/target/$output/$ffi" "/output/$ffi"
cmake -S /cpp/fx -B /tmp/rrfx -DRRFX_SHARED=ON -DCMAKE_BUILD_TYPE=Release "${cmake_args[@]}"
cmake --build /tmp/rrfx --parallel 4
cp /tmp/rrfx/*"$fx" "/output/$fx"
cmake -S /cpp/rules -B /tmp/rrrules -DBUILD_SHARED_LIBS=ON -DRR_RULES_JNI=OFF -DCMAKE_BUILD_TYPE=Release "${cmake_args[@]}"
cmake --build /tmp/rrrules --parallel 4
rules=${fx/rrfx/rrrules}
cp "/tmp/rrrules/$rules" "/output/$rules"
cmake -S /cpp/sfx -B /tmp/rrsfx -DRRSFX_SHARED=ON -DCMAKE_BUILD_TYPE=Release "${cmake_args[@]}"
cmake --build /tmp/rrsfx --parallel 4
sfx=${fx/rrfx/rrsfx}
cp "/tmp/rrsfx/$sfx" "/output/$sfx"
if [[ $rid == linux-arm64 ]]; then
    ctest --test-dir /tmp/rrrules --output-on-failure
    ctest --test-dir /tmp/rrfx --output-on-failure
    ctest --test-dir /tmp/rrsfx --output-on-failure
    cd /access
    CARGO_TARGET_DIR=/tool/accesskit cargo "+$toolchain" build --locked --release -j 4
    cp /tool/accesskit/release/libaccesskit.so /output/
fi
