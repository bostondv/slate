# Video Player

## What exists
- Fullscreen playback for Movies, Series, Live TV and Google Drive recordings on Media3 (with FFmpeg audio decode), with LibVLC fallback and a `VLC` label while it is in use. Drive recordings stream `files/{id}?alt=media` with an `Authorization` header, HTTP range requests and seeking, refreshing the token once on 401; they never use an IPTV connection or count against single-connection conflicts. 401 shows `Reconnect Google Drive to play this recording.` and 404/410 shows `This recording was removed from Google Drive.`
- **Player line:** title and timeline (live: previous, current and next show). Under it a controls row: `Start over`, `-10s`, `Play`/`Pause`, `+10s`, previous/next episode and `Episodes` for movies and series; `Guide`, `Channels`, last channel, favorite, record (with a small lock without Premium; it opens the Premium page) and `Start over` for live (replays with catch-up, otherwise plays the on-demand match from the start); `Subtitles`, `Audio` and `Settings` on the right. Buttons that would do nothing are left out.
- **Panels:** each button on the right opens only its own columns. `Subtitles`: off, the video's own tracks and languages, then the versions found for the chosen language, size, style and timing. `Audio`: tracks. `Settings`: source (with engine switch), speed, picture size and sleep timer. A column the current engine or stream cannot honour is hidden. Speed, picture size and sleep timer reset with each playback session; subtitle size and style are saved settings (also in Settings → Subtitles and audio). The standard player changes at once; VLC applies them from the next video and the panel says so.
- **Online subtitles:** opening `Subtitles` searches by itself, once per video, via Slate's cached SubDL proxy (no account needed) and lists the results by language with a SubDL credit. `Search again` shows only after an error.
- **Still watching?** (Settings → Playback, on by default): after 3 episodes have started by themselves with nothing pressed, the 4th is not opened and the question shows; live TV and catch-up ask after 4 hours without a press. `Keep watching` has focus; `Stop` and `BACK` close the player. Live keeps playing behind it for 2 minutes, then the stream is released, the screen may sleep and the question stays; `Keep watching` reopens it. Never asked for movies or while paused.
- **Match frame rate** (Settings → Playback, off by default, this TV only; the row is hidden when the display has one refresh rate): after a video has played 3 seconds, the window asks for a mode of the same resolution at a multiple of its frame rate, once per video; leaving the player gives the old mode back.
- **Rows and overlays:** episode row by season, channel row by group, the guide over live playback, `Up Next` countdown, error card, and a large pause icon while paused.
- **Buffering:** the animated Slate mark (the same one as while a trailer loads) sits in the middle of the picture with no text, except under the guide. With a status line at the top (such as `Reconnecting`), a small mark sits in that chip instead. With animations off the mark is still.
- **Interruptions:** Home or an app switch saves progress and releases the stream; movies and episodes return paused at the same place, live and catch-up reopen once. Dialogs and the voice panel do not release. A live stream that ends cleanly reconnects a few times, then shows the error card.
- **iPhone and iPad app (`slate-apple`):** Drive recordings always play on VLCKit through the loopback `DriveProxy`, with no switch to AVPlayer, no resume position and no subtitle search.

## Entry points
- VOD: Hero `Play`, `Continue Watching` (direct resume), Detail `Play`/`Resume`/Source pick, Episode card, or Live TV detail `Start from Beginning in VOD`.
- Live TV: `On TV Right Now`, `Live TV` `Watch Fullscreen`, `Guide` cell (past cells replay where the channel has catch-up), Search, or `Library → Channels`.

## D-pad & runtime checks
- **Real playback & one connection:** advancing frames, audio and timecode on Movie, Series (next episode) and Live TV; every channel change, source switch and engine switch closes the previous stream first.
- **Movie/series keys:** from a clean screen `LEFT`/`RIGHT` skip 10 seconds (held goes further), `OK` pauses and shows the line, `DOWN` opens controls. On the line `LEFT`/`RIGHT` move by a minute.
- **Live keys:** `LEFT` opens the channel row, `RIGHT` the guide, `UP`/`DOWN` and `Ch+`/`Ch-` change channel. On the line `LEFT`/`RIGHT` move between previous, current and next show.
- **Skip intro (episodes):** when a recap or intro starts, a `Skip recap`/`Skip intro` chip shows bottom right for 10 seconds; `OK` jumps to its end, other keys work as usual. No chip for unknown episodes, when offline, or when turned off in Settings → Playback.
- **Number keys (live):** digits show top right with the channel name, then open it after 1.5 seconds; `BACK` cancels; an unknown number says `No such channel` and stays put. The remote's last-channel key goes back.
- **Panel columns:** `LEFT`/`RIGHT` move between the columns of the open panel, all of which fit on screen; a list scrolls only when the next row isn't in view, up as smoothly as down.
- **`BACK`:** closes one level and returns to the control that opened it; from a clean screen it dismisses `Up Next`, then exits.
- **Background:** press Home mid-playback, confirm in logcat that the player released, then return and check position and paused state.
- **Errors:** unreachable streams show the error card with working retry, engine switch and exit, and no focus trap.
- **Still watching (debug build):** shorten the limits first, then open the player: `am broadcast -a com.slate.tv.STILL_WATCHING -n com.slate.tv/.debug.StillWatchingHookReceiver --ei episodes 1 --el live_ms 20000 --el answer_ms 15000`. Run the mock with `--max-connections 1 --log` and confirm a `close` once the wait ends, and no `open` for the next episode while the series question waits.
- **Kids:** channels and titles reachable from the channel row, guide and episode row follow the profile's limits.

## What usually lies
- A download holds a source connection too: playback from that source cuts it off before connecting when no slot is free, and it resumes once playback closes. With a free slot (an account allowing 2+) it keeps going.
- Controls that appear or vanish as tracks and programme data load can leave focus dead; check the focused node after async changes and after closing an overlay.
- Single-connection providers stall if the previous player is not fully released before the next opens; check logcat on zaps, engine switches and returns from Home.
- The emulator has one display mode, so real refresh rate switching and the Match frame rate row can't be seen there; it needs a TV.
- Subtitle timing changed while paused shows on screen only once playback resumes.

## Phones and tablets
- **What exists:** The picture above (phone upright, tablet upright) or beside (tablet on its side) what is on, its actions and the channel or episode list; or full screen with a top bar, transport, timeline and buttons. No record button. Padlock in full screen; picture-in-picture on leaving while playing.
- **Entry points:** A phone follows rotation and the full screen button; a tablet uses the button, with films and episodes opening full screen.
- **Runtime checks:** Tap shows and hides the controls; double tap at either side skips 10 s. Dragging the picture sideways seeks films, episodes and catch-up (applied on lifting; the whole width is 2 minutes); up or down sets brightness on the left half (this window only, restored on leaving) and volume on the right, each with its value shown. Locked, touches and Back only show the padlock; holding it unlocks; a failure or "Still watching?" unlocks by itself. Turning, splitting and shrinking to the small window never restart the stream. Changing channel from the small window (media keys) leaves one provider connection. Closing the small window saves the place and closes the player; where the window is refused, leaving releases the connection.
