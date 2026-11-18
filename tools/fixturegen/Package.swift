// swift-tools-version:6.0
// fixturegen: writes proto/fixtures/<Name>.bin + <Name>.expected.json for every stream
// message, using the generated Swift code in apple/Packages/RRProto. Swift and Kotlin
// tests decode these files, so both platforms are checked against the same bytes.
//
//   swift run --package-path tools/fixturegen fixturegen          # regenerate
//   swift run --package-path tools/fixturegen fixturegen --check  # fail if stale
import PackageDescription

let package = Package(
    name: "fixturegen",
    platforms: [.macOS(.v14)],
    dependencies: [.package(path: "../../apple/Packages/RRProto")],
    targets: [
        .executableTarget(name: "fixturegen", dependencies: [.product(name: "RRProto", package: "RRProto")]),
    ]
)
