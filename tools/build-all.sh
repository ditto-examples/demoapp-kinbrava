#!/usr/bin/env bash
# Build every variant of every app and report PASS/FAIL. Run on a Mac from anywhere in the repo:
#   tools/build-all.sh
# Logs: build/logs/<name>.log  ·  Summary: build/logs/summary.txt (both git-ignored)
set -uo pipefail
cd "$(dirname "$0")/.."
LOG=build/logs
DD=build/DerivedData
mkdir -p "$LOG"
: > "$LOG/summary.txt"
fails=0

run() {
  local name=$1; shift
  printf '==> %-28s' "$name"
  if "$@" > "$LOG/$name.log" 2>&1; then
    echo "PASS"; echo "PASS  $name" >> "$LOG/summary.txt"
  else
    echo "FAIL  (build/logs/$name.log)"; fails=$((fails + 1))
    { echo "FAIL  $name"
      grep -E "error:|error: |e: |FAILURE|What went wrong" "$LOG/$name.log" | grep -v "^warning" | sort -u | head -20 | sed 's/^/      /'
    } >> "$LOG/summary.txt"
  fi
}

# --- Native rules through the Android/JVM bindings ---
run android-core-test     ./gradlew :android:core:test

# --- Message contract: fixtures current, Swift and Kotlin both match them ---
run proto-fixtures-check  swift run --package-path tools/fixturegen fixturegen --check
run proto-swift-test      swift test --package-path apple/Packages/RRProto
run proto-kotlin-test     ./gradlew :android:proto:test
run cpp-fx-test          sh -c 'cmake -S cpp/fx -B build/cpp-fx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-fx && ctest --test-dir build/cpp-fx --output-on-failure'
run cpp-rules-test       sh -c 'cmake -S cpp/rules -B build/cpp-rules -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-rules && ctest --test-dir build/cpp-rules --output-on-failure'
run cpp-sfx-test         sh -c 'uv run tools/audio/gen_catalog.py --check && cmake -S cpp/sfx -B build/cpp-sfx -DCMAKE_BUILD_TYPE=Debug && cmake --build build/cpp-sfx && ctest --test-dir build/cpp-sfx --output-on-failure'
run monogame-desktop      python3 monogame/tools/check.py

android_player() {
  local variant=$1
  shift
  python3 android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64 &&
    ./gradlew "$@" ":android-cocos:app:assembleKotlinDitto${variant}"
}

run android-debug         android_player Debug :android-cocos:app:testKotlinDittoDebugUnitTest
run android-release       android_player Release

# --- Apple: both apps × iOS simulator, iOS device, macOS ---
# SKILL-FINDING SF-009: ARCHS=arm64 must be on the command line, not only in the project.
# ARCHS=arm64 on the command line: Ditto 5.1+ ships no x86_64 slice, generic destinations
# otherwise build x86_64 too, and the project's ARCHS setting does not reach SwiftPM package
# targets such as RRNet (swift-sdk skill, references/versions.md).
xb() {
  local scheme=$1 dest=$2; shift 2
  # -skipPackagePluginValidation: RRProto runs the swift-protobuf build plugin (Xcode asks once in the GUI).
  xcodebuild -project apple/RuneRaid.xcodeproj -scheme "$scheme" -configuration Debug -skipPackagePluginValidation \
    -destination "$dest" -derivedDataPath "$DD" -allowProvisioningUpdates ARCHS=arm64 "$@" build
}
run host-ios-simulator    xb RuneRaidHost   'generic/platform=iOS Simulator'
run host-ios-device       xb RuneRaidHost   'generic/platform=iOS'
run host-macos            xb RuneRaidHost   'generic/platform=macOS'
run player-ios-simulator  xb RuneRaidPlayer 'generic/platform=iOS Simulator'
run player-ios-device     xb RuneRaidPlayer 'generic/platform=iOS'
run player-macos          xb RuneRaidPlayer 'generic/platform=macOS'

echo; cat "$LOG/summary.txt"
echo; [ "$fails" -eq 0 ] && echo "ALL BUILDS PASSED" || echo "$fails BUILD(S) FAILED"
exit "$fails"
