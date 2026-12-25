#!/bin/bash
# sign.sh <apk>: signs a built APK with the release key and writes the files a release carries to dist/<version>/:
#   slate.apk     the same name every time, so .../releases/latest/download/slate.apk always works
#   SHA256SUMS    its checksum
#   latest.json   what getslate.fyi tells installed apps about the newest version
# Needs the release key in SLATE_SIGNING_DIR (default: .slate-signing beside the repo).
set -euo pipefail
cd "$(dirname "$0")/../.."
SIGNING=${SLATE_SIGNING_DIR:-$(cd .. && pwd)/.slate-signing}
[ -f "$SIGNING/release.properties" ] || { echo "No release key in $SIGNING" >&2; exit 1; }
SDK=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' local.properties)}
TOOLS=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
prop() { sed -n "s/^$1=//p" "$SIGNING/release.properties"; }

# A developer's own playlist login must never ship (debug builds carry it)
python3 -I - "$1" ../.env .env <<'PY'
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
    sys.exit("The APK contains " + ", ".join(sorted(found)) + " from .env")
PY

badging=$("$TOOLS/aapt2" dump badging "$1" | sed -n '1p')
VERSION=$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<<"$badging")
CODE=$(sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" <<<"$badging")
[ "$VERSION" = "$(tools/release/notes.sh)" ] || { echo "The APK is $VERSION, but CHANGELOG.md says $(tools/release/notes.sh)" >&2; exit 1; }

OUT=dist/$VERSION; mkdir -p "$OUT"
export STORE_PASS KEY_PASS; STORE_PASS=$(prop storePassword); KEY_PASS=$(prop keyPassword)
"$TOOLS/apksigner" sign --ks "$SIGNING/$(prop storeFile)" --ks-key-alias "$(prop keyAlias)" \
  --ks-pass env:STORE_PASS --key-pass env:KEY_PASS --out "$OUT/slate.apk" "$1"
rm -f "$OUT/slate.apk.idsig"
"$TOOLS/apksigner" verify --print-certs "$OUT/slate.apk" | grep -q "certificate DN: CN=Slate$" || { echo "Not signed with the release key" >&2; exit 1; }
printf '{"version_code":%s,"version_name":"%s","address":"getslate.fyi/download"}\n' "$CODE" "$VERSION" > "$OUT/latest.json"
(cd "$OUT" && shasum -a 256 slate.apk | tee SHA256SUMS)
