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
        // LGPL, dynamically linked. Fetch it first with slate-apple/fetch-vlckit.sh
        .binaryTarget(
            name: "MobileVLCKit",
            path: "../Frameworks/MobileVLCKit.xcframework"
        ),
        .target(
            name: "SlateAppKit",
            dependencies: ["SlateCore", "MobileVLCKit"],
            resources: [
                .process("Resources"),
            ],
            linkerSettings: [
                .linkedLibrary("sqlite3"),
                .linkedLibrary("c++"),
                .linkedLibrary("xml2"),
                .linkedLibrary("z"),
                .linkedLibrary("bz2"),
                .linkedLibrary("iconv"),
            ]
        ),
        .testTarget(
            name: "SlateAppKitTests",
            dependencies: ["SlateAppKit"]
        ),
    ]
)
