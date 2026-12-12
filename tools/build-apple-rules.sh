#!/bin/bash
set -eu
sdk=$1
src=$2
out=$3
mkdir -p "$out"
case "$sdk" in
    macosx) target=arm64-apple-macos11.0 ;;
    iphoneos) target=arm64-apple-ios15.0 ;;
    iphonesimulator) target=arm64-apple-ios15.0-simulator ;;
    *) exit 2 ;;
esac
sysroot=$(xcrun --sdk "$sdk" --show-sdk-path)
objects=()
for source in "$src"/src/*.cpp; do
    file=$(basename "$source" .cpp)
    object="$out/$file.o"
    xcrun --sdk "$sdk" clang++ -target "$target" -isysroot "$sysroot" -std=c++17 -O2 -I "$src/include" -c "$source" -o "$object"
    objects+=("$object")
done
xcrun libtool -static -o "$out/librrrules.a" "${objects[@]}"
