---
name: verify
description: Verifies SLATE Android TV changes end-to-end using build/lint gates, Compose invariant tests, Android CLI (`android layout`, `android screen`, `android preview render`), and scoped behavior-level feature maps before claiming work is done. Use after UI, focus, player, sync, or navigation changes, or for regression sweeps.
---

# Verify SLATE

Prove changes on the affected boundary before claiming done. Scope verification to the feature files matching your diff instead of ad-hoc clicking.

## 1. Match change to feature map

Read [references/features/README.md](references/features/README.md) and open only the feature file(s) touched by your change. For a broad regression sweep, follow the README sweep order top to bottom.

## 2. Static & unit gates (always run first)

While iterating, run only the tests for what you changed (`heavy ./gradlew --no-watch-fs :app:testDebugUnitTest --tests '*Name*'`). On the final code:

```bash
tools/check.py    # the required checks; skips if these exact inputs already passed
```

- Fix every `slateLint` violation (focus layout shift, raw colors, shadows, `GlobalScope`) and unit/Compose invariant test failure before touching a device.
- For Compose stability/recomposition work, inspect Compose Compiler metrics reports; never treat emulator frame timing as performance proof.

Then run the end-to-end flows your change affects, on the emulator ([tools/e2e](../../../tools/e2e/README.md)):

```bash
tools/e2e/run.py        # picks flows from the diff against main; shared changes run all
```

Look through the screenshots it saves after a UI change. Update the matching flow when intended behaviour changes. A flow covers its main journey only, so still walk the feature file for what it doesn't check.

## 3. Target & safety rules

- **Default device:** `ANDROID_SERIAL=emulator-5554` (`slate_google_tv` AVD).
- **Phone and tablet:** their own AVDs (`emulator-5560`, `emulator-5562`), never the TV one. Check portrait, landscape and each form factor the change touches. Apple: `tools/emu up phone --ios` or `tablet --ios` (TV needs the tvOS runtime).
- **Physical TVs:** NEVER install on, wake, or send input to a physical TV (any adb serial that isn't `emulator-…`) unless the user explicitly asks.
- **Boot only what you need, when you need it:**
  ```bash
  tools/emu up tv        # or phone, tablet; prints the serial once booted
  tools/emu status
  ```
  They run headless on the host GPU, without snapshots.
- **Install fresh build:** `./gradlew --no-watch-fs assembleRelease` (or `assembleDebug` for inner-loop) then `ANDROID_SERIAL=emulator-5554 adb install -r <apk>` and `am start -W -n com.slate.tv/.MainActivity`.

## 4. Drive & inspect (Android CLI + ADB)

Prefer structured inspection over blind clicking:

1. **Inspect focus & bounds (fast, text-based):**
   ```bash
   android layout --device emulator-5554 --pretty
   ```
2. **Drive with real TV remote keys (never rely on touch/tap for TV flows):**
   ```bash
   ANDROID_SERIAL=emulator-5554 adb shell input keyevent KEYCODE_DPAD_DOWN   # UP/DOWN/LEFT/RIGHT/CENTER/BACK/MEDIA_PLAY_PAUSE
   ```
3. **Capture pixels when layout tree isn't enough (clipping, scrims, posters, overlays):**
   ```bash
   android screen capture --device emulator-5554 --output /tmp/slate_check.png
   ```
   Read the PNG directly to verify zero clipping, crisp `#F4F2EC` focus ring, 0px layout shift on focus, and no overlap.
4. **Component-level visual iteration:** For `@Preview` components, use the Compose Preview sidecar (`android preview render`) before booting the emulator.
5. **Logcat sweep (required before passing):**
   ```bash
   ANDROID_SERIAL=emulator-5554 adb logcat -d | grep -E "FATAL EXCEPTION|ANR in|AndroidRuntime|SQLiteException" | tail -n 30
   ```

## 5. What usually lies (never treat as proof)

- **Emulator frame times:** Emulator rendering says nothing about TV hardware. It proves layout, focus, and behavior — NEVER 60fps. Measure real FPS/jank only via Macrobenchmark on physical TV hardware when explicitly approved.
- **Silent focus loss:** A screen can look fine in a screenshot while no element is focused or focus is trapped behind a modal scrim. Always confirm focused node bounds via `android layout` AND send a follow-up D-pad key to prove focus moves.
- **Touch taps hiding D-pad traps:** Never use `input tap` to bypass a text field, modal, or drawer; TV users only have a remote.
- **Exit 0 with empty output:** Confirm the target screen actually rendered the expected state, not just that `adb` exited 0.

## 6. Clean up & keep the map current

- Shut down every emulator and simulator you started: `tools/emu down tv` (likewise `phone`, `tablet`, `--ios`). Leave one another session is using.
- Delete any temporary profiles, favorites, or search entries created during verification.
- Keep `references/features/` evergreen and behavior-level: update the matching file in the same commit whenever intended behavior, tabs, or focus rules change.

## 7. Required verification summary

Report per checked feature: **Target** (JVM / `emulator-5554` / TV), **Checks run** (exact commands + feature files), **Pass/Fail** with any evidence paths, and **Unverified gaps** (e.g. real-TV 60fps).
