// swift-tools-version:6.0
// RRProto: Swift code for the Rune Raid stream messages, generated at build time from
// proto/runeraid/v1/messages.proto (the one source of truth; Sources/RRProto/runeraid/v1/
// holds a symlink to it). Never hand-write byte formats, never edit the generated code.
//
// swift-protobuf's build plugin compiles protoc from source, so nothing needs installing.
// xcodebuild needs -skipPackagePluginValidation; Xcode asks once to trust the plugin.
import PackageDescription

let package = Package(
    name: "RRProto",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "RRProto", targets: ["RRProto"]),
    ],
    dependencies: [
        .package(url: "https://github.com/apple/swift-protobuf.git", exact: "1.41.0"),
    ],
    targets: [
        .target(
            name: "RRProto",
            dependencies: [.product(name: "SwiftProtobuf", package: "swift-protobuf")],
            plugins: [.plugin(name: "SwiftProtobufPlugin", package: "swift-protobuf")]
        ),
        .testTarget(name: "RRProtoTests", dependencies: ["RRProto"]),
    ]
)
