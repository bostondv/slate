# Multi-Surface Journeys

Run these end-to-end living-room journeys at the end of a broad regression sweep to catch cross-screen state, focus, and persistence issues that single-screen checks miss.

## 1. Resume & Continue Watching round-trip
1. Cold start → launch a VOD title from Home Hero or Detail → watch/seek forward → press `BACK` (hide OSD) → `BACK` (exit).
2. Return to `Home` (Hero and column 0 unclipped) → click the title in `Continue Watching` → confirm playback resumes directly at the saved timestamp.
3. Exit playback → verify updated progress in `Library → Continue Watching` survives a cold app restart.

## 2. Search → Detail → Related stack → Player → Back unwind
1. Sidebar → `Search` (`Voice` focused) → search a known series title in the active catalog → `DPAD_DOWN` onto filter chips → filter `Series` (count updates) → open Detail.
2. Open a `More Like This` related title → play an episode → press `BACK` × 2 (exit player) → `BACK` (pops related title back to the original Detail screen) → `BACK` (returns to Search).
3. Click `× Clear` → confirm focus remains inside Search; press `BACK` from top-level Search → confirms left sidebar rail opens onto `Search`.

## 3. Live TV → Favorite → Zap → Exit focus restoration
1. Sidebar → `Live TV` → `Guide` (`DPAD_LEFT` at leftmost boundary exits to sidebar rail; return to `Live TV`).
2. Switch to `All` → highlight a non-first channel row → `DPAD_RIGHT` (`Watch Fullscreen` / `Add to Favorites`) → `DPAD_LEFT` (returns to that exact row) → `DPAD_UP` from row 0 (lands on `All`).
3. Play a channel → zap with `DPAD_DOWN` → press `BACK` (hide OSD) → `BACK` (exit) → verify focus restores to the played channel row, and the favorited channel appears in `Library → Channels`.

## 4. Kids Mode isolation & PIN lock round-trip
1. Sidebar → `Profile` → `+ Add Profile` → create a temporary Kids profile with a 4-digit PIN (D-pad exits `Profile Name`, modal fits 1080p, PIN completion restores focus to `Create Profile`).
2. Switch to the Kids profile → verify Search returns `0 results` for mature titles in the Adult catalog, `Browse All` hides mature categories, `Movies`/`Series` totals reflect Kids allowlist counts, and `Live TV` shows only parent-allowed channels (`No Channels Yet` when none).
3. Open `Who's watching?` → select an Adult profile → enter a wrong PIN (inline error, focus stays on keypad) → enter the correct PIN → unlock and delete the temporary Kids profile in `Manage Profiles`.

## 5. Upgrade/reinstall & playlist persistence
1. Reinstall a fresh build over an existing configured install (`adb install -r`) → cold start.
2. Verify the app boots directly to `Home` (never onboarding QR), playlists remain configured in `Settings → Playlists`, and background refresh finishes with 0 database or runtime errors in logcat.
