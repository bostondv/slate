// swift-tools-version: 5.10
import PackageDescription

let package = Package(
    name: "SlateAppKit",
    platforms: [
        .iOS(.v17),
    ],
    products: [
        .library(
            name: "SlateAppKit",
            targets: ["SlateAppKit"]
        ),
    ],
    targets: [
        .binaryTarget(
            name: "SlateCore",
            path: "../../slate-core/build/XCFrameworks/debug/SlateCore.xcframework"
        ),
        .target(
            name: "SlateAppKit",
            dependencies: ["SlateCore"],
            resources: [
                .process("Resources"),
            ],
            linkerSettings: [
                .linkedLibrary("sqlite3"),
                .linkedLibrary("c++"),
            ]
        ),
        .testTarget(
            name: "SlateAppKitTests",
            dependencies: ["SlateAppKit"]
        ),
    ]
)
