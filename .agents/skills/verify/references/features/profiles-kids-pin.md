# Profiles, Kids Mode & PIN

## What exists
- Full-screen Netflix-style `ProfilesScreen` (`Who's watching?`) with adult initials, 6 Kids vector avatars, `+ Add Profile`, `Manage Profiles`, and `Close`.
- `Create Profile` modal: `Profile Name`, preset chips, `Kids` toggle + avatar picker, optional 4-digit PIN, `Create Profile` / `Cancel`.
- `Manage Profiles`: delete non-primary profiles and `Set PIN` / `Change PIN` / `Remove PIN` on Adult profiles.
- `PinDialog`: 4-digit keypad modal protecting Adult profile switches and Settings from Kids mode.

## Entry points
- Sidebar bottom `Profile` button.
- Sidebar `Settings` while in Kids mode (triggers `Parental PIN Required`).

## D-pad & runtime checks
- **`Create Profile` D-pad escape:** Type a name into `Profile Name`, dismiss IME (`BACK` if open), press `DPAD_DOWN` / `ENTER` → focus exits `BasicTextField` cleanly to preset chips (never trapped).
- **1080p Kids layout:** Toggle `Kids` on → avatar preview, character picker, and `Create Profile` / `Cancel` footer all fit 1080p with zero clipping.
- **PIN focus continuity & trap:** Setting 4th PIN digit in `Create Profile` returns focus to `Create Profile` (not dead remote). Switching from Kids → Adult via `Who's watching?` opens `Parental PIN Required` with focus strictly trapped on digit `1` (never leaks behind scrim).
- **Manage Profiles:** Adult profile exposes `Set PIN` / `Change PIN` / `Remove PIN`; `DPAD_UP` from `Done` moves cleanly up to profile actions; created/deleted toast never overlaps the bottom action bar.
- **Kids content security:** In Kids mode, adult queries (`"Deadpool"`, `"Horror"`) return `0 results`, `Browse All` hides adult categories, and `Live TV` shows Kids empty copy.

## What usually lies
- Two stacked modals (`ProfilesScreen` + `PinDialog`) fight over `Modifier.trapFocus()` unless only the topmost modal traps focus; always test PIN entry from `Who's watching?`, not just from `Settings`.
- Clean up any temporary test profiles before finishing.
