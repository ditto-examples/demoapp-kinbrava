// swift-tools-version:6.0
// RRNet: Ditto setup, the StreamHub Data Streams wrapper, the tables document, and the
// Phase 3 host/player screens.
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
        // Stream messages generated from proto/runeraid/v1/messages.proto.
        .package(path: "../RRProto"),
    ],
    targets: [
        .target(
            name: "RRNet",
            dependencies: [
                "RRFormat",
                .product(name: "DittoSwift", package: "DittoSwiftPackage"),
                .product(name: "RRProto", package: "RRProto"),
            ],
            // Generated art (art/portraits, art/monsters, art/backgrounds, art/cards, art/ui, art/icons, art/fonts) and animated monsters
            // (Animations: art/hidden_boss_adam), copied in by tools/art/install_art.py.
            resources: [.copy("Resources/Portraits"), .copy("Resources/Monsters"), .copy("Resources/Cards"), .copy("Resources/Animations"), .copy("Resources/Backgrounds"), .copy("Resources/UI"), .copy("Resources/Icons"), .copy("Resources/Fonts"), .copy("Resources/Branding")]
        ),
        // Pure helpers with no Ditto dependency (NumberText, FeedbackLine, FightScreen…), so they can be unit tested on the Mac.
        // RRProto (no Ditto) for the tournament match engine's core, `TourneyMatchCore`, which speaks the stream messages.
        .target(name: "RRFormat", dependencies: [.product(name: "RRProto", package: "RRProto")]),
        // `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`
        .testTarget(name: "RRFormatTests", dependencies: ["RRFormat", .product(name: "RRProto", package: "RRProto")]),
    ],
    swiftLanguageModes: [.v5]
)
