# Profiles, Kids Mode & PIN

## What exists
- Full-screen profile picker (`Who's watching?`) displaying adult initials, Kids illustrated avatars, `+ Add Profile`, `Manage Profiles`, and `Close`.
- **Create Profile modal:** `Profile Name` input, preset name chips, `Kids` toggle + avatar picker, optional 4-digit PIN setup, and `Create Profile` / `Cancel` actions.
- **Manage Profiles:** Delete non-primary profiles and `Set PIN` / `Change PIN` / `Remove PIN` for Adult profiles.
- **Parental PIN modal:** 4-digit keypad protecting PIN-locked profiles, exiting Kids mode to an Adult profile, and opening `Settings` from Kids mode.

## Entry points
- Sidebar bottom `Profile` button.
- `Settings → Backup → Open Profiles & Kids Mode`.
- Sidebar `Settings` while in Kids mode (when a guardian PIN is configured).

## D-pad & runtime checks
- **Text input D-pad escape:** In `Create Profile`, after typing a name (and dismissing IME if open), `DPAD_DOWN` and `ENTER` exit `Profile Name` cleanly to the next control — never trapping TV remotes without a `TAB` key.
- **1080p fit:** Toggling `Kids` on keeps the avatar preview, character picker, and `Create Profile` / `Cancel` footer fully visible and unclipped on 1080p.
- **PIN entry, retry, cancel & trapping:**
  - Completing a 4-digit PIN in `Create Profile` restores focus to `Create Profile` (never dead remote).
  - Triggering `Parental PIN Required` from `Who's watching?` (Kids → Adult) AND from `Settings` strictly traps focus on the keypad (never leaking behind the scrim).
  - Entering a wrong PIN displays a clear inline error and resets entry while keeping keypad focus active; pressing `BACK` cancels cleanly without unlocking.
- **Manage Profiles & banners:** Adult profiles expose PIN management; `DPAD_UP` from footer actions moves cleanly to the profile controls above; profile status toasts never overlap the bottom action bar.
- **Kids content security:** Kids profiles enforce age-appropriate filtering across Search, Movies, Series, and Streaming.
- **Kids Live TV allowlist:** Nothing is allowed by default. Only channels or whole playlist categories a parent allows appear or play (Guide, list tabs, Search, Home, Library, channel up/down). Allowed categories cover channels added by later syncs; adult categories are never listed.
- **Kids Live TV editor:** Opens from `Manage Profiles` → Kids tile `Live TV` (adult profile), or from the Kids profile's empty Live TV `Add Channels` action, behind the parent PIN. With no PIN set anywhere it cannot be opened from Kids mode. Category chips (`✓` when allowed) over the Guide; `Allow whole category` / `Remove category`; OK on a programme toggles its channel; `BACK` or `Done` closes. Focus stays trapped in the editor.

## What usually lies
- Stacked modals (`PinDialog` over `ProfilesScreen`) are a frequent source of background focus leaks — always test PIN entry when switching from Kids → Adult inside `Who's watching?`, not only from `Settings`.
- Clean up any temporary test profiles before finishing verification.
