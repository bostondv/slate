# Library

## What exists
- **`Saved` tab:** shelves with counts — continue watching, coming up, reminded, saved and favorite channels, all scoped to the active profile. Empty shows one left-aligned message. Saved items do not look like downloads.
- **`Offline` tab:** active recordings and download queue (`Downloading` with progress bars and status), then finished downloads and recordings (`Ready to watch` with count, space used and free). The count and size in `Ready to watch` cover only what is on that shelf, never an unfinished download. Clicking a download or recording opens its actions (Play/Resume/Watch from start, Pause/Resume/Retry/Cancel/Stop, Delete with confirmation); closing them, by a choice or Back, returns focus to the same row or poster. When empty and Google Drive is configured but not connected (or needs reconnect) on a Premium plan, the secondary action offers `Connect Google Drive` / `Reconnect Google Drive`. In builds without saving support, Library shows only the `Saved` shelves with no tabs.
- **Google Drive recordings (TV, phone, tablet):** TV shows `Recording` while capturing, then `Uploading to Drive N%` in the queue (headed `In progress`), then lists finished Drive recordings in `Ready to watch` with a `DRIVE` badge (merged with local recordings without duplicating ones this device recorded). `Library > Offline` refreshes the account's Drive recordings on open; Drive is the source of truth (no recording rows are synced). Phones and tablets still list, play, and delete Drive recordings even though they cannot record. Visibility matches local recordings (Kids profiles see only recordings tagged with their profile). Clear states are shown for offline (with Retry), disconnected / needs reconnect (with Connect / Reconnect), and local Drive rows whose file was removed in Drive (`MISSING` badge, Play disabled, Delete removes the local row). `Delete` confirms first and permanently deletes the Drive file on every device.
- **`Scheduled` tab:** upcoming and recurring recordings with cancel confirmation. Free users with no saved recordings or downloads see the calm preview; lapsed Premium users keep playing existing files with a `Get Premium` bar.
- **`Coming up`:** series saved, or watched in the last six months, whose next episode airs within 45 days, or whose new season starts within a year, soonest first (`S23 E7` or `Season 4` over `January 7`). OK opens the show. Hidden when empty.
- **`Reminded movies` / `Reminded series`:** titles with a reminder, ahead of `Saved`: `Now available`, `Season N is out`, `S2 E5 is out`, `Not added yet` or the date, each with a `Reminded` badge. They stay past the release date until watched or started, dismissed (hold OK, `Dismiss reminder`) or toggled off. Separate from `Saved`. Never shown to Kids.
- **iPhone and iPad app (`slate-apple`):** `Offline` also lists Google Drive recordings under `Recordings`, each with a `DRIVE` tag, play and delete (delete confirms and removes the file from Drive). Same Kids rule as Android. Refreshes on open; offline, reconnect and failed-delete notices sit above the list. Builds without an OAuth client show none of this.

## Phone and tablet
- `Saved` and `Offline` only (`ui/touch/TouchLibrary*.kt`); phones and tablets don't record. Recordings made on one in the 1.1.0 betas stay in `Offline`, where they play and delete; with none, nothing there mentions recording. Schedules from those betas are cancelled, with their alarms, at the first start. A tablet with room shows the queue and `Ready to watch` side by side; a series' saved episodes fold into one row that opens on tap.
- A row's button does the usual thing (play, pause, resume, retry); tap or hold the rest of the row for its sheet. Delete, and cancelling a partly saved download, ask first.
- The download notification has `Pause all` and `Cancel`; the recording one (TV) has `Stop recording` (`Stop all` for several).
- Notification permission is asked once, when something first saves (Android 13+).
- `SCHEDULE_EXACT_ALARM` is never asked for on a phone or tablet. On TV it is off by default on Android 14+; without it: the alarm is inexact, so Slate must be open at the start time; opening it during the show starts it, and a start Android refused posts a `Missed recordings` notification.

## Entry points
- Sidebar → `Library`.
- Cold start with no network (when saving or recording is enabled) lands straight on `Library > Offline` with no spinner, sign-in, or setup screen blocking it.
- A network the app is only blocked from for a moment (seen at process start) is not offline: with working Wi-Fi it opens on `Home` and downloads run.
- `Open downloads` on any offline empty state (`Home`, `Live TV`, `Movies`, `Series`, `Detail`).

## D-pad & runtime checks
- **Favorite channels:** follow the order set in Live TV → Favorites; channel up/down from one steps through the favorites in that order.
- **Profile isolation:** Switching between Adult and Kids profiles isolates `Continue Watching`, `Saved`, and `Channels` completely. Watch history is on the `History` tab of `Movies` and `Series` (movies-series-vod.md), not in Library.
- **Whose downloads and recordings:** each download, recording and schedule keeps the profile that started it (a scheduled recording takes its schedule's). A Kids profile has only its own, everywhere: `Offline`, `Scheduled`, marks and actions on cards and title pages, the guide, Settings sizes and `Delete all downloads`, and playback. Ones saved before this was recorded, or by another profile, are hidden from it. Other profiles see and manage everything, including a deleted profile's. A Kids profile downloading a title someone else has gets its own second copy, so `Offline` can list a title twice for adults; watching never moves or auto-deletes a copy across that line. The queue, recorder, connection limits and cleanup still cover every file. Switching profile updates the screen at once.
- **What a Kids profile isn't told:** a transfer or recording it doesn't own shows in the notification as `Downloading` / `Recording` with no title or buttons; `Pause all` pauses only what it sees. Tuning while such a recording holds the last connection shows a banner instead of the conflict panel.
- **Direct `Continue Watching` resume:** Clicking a `Continue Watching` item resumes playback immediately at the saved timestamp; exiting playback updates progress and returns focus to that card (the first card if the title finished). Holding OK opens the card menu (see home-rail.md).
- **Removed from Continue Watching:** it leaves `Continue Watching` here and on Home but stays in the `History` tab of Movies or Series, its page still offers `Resume`, and watching it again brings it back.
- **Round-trip persistence:**
  - Watching a VOD title past the resume threshold adds it to `Continue Watching` (and to `History` under Movies or Series).
  - Saving a title on Detail adds it to `Saved`; unsaving removes it cleanly without losing focus.
  - Favoriting a Live TV channel adds it to `Channels`, and clicking it launches live playback.
  - All library state survives a cold app restart.
- **Reminders:** set one from `Coming soon`, open Library, turn it off from its page: the shelf updates on return without losing focus. It survives a cold restart.
- **Navigation & empty states:** `DPAD_LEFT` from column 0 opens the sidebar rail; an empty Library still reaches the rail.

## What usually lies
- An empty Library can leave zero focusable elements if focus doesn't fall back to the rail.
- Removing the currently focused item (unsaving or unfavoriting) can drop focus unless focus transfers to a neighboring card.
