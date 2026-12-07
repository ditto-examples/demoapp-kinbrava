// swift-tools-version:6.0
// RRNetViewTests: SwiftUI layout regressions for RRNet's views, hosted headless on the Mac (no simulator).
// A package of its own, so `swift test --package-path apple/Packages/RRNet --filter RRFormatTests` stays Ditto-free: these
// tests link RRNet (and DittoSwift.framework, which SwiftPM copies unsigned; tools/rrnet-view-tests.sh signs it ad hoc
// before running). Run: tools/rrnet-view-tests.sh
import PackageDescription

let package = Package(
    name: "RRNetViewTests",
    platforms: [.macOS(.v14), .iOS(.v17)],
    dependencies: [.package(path: "../RRNet")],
    targets: [
        .testTarget(
            name: "RRNetViewTests",
            dependencies: [.product(name: "RRNet", package: "RRNet")],
            // The test bundle loads DittoSwift.framework from the products folder it sits in.
            linkerSettings: [.unsafeFlags(["-Xlinker", "-rpath", "-Xlinker", "@loader_path/../../.."])]
        ),
    ],
    swiftLanguageModes: [.v5]
)
