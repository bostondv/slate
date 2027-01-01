# Profiles, Kids Mode & PIN

## What exists
- Full-screen profile picker (`Who's watching?`) displaying adult initials, Kids illustrated avatars, `Add`, `Manage profiles`, and `Close`.
- **Colour and character:** every profile picks a colour, and a kids profile also one of twelve characters, when it is made and later in `Manage profiles`. The two are separate choices; both follow the profile to linked TVs and backups. A kids profile from before the choice keeps the character it had.
- **Create Profile modal:** opens on the preset names with the keyboard closed; `UP` goes to the `Name` field and opens it. `Name` input, preset name chips, `Kids` toggle, colour and character pickers, optional 4-digit PIN setup, and `Create Profile` / `Cancel` actions.
- **Manage profiles:** picking a profile opens a two-column editor: `Set a PIN` / `Change PIN` / `Remove PIN` (adults), `Live TV channels` (Kids), `Rename` (opens straight on the name with the keyboard; `Save` with nothing typed keeps the old name), `Delete profile` (not the first profile, confirm panel).
- **Parental PIN modal:** full-screen four dots over one row of digits (remote number keys work) protecting PIN-locked profiles, exiting Kids mode to an Adult profile, and opening `Settings` from Kids mode.

- **Start on a locked profile:** if Slate starts (after a restart or a full exit, not on return from the background) on a profile with a PIN, the PIN pad is the first thing shown and nothing behind it is drawn. `BACK` goes to `Who's watching?` with the profiles only (no `Add`, `Manage profiles` or `Close`), and `BACK` there leaves the app.
- **Forgot PIN?** under the pad (when the TV has a playlist) shows a code for a phone page that asks for a playlist's password (or M3U address) and a new PIN. That server run serves nothing else: no setup, backup or restore. Success returns to the pad with `PIN changed. Enter the new one.`; `BACK` returns to it unchanged. Five wrong passwords start the same growing wait as wrong PINs.
- After too many wrong PINs the pad says `Too many tries. Wait m:ss.` and ignores digits until it reaches zero.

- **Reset recommendations:** `Settings → Profiles and Kids` (phones and tablets: `Settings → Profiles`) has `Reset recommendations` for the active profile, behind a confirmation (`Reset` / `Keep`). History, saved titles and thumbs stay; what happened before the reset no longer shapes suggestions, so `Picks for You` goes until three new signals. On TV, focus returns to the row.
- **Kids and suggestions:** taste shelves score only Kids-allowed titles.

## Entry points
- Sidebar bottom `Profile` button.
- `Settings → Backup → Open Profiles & Kids Mode`.
- Sidebar `Settings` while in Kids mode (when a guardian PIN is configured).

## D-pad & runtime checks
- **Text input D-pad escape:** In `Create Profile`, after typing a name (and dismissing IME if open), `DPAD_DOWN` and `ENTER` exit `Profile Name` cleanly to the next control — never trapping TV remotes without a `TAB` key.
- **1080p fit:** Toggling `Kids` on keeps the avatar preview, character picker, and `Create Profile` / `Cancel` footer fully visible and unclipped on 1080p.
- **PIN entry, retry, cancel & trapping:**
  - Completing a 4-digit PIN in `Create Profile` restores focus to `Create Profile` (never dead remote).
  - Triggering the PIN screen (`Enter <name>'s PIN`) from `Who's watching?` (Kids → Adult) AND from `Settings` strictly traps focus on the keypad (never leaking behind the scrim).
  - Entering a wrong PIN displays a clear inline error and resets entry while keeping keypad focus active; pressing `BACK` cancels cleanly without unlocking.
- **Manage Profiles & banners:** Adult profiles expose PIN management; `DPAD_UP` from `Manage profiles` returns to the avatars; profile status toasts never overlap the bottom action bar.
- **Kids content security:** Kids profiles enforce age-appropriate filtering across Search, Movies and Series.
- **Kids Live TV allowlist:** Nothing is allowed by default. Only channels or whole playlist categories a parent allows appear or play (Guide, list tabs, Search, Home, Library, channel up/down). Allowed categories cover channels added by later syncs; adult categories are never listed.
- **Kids Live TV editor:** Opens from `Manage profiles` → Kids tile `Live TV` (adult profile), or from the Kids profile's empty Live TV `Add Channels` action, behind the parent PIN. With no PIN set anywhere it cannot be opened from Kids mode. Channel groups on the left with a check when the whole group is allowed; channels on the right with a check each; `Every channel in this group` toggles the group; `BACK` or `Done` closes. Focus stays trapped in the editor.

## What usually lies
- Stacked modals (`PinDialog` over `ProfilesScreen`) are a frequent source of background focus leaks — always test PIN entry when switching from Kids → Adult inside `Who's watching?`, not only from `Settings`.
- Clean up any temporary test profiles before finishing verification.
