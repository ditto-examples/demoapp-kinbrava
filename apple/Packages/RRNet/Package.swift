// swift-tools-version:6.0
// RRNet: Ditto setup and (from Phase 3) the StreamHub Data Streams wrapper.
// Shared by RuneRaidHost (iPad/Mac) and RuneRaidPlayer (iPhone).
import PackageDescription

let package = Package(
    name: "RRNet",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "RRNet", targets: ["RRNet"]),
    ],
    dependencies: [
        // Keep equal to apple/project.yml and gradle/libs.versions.toml (Ditto 5.2.0).
        .package(url: "https://github.com/getditto/DittoSwiftPackage", exact: "5.2.0"),
    ],
    targets: [
        .target(
            name: "RRNet",
            dependencies: [.product(name: "DittoSwift", package: "DittoSwiftPackage")]
        ),
    ],
    swiftLanguageModes: [.v5]
)
