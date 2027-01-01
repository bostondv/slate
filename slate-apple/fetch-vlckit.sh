#!/bin/sh
# Downloads VideoLAN's MobileVLCKit (LGPL 2.1, dynamic framework) into slate-apple/Frameworks, which git ignores.
# Version and checksum are the ones in the CocoaPods spec for MobileVLCKit.
set -eu
VERSION=3.7.5-a213fd11-6de05adc
SHA256=a76f7a6cfcde4209b56f943e6e18400659d8a7a93ff482f8b1d059468d11e6be
dest="$(cd "$(dirname "$0")" && pwd)/Frameworks"
[ -d "$dest/MobileVLCKit.xcframework" ] && [ "$(cat "$dest/.version" 2>/dev/null)" = "$VERSION" ] && exit 0
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
curl -fL --retry 3 -o "$work/vlckit.tar.xz" "https://download.videolan.org/pub/cocoapods/prod/MobileVLCKit-$VERSION.tar.xz"
echo "$SHA256  $work/vlckit.tar.xz" | shasum -a 256 -c -
mkdir "$work/out"
tar -xJf "$work/vlckit.tar.xz" -C "$work/out"
found="$(find "$work/out" -type d -name MobileVLCKit.xcframework | head -1)"
mkdir -p "$dest"
rm -rf "$dest/MobileVLCKit.xcframework"
mv "$found" "$dest/"
cp "$(dirname "$found")/COPYING.txt" "$dest/MobileVLCKit-COPYING.txt" 2>/dev/null || true
echo "$VERSION" > "$dest/.version"
