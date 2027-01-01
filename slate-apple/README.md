# SLATE for iOS & iPadOS

Native SwiftUI companion app for iPhone and iPad (iOS 17+) backed by the shared `SlateCore` Kotlin Multiplatform module.

## 1. Build `SlateCore.xcframework`

`SlateAppKit` links against the debug XCFramework at `../slate-core/build/XCFrameworks/debug/SlateCore.xcframework` (declared in [`SlateAppKit/Package.swift`](SlateAppKit/Package.swift)).

From the repository root with JDK 17 and Xcode installed:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew --no-watch-fs :slate-core:assembleSlateCoreDebugXCFramework
```

You can also use the Gradle verification alias:

```bash
./gradlew --no-watch-fs :slate-core:smokeCheckXCFramework
```

## 2. Run in Xcode Simulator

Run `slate-apple/fetch-vlckit.sh` first (section 4).

1. Open `slate-apple/Slate.xcodeproj` in Xcode.
2. Select the `Slate` scheme and an iPhone or iPad Simulator (iOS 17+).
3. Press **Run** (`⌘R`).

### StoreKit 2 testing

The shared `Slate` scheme is preconfigured with [`Slate.storekit`](Slate.storekit), which defines:

- `fyi.getslate.premium.monthly` ($4.99/month)
- `fyi.getslate.premium.yearly` ($39.99/year, 14-day free trial)
- `fyi.getslate.premium.lifetime` ($79.99 one-time)

Purchases and restores work locally in the Simulator without an App Store Connect account. Inspect or reset transactions in Xcode under **Debug → StoreKit → Manage Transactions**.

### Run unit tests

```bash
cd slate-apple/SlateAppKit
xcodebuild \
  -scheme SlateAppKit \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  test
```

## 3. Install on a Real iPhone or iPad (Free Personal Team)

1. Connect your iPhone or iPad via USB (enable **Developer Mode** on the device under **Settings → Privacy & Security → Developer Mode** if prompted).
2. Open `slate-apple/Slate.xcodeproj` in Xcode.
3. Configure signing on **both** targets:
   - Select the **`Slate`** target → **Signing & Capabilities** → check **Automatically manage signing** → pick your **Personal Team** Apple ID.
   - Select the **`SlateWidgets`** target → **Signing & Capabilities** → check **Automatically manage signing** → pick the same **Personal Team** Apple ID.
4. If Xcode reports a bundle identifier conflict, change both identifiers to a unique prefix you own (for example, `com.yourname.slate.ios` and `com.yourname.slate.ios.widgets`). Keep the widget extension identifier prefixed with the app's identifier.
5. Select your connected device as the run destination and press **Run** (`⌘R`).
6. On first launch, trust the developer certificate on the device under **Settings → General → VPN & Device Management**.

> Free Personal Team provisioning profiles expire after 7 days; re-run from Xcode to refresh them.

## 4. VLCKit (MPEG-TS / MKV)

`SlateAppKit` uses AVPlayer by default and VLCKit for MKV, AVI, MPEG-TS, exotic audio and every Google Drive recording. `MobileVLCKit` (LGPL 2.1) is linked as a dynamic framework and is not in git. Fetch it once per checkout, before opening the project:

```bash
slate-apple/fetch-vlckit.sh
```

It downloads VideoLAN's release, verifies its checksum and unpacks it into `slate-apple/Frameworks/`.

## 5. Google Drive recordings

iPhone and iPad play, list and delete the recordings a TV saved to Google Drive. Drive surfaces are hidden unless the build has the OAuth client (the same "TVs and Limited Input devices" client as Android), set in `slate-apple/LocalSigning.xcconfig`:

```
SLATE_GOOGLE_CLIENT_ID = ...
SLATE_GOOGLE_CLIENT_SECRET = ...
```

AVPlayer can't play MPEG-TS over HTTP with a header, so VLCKit plays from a loopback proxy ([`DriveProxy.swift`](SlateAppKit/Sources/SlateAppKit/Drive/DriveProxy.swift)) that adds the `Authorization` header and passes range requests through. Debug builds accept `SLATE_DRIVE_BASE_URL` in the environment to test against a local stand-in for Google.
