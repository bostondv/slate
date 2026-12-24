#!/bin/bash
# Builds the signed APKs into dist/<version>/:
#   slate-<version>.apk          for everyone; signed with the release key only
#   slate-<version>-bridge.apk   for TVs that still run a debug-signed Slate (Android 9+). It moves the
#                                install to the release key and keeps its data; later updates use the normal APK.
# Needs the release key in SLATE_SIGNING_DIR (default: .slate-signing beside the repo).
# The bridge is built only where the debug key and debug-to-release.lineage exist.
set -euo pipefail
cd "$(dirname "$0")/../.."
SIGNING=${SLATE_SIGNING_DIR:-$(cd .. && pwd)/.slate-signing}
SDK=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' local.properties)}
APKSIGNER=$(ls "$SDK"/build-tools/*/apksigner | sort -V | tail -1)
AAPT=$(dirname "$APKSIGNER")/aapt2
prop() { sed -n "s/^$1=//p" "$SIGNING/release.properties"; }
[ -f "$SIGNING/release.properties" ] || { echo "No release key in $SIGNING" >&2; exit 1; }

./gradlew --no-watch-fs :app:assembleRelease "$@"
BUILT=app/build/outputs/apk/release/app-release.apk
VERSION=$("$AAPT" dump badging "$BUILT" | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p")
OUT=dist/$VERSION; mkdir -p "$OUT"
APK=$OUT/slate-$VERSION.apk; cp "$BUILT" "$APK"
# A developer's own playlist login must never ship (debug builds carry it)
python3 -I - "$APK" ../.env .env <<'PY'
import os, re, sys, zipfile
login = []
for path in filter(os.path.isfile, sys.argv[2:]):
    for line in open(path, encoding="utf-8"):
        m = re.match(r"\s*(?:export\s+)?(XTREME_\w+)\s*=\s*(.*)", line)
        value = m[2].strip().strip("\"'") if m else ""
        if len(value) >= 4:
            login.append((m[1], value.encode()))
with zipfile.ZipFile(sys.argv[1]) as apk:
    found = {name for entry in apk.namelist() for name, value in login if value in apk.read(entry)}
if found:
    os.remove(sys.argv[1])
    sys.exit("The APK contains " + ", ".join(sorted(found)) + " from .env; deleted it")
PY
"$APKSIGNER" verify --print-certs "$APK" | grep -q "certificate DN: CN=Slate$" || { echo "Not signed with the release key" >&2; exit 1; }

if [ -f "$SIGNING/debug-to-release.lineage" ] && [ -f ~/.android/debug.keystore ]; then
  export DEBUG_PASS=android RELEASE_PASS; RELEASE_PASS=$(prop storePassword)
  # 28: without it the tool applies the new key only on Android 13 and later
  "$APKSIGNER" sign --out "$OUT/slate-$VERSION-bridge.apk" --lineage "$SIGNING/debug-to-release.lineage" --rotation-min-sdk-version 28 \
    --ks ~/.android/debug.keystore --ks-key-alias androiddebugkey --ks-pass env:DEBUG_PASS \
    --next-signer --ks "$SIGNING/$(prop storeFile)" --ks-key-alias "$(prop keyAlias)" --ks-pass env:RELEASE_PASS "$APK"
  "$APKSIGNER" verify --min-sdk-version 28 "$OUT/slate-$VERSION-bridge.apk"
  rm -f "$OUT"/*.idsig
fi
(cd "$OUT" && shasum -a 256 ./*.apk | tee SHA256SUMS)
