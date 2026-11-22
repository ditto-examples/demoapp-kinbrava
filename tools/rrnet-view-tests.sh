#!/bin/bash
# RRNet view layout regressions (apple/Packages/RRNetViewTests), headless on the Mac: e.g. the hand of four cards fits a
# 390 pt iPhone (CardWidthTests). SwiftPM copies DittoSwift.framework unsigned and xctest refuses to load an unsigned
# library, so build, sign the copy ad hoc, then run without rebuilding.
set -euo pipefail
cd "$(dirname "$0")/.."
PKG=apple/Packages/RRNetViewTests
swift build --package-path "$PKG" --build-tests
codesign --force --sign - "$PKG/.build/out/Products/Debug/DittoSwift.framework" 2>/dev/null \
  || codesign --force --sign - "$(find "$PKG/.build" -path '*Products/Debug/DittoSwift.framework' -maxdepth 5 | head -1)"
swift test --package-path "$PKG" --skip-build "$@"
