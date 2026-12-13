# SLATE — Discovery-First Google TV Media Player

Native Kotlin + Jetpack Compose for TV + Media3 (with Jellyfin FFmpeg audio decoding & LibVLC fallback) + Room SQLite WAL/FTS4 Bring-Your-Own-Playlist (BYOP) media player for Xtream Codes & M3U playlists.

## Test Devices & ADB Targets

| Device | ADB Serial / IP | OS | Connection | Role |
| :--- | :--- | :--- | :--- | :--- |
| **Google TV Streamer** | `192.0.2.32:5555` | Android 14 | Wi-Fi (Wireless Debugging) | Physical dogfood TV |
| **second TV Google TV** (`4K TV`) | `192.0.2.45:5555` | Android 12 | Ethernet (USB/Network ADB) | Physical dogfood TV |
| **Google TV Emulator** (`slate_google_tv`) | `emulator-5554` | Android 14 (ARM64) | Local Mac AVD | Automated & agent testing |

> **Safety rule:** Always target `ANDROID_SERIAL=emulator-5554` for automated tests and verification. Only install to the physical TVs (`192.0.2.32:5555` / `192.0.2.45:5555`) intentionally.

### Sideload & Launch Commands

```bash
# Connect to physical TVs (if not already connected)
adb connect 192.0.2.32:5555
adb connect 192.0.2.45:5555

# Install release APK on Google TV Streamer
adb -s 192.0.2.32:5555 install -r app/build/outputs/apk/release/app-release.apk

# Install release APK on second TV Google TV
adb -s 192.0.2.45:5555 install -r app/build/outputs/apk/release/app-release.apk

# Install & launch on local emulator
export ANDROID_SERIAL=emulator-5554
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell am start -W -f 0x10000000 -n com.slate.tv/.MainActivity
```

On first launch, scan the local Wi-Fi QR code (`http://<tv-ip>:8765/setup`) from your phone to enter Xtream Codes or M3U credentials (no developer mode required on stock Google TV).

## Local Build, Lint & Tests

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home

# Architecture & design-system lint + Kotlin unit tests + release APK
# (Always pass --no-watch-fs to avoid stale incremental builds)
./gradlew slateLint testDebugUnitTest assembleRelease --no-watch-fs

# Python TMDB snapshot builder tests & quick seed rebuild (reads TMDB_API_KEY from .env)
python3 -m unittest discover -s snapshot-builder -p "test_*.py" -v
python3 snapshot-builder/build_snapshot.py --mode quick --out snapshot-builder/out/catalog.json.gz --copy-android-seed
```

### Local `.env` Keys (Gitignored)

Gradle reads `../.env` and `.env` (local overrides parent) at build time:

- `TMDB_API_KEY` — TMDB metadata & daily snapshot builder
- `OPENSUBTITLES_API_KEY` — OpenSubtitles v1 subtitle search & download in the player
- `XTREME_HOST`, `XTREME_USER`, `XTREME_PASSWORD` — optional dev-only prefill (blanked in release builds)

## Architecture & Docs

* Engineering north star & quality bars: [ARCHITECTURE.md](ARCHITECTURE.md)
* Product truth: [PRODUCT.md](PRODUCT.md)
* Visual design system: [DESIGN.md](DESIGN.md)
* Agent & architecture rules: [AGENTS.md](AGENTS.md)
* Daily TMDB snapshot workflow: [.github/workflows/build-tmdb-snapshot.yml](.github/workflows/build-tmdb-snapshot.yml)
