# Video and audio playback

## Video playback

`ui/player/` owns video presentation and `Media3PlaybackEngine.kt` owns Media3 source preparation and decoder recovery. Keep decoder overrides local to a playback session. Unsupported video and missing rendered frames need a bounded software recovery attempt before existing server conversion modes are considered. Do not add a fixed bitrate cap to recovery.

Retain working hardware HDR. Recognized HDR must not enter a software renderer until tone mapping is implemented. Changes to the checked-in NextLib AAR or native source require `python third_party/media3-nextlib/verify.py`; the ordinary app build consumes the checked-in artifact.

Remote Media3 HTTP 401/403 failures trigger one automatic access re-negotiation, preserving position, play/pause intent, source, mode, quality, and audio selection. They must not trigger decoder retries or transcoding. Resumed playback progress or a successfully rendered paused frame permits another automatic access attempt for the same source; persistent rejection remains bounded. Local files and explicit Offline mode never enter this path.

`ui/PlaybackAccessRecovery.kt` owns the retry budget and renewal scheduling. Retry a failed renewal after 30 seconds, renew immediately when returning from the background, and discard renewal results after playback changes. Stable `lease-v1` renewal keeps the existing media URL; legacy ticket renewal replaces its access value while preserving playback intent.

Remote video preparation uses the negotiated MIME rather than treating a requested bitrate cap as a transport. Compatible sources below a cap can still use direct play. When the response does not include a usable MIME, the resolved URL, legacy HLS modes and source container provide fallbacks. Downloaded video uses its verified asset MIME.

**Network-aware video start** is device-local and off by default. With Auto selected, Android samples the active validated network once at an eligible remote video start: below an estimated 4 Mbps it requests up to 480p; otherwise it requests up to 720p on metered networks or below an estimated 8 Mbps. Unknown estimates, fast unmetered networks, older servers, downloads, Offline mode and SyncPlay use their existing paths. Manual bitrate selections take priority. The server must acknowledge the same profile, source, and selected audio before the player uses it. If a requested profile is rejected or cannot start, the player offers Retry or **Use standard Auto once**. This is one startup decision, not adaptive bitrate switching or a guaranteed network data cap.

PiP, mini-player gestures, subtitle rendering, route changes, and session restoration have separate lifecycle owners. Read their implementation and focused tests before changing how they hand off or release playback.

An opted-in SyncPlay participant opens the player for each new room media generation, even while the host is waiting with playback paused. Timeline and presence updates for the same media do not interrupt the Android audio handoff or relaunch the player.

## SyncPlay with downloads

Android can use a verified download in a connected SyncPlay room when the server's
source ID and revision match. A mismatched or unverifiable download needs explicit
streaming consent. Its participant releases the readiness barrier while deciding.
A downloaded video pauses on connection loss and follows the latest room snapshot
on reconnect. Explicit Offline mode uses solo playback.

## Audio playback

`audio/AudioPlaybackService.kt` owns the full app queue and Android media session. ExoPlayer holds only the active negotiated stream. Keep queue snapshots metadata-only and never persist playback URLs.

- Selecting a different queue entry starts at zero; selecting the current entry resumes it.
- Full Now Playing owns previous/next, shuffle, and repeat actions. The compact mini-player remains focused on current playback.
- Queue and lyrics are inner pages of Now Playing. Lyrics load when the Lyrics page is visible, using saved or library lyrics first and NetEase when the server enables it. Lyrics highlighting uses the playback position anchor.
- Direct lossless FLAC uses the checked-in Media3 FLAC extension. Keep libFLAC preferred for music, and do not resolve FFmpeg/MPV collisions with `pickFirst` or by replacing MPV binaries.
- Album, artist, mini-player, and Now Playing color accents use `ArtworkPalette.kt`.
- **Music Data Saver** is device-local and off by default. It chooses the server’s audio Data Saver profile at the next remote track start on a metered or unknown Android connection. It does not change downloads, video, or a track already playing. A usable download resolves before any capability request. On older servers or tracks that cannot honor the profile, Now Playing offers Retry or an explicit one-track bypass; it never silently streams uncapped.

## Offline playback

Offline source resolution is part of playback correctness. When a verified local file is missing or corrupt, show a recoverable local error rather than silently starting a network stream. See [offline media](offline.md).

A Media3 engine owns one stable `PlayerView`. Repeated Compose updates must reuse it so the player stays attached to the displayed surface; surface lifecycle callbacks own watchdog readiness.

Media3 terminal HDR, access and track messages use the selected interface language. The debug panel retains technical failure categories and HTTP status where available.

The shared Media3 engine uses the same source-scoped decoder recovery for remote streams and downloaded files. Its media data source enforces Offline mode for HTTP reads, while local audio selection uses output-track ordinals. Configure the source context again when switching engines, and never advance a local failure into server conversion.

## Verification

Video startup overlaps the watch-history and playback-language preference reads. It still waits for both results and keeps their existing local and cached fallback behavior before loading the source.

For decoder changes, run the native artifact verifier and the focused player unit tests. The full offline change checks are listed in [offline media](offline.md). Physical-device performance and user-media acceptance require separate device validation; a successful build does not establish either.

For remote access recovery, run the `PlaybackAccessRecoveryTest` JVM and device suites plus `Media3RecoveryPolicyTest`. Device coverage must include an expired media read, paused playback, foreground lease rejection, and persistent rejection, using a local HTTP fixture without live account credentials.
