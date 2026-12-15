# Multi-Surface Journeys

Run these end-to-end living-room journeys at the end of a broad regression sweep to catch cross-screen state, focus, and persistence bugs that single-screen checks miss.

## 1. Resume & Continue Watching round-trip
1. Cold start → Home Hero or `Continue Watching` → open Detail (`<- Back` & hero title unclipped) → `Play`/`Resume`.
2. Seek forward `+10s`, press `BACK` once (hides OSD), press `BACK` again (exits to Detail), press `BACK` again (returns to Home with Hero/col 0 unclipped).
3. Open `Library → Continue Watching` → verify updated title/progress persists across app cold restart.

## 2. Search → Detail → Related stack → Player → Back unwind
1. Sidebar → `Search` (`Voice` focused) → query `"Bluey"` → `DPAD_DOWN` onto filter chips → filter `Series` (`1 result`) → open Detail.
2. Open a `More Like This` related title → play an episode → press `BACK` × 2 (exit player) → `BACK` (pops related title back to `Bluey`) → `BACK` (returns to Search).
3. Click `× Clear` → confirm focus stays inside Search (never jumps to sidebar rail).

## 3. Live TV → Favorite → Zap → Exit focus restoration
1. Sidebar → `Live TV` → `Guide` (`DPAD_LEFT` at col 0 exits to rail; return to `Live TV`).
2. Switch to `All` → highlight row 3 → `DPAD_RIGHT` (`Watch Fullscreen` / `Add to Favorites`) → `DPAD_LEFT` (returns to row 3) → `DPAD_UP` from row 0 (lands on `All`).
3. Play channel row 2 → zap with `DPAD_DOWN` → press `BACK` (hide OSD) → `BACK` (exit) → verify focus restores to played row, and favorited channel appears in `Library → Channels`.

## 4. Kids Mode isolation & PIN lock round-trip
1. Sidebar → `Profile` → `+ Add Profile` → create a temporary Kids profile with a 4-digit PIN (D-pad exits `Profile Name`, modal fits 1080p, PIN completion restores focus to `Create Profile`).
2. Switch to Kids profile → verify Search blocks `"Deadpool"`/`"Horror"` (`0 results`), `Browse All` hides adult chips, `Series` shows Kids allowlist total, and `Live TV` shows Kids hidden copy.
3. Open `Who's watching?` → select Adult profile → verify `Parental PIN Required` traps focus on digit `1` (no scrim leak) → unlock → delete temporary Kids profile in `Manage Profiles`.

## 5. Reinstall & playlist persistence
1. `adb install -r <apk>` over an existing configured install → cold start.
2. Verify app boots straight to `Home` (not `QrSetupOverlay`), playlists remain intact in `Settings → Playlists`, and background refresh completes with 0 errors in logcat.
