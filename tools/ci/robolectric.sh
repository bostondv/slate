#!/bin/bash
# Puts the Android images Robolectric runs tests on (sdk 34 and 35) where it looks for them. Left to itself it
# downloads them from Maven Central mid-test with no retry, and one refusal fails every test that needs them.
# After a Robolectric or test sdk change, update the list: the names are the folders it makes under ~/.m2.
set -euo pipefail
DIR="$HOME/.m2/repository/org/robolectric/android-all-instrumented"
MIRRORS="https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2"

while read -r SUM FILE; do
  good() { [ -f "$DIR/$FILE" ] && [ "$(shasum -a 512 "$DIR/$FILE" | cut -d' ' -f1)" = "$SUM" ]; }
  mkdir -p "$(dirname "$DIR/$FILE")"
  for MIRROR in $MIRRORS; do
    good && break
    curl -sSfL --retry 3 --retry-delay 5 --retry-all-errors --max-time 300 -o "$DIR/$FILE" \
      "$MIRROR/org/robolectric/android-all-instrumented/$FILE" </dev/null || echo "$MIRROR refused $FILE" >&2
  done
  good || { echo "Could not get $FILE" >&2; exit 1; }
  printf %s "$SUM" > "$DIR/$FILE.sha512"
done <<'FILES'
fb97a3028bb1eb4c4b3d1ab9c23c8b6b245842139f76194afc16afe002a212c2f93baff400a83cb6f35e525d0753e5b13aeda172fbdf0f628b25d21aa4a065d6  14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.pom
7cdc0b1306e7865f1acd25a363073149654caee5b8e278c5ae37ff4724185724eff39f0b0111800b521e640bb28698d9d2e655134a801569a0f07470e7b5f455  14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar
2fd37e590a1cc4e661975041a53a307f27e01aa56a4f391325d6644a435d46ce194f1ee9f8acaf8dfd164f8a9fe9b86fe2a0045b515964a3e8d7f02042732c3c  15-robolectric-12650502-i7/android-all-instrumented-15-robolectric-12650502-i7.pom
87bdd0341838f5f630e1ff412ab29cb2f06e0f8cb7751f14679d11b4ee6084873001f8f6a8581ae6e139fa7c9a654b632412827430f984ebecc3c2588674f7e7  15-robolectric-12650502-i7/android-all-instrumented-15-robolectric-12650502-i7.jar
FILES
echo "Robolectric images ready"
