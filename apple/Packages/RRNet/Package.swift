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
        // Keep equal to apple/project.yml, the Xcode project and monogame/tools/build.py (Ditto 5.4.0-preview.1).
        // Android (gradle/libs.versions.toml) uses the same release.
        .package(url: "https://github.com/getditto/DittoSwiftPackage", exact: "5.4.0-preview.1"),
        // Stream messages generated from proto/runeraid/v1/messages.proto.
        .package(path: "../RRProto"),
    ],
    targets: [
        .target(
            name: "RRNet",
            dependencies: [
                "RRFormat",
                "RRRules",
                .product(name: "DittoSwift", package: "DittoSwiftPackage"),
                .product(name: "RRProto", package: "RRProto"),
            ],
            // Generated art (art/portraits, art/monsters, art/backgrounds, art/cards, art/ui, art/icons, art/fonts) and animated monsters
            // (Animations: art/hidden_boss_adam), copied in by tools/art/install_art.py; the approved sounds (Sound: <cue>.m4a / .caf),
            // copied in by tools/audio/install_audio.py.
            resources: [.copy("Resources/balance.json"), .copy("Resources/Portraits"), .copy("Resources/Monsters"), .copy("Resources/Cards"), .copy("Resources/Animations"), .copy("Resources/Backgrounds"), .copy("Resources/UI"), .copy("Resources/Icons"), .copy("Resources/Fonts"), .copy("Resources/Branding"), .copy("Resources/Sound")]
        ),
        // Pure helpers with no Ditto dependency (NumberText, FeedbackLine, FightScreen…), so they can be unit tested on the Mac.
        // RRProto (no Ditto) for the tournament match engine's core, `TourneyMatchCore`, which speaks the stream messages.
        // Task 8: the duel's hit effects, the shared C++17 module cpp/fx (also built by the Cocos player), through its C header
        // only (include/rrfx.h; the C++ headers under rrfx/ stay private). Sources/RRFx is a directory symlink to
        // ../../../../cpp/fx, as RRProto's .proto is a symlink. The C bridge, not Swift's C++ interop: interop would spread to
        // every importer of RRFormat and RRNet (DittoSwift, both apps). `FxEngine` in RRFormat wraps it.
        .target(name: "RRFx", exclude: ["tests", "CMakeLists.txt"], cxxSettings: [.headerSearchPath(".")]),
        // The sound rules, the shared C++17 module cpp/sfx (cue catalog, effect and Raid mapping, music, voice limiter, gain),
        // the same way: Sources/RRSfx is a directory symlink to ../../../../cpp/sfx, only include/rrsfx.h is public.
        .target(name: "RRSfx", exclude: ["jni", "tests", "CMakeLists.txt"], cxxSettings: [.headerSearchPath(".")]),
        .target(name: "RRClaims"),
        .target(name: "RRRules", dependencies: ["RRClaims"], exclude: ["jni", "tests", "CMakeLists.txt", "third_party", "src/catalog/LetterDigitRanges.inc"], sources: ["src"]),
        .target(name: "RRFormat", dependencies: ["RRFx", "RRSfx", "RRClaims", "RRRules", .product(name: "RRProto", package: "RRProto")]),
        // `swift test --package-path apple/Packages/RRNet --filter RRFormatTests`
        .testTarget(name: "RRFormatTests", dependencies: ["RRFormat", "RRFx", "RRSfx", .product(name: "RRProto", package: "RRProto")]),
    ],
    swiftLanguageModes: [.v5],
    cxxLanguageStandard: .cxx17
)
