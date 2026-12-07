#!/bin/bash
# RRNet view layout regressions (apple/Packages/RRNetViewTests), headless on the Mac: e.g. the hand of four cards fits a
# 390 pt iPhone (CardWidthTests). SwiftPM copies DittoSwift.framework unsigned and xctest refuses to load an unsigned
# library, so build, sign the copy ad hoc, then run without rebuilding.
#
# --ios: run the suites that cover iOS-only code (DuelRenderTests: the SKRenderer duel, `DuelRenderView`) on a throwaway
# iPhone 17 simulator, created and deleted here (the Mac-only suites are `#if os(macOS)` and compile to nothing there).
set -euo pipefail
cd "$(dirname "$0")/.."
PKG=apple/Packages/RRNetViewTests
if [[ "${1:-}" == "--ios" ]]; then
  SIM=$(xcrun simctl create "RR view tests" "iPhone 17")
  trap 'xcrun simctl shutdown "$SIM" >/dev/null 2>&1 || true; xcrun simctl delete "$SIM" >/dev/null 2>&1 || true' EXIT
  (cd "$PKG" && xcodebuild test -scheme RRNetViewTests-Package -destination "platform=iOS Simulator,id=$SIM" \
    -derivedDataPath ../../../build/DerivedData-viewtests-ios -skipPackagePluginValidation \
    -only-testing:RRNetViewTests/DuelRenderTests)
  exit 0
fi
swift build --package-path "$PKG" --build-tests
codesign --force --sign - "$PKG/.build/out/Products/Debug/DittoSwift.framework" 2>/dev/null \
  || codesign --force --sign - "$(find "$PKG/.build" -path '*Products/Debug/DittoSwift.framework' -maxdepth 5 | head -1)"
swift test --package-path "$PKG" --skip-build "$@"
