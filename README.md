# SLATE — Discovery-First Google TV Media Player (Phase 1 POC)

Native Kotlin + Jetpack Compose for TV + Media3 (with Jellyfin FFmpeg audio decoding) + Room SQLite WAL/FTS4 BYOP media player for Xtream Codes playlists.

## Quick Sideload to Google TV

1. On Google TV: **Settings → System → About → Android TV OS Build** (click 7× to enable Developer Options) → **Settings → System → Developer Options → USB / Wireless Debugging**.
2. Connect & install the prebuilt debug APK from your Mac:

```bash
adb connect <GOOGLE_TV_IP>:5555
adb install -r ~/Dev/slate/app/build/outputs/apk/debug/app-debug.apk
```

3. Launch **SLATE** from the Google TV Apps row. On first launch:
   - Scan the **local Wi-Fi QR code** (`http://<tv-ip>:8765/setup`) from your phone to paste Xtream credentials, **or**
   - In local `.env` debug builds, click **Load Dev Playlist** directly on screen.

## Local Build & Tests

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home

# Rebuild daily TMDB seed catalog (reads TMDB_API_KEY from .env)
python3 -m unittest discover -s snapshot-builder -p "test_*.py" -v
python3 snapshot-builder/build_snapshot.py --mode quick --out snapshot-builder/out/catalog.json.gz --copy-android-seed

# Run Kotlin unit tests & assemble debug APK
./gradlew testDebugUnitTest assembleDebug
```

## Architecture & Docs

* Product truth: [PRODUCT.md](PRODUCT.md)
* Visual design system: [DESIGN.md](DESIGN.md)
* Daily TMDB snapshot workflow: [.github/workflows/build-tmdb-snapshot.yml](.github/workflows/build-tmdb-snapshot.yml)
