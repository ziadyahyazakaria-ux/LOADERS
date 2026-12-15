# LOADERS Platform Compatibility & Verification Matrix

- **App version:** `1.0.0` (`versionCode = 1`)
- **Engine stack:** `youtubedl-android 0.18.1` + `yt-dlp` (runtime-updatable via SHA-256 verified official GitHub releases) + bundled `FFmpeg 0.18.1-ffmpeg` + `ffprobe` + `QuickJS 0.18.1-quickjs` + `yt-dlp-ejs`
- **Architecture principle:** No hardcoded domain allowlists. Any valid `http://` or `https://` URL is passed directly to `yt-dlp` to extract real metadata and formats, with explicit localized mapping for unsupported URLs, private/age-restricted/auth-required items, expired stream URLs, and missing video formats.

> **Verification Honesty Note:**
> Automated JVM/Robolectric tests verify URL extraction/validation, `FormatSelectionRules` (including muted single-stream and dual-track merge selection), error code mapping, `FfmpegMediaMerger` track inspection, update SHA-256 enforcement/rollback, and `PlatformLogoRepository` security rules. Live network extraction and playback against external platform servers require **manual real-device verification** (this build environment has no emulator/ADB hardware access).

---

## Priority Platforms Matrix (12 Platforms)

| # | Platform | Supported URL & Short-Link Forms | Automated JVM/Unit Status | Live Device Verification Status | Known Notes & Limitations |
|---|----------|----------------------------------|-----------------------------|----------------------------------|---------------------------|
| 1 | **TikTok** | `tiktok.com/@user/video/...`, `vm.tiktok.com/...`, `vt.tiktok.com/...` | Verified (URL + format rules + error map) | Pending real-device run | Private or region-locked posts return `PRIVATE_OR_RESTRICTED`. Watermark-free streams depend on live extractor response. |
| 2 | **Pinterest** | `pinterest.com/pin/...`, `pin.it/...` | Verified (URL + single-stream muted MP4 rule) | Pending real-device run | Image-only pins with no video track return `NO_SUITABLE_FORMAT`; silent video pins pass verification without requiring audio track. |
| 3 | **Instagram** | `instagram.com/reel/...`, `instagram.com/p/...`, `instagram.com/tv/...` | Verified (URL + muted reel fix + error map) | Pending real-device run | Public posts/reels only; stories/private accounts requiring login map to `PRIVATE_OR_RESTRICTED`. |
| 4 | **Facebook** | `facebook.com/.../videos/...`, `facebook.com/reel/...`, `fb.watch/...` | Verified (URL + HD/SD mux & merge rules) | Pending real-device run | HD feeds often split video + audio and require FFmpeg merge (`FfmpegMediaMerger`); private groups require login and are rejected cleanly. |
| 5 | **YouTube** | `youtube.com/watch?v=...`, `youtube.com/shorts/...`, `youtu.be/...` | Verified (URL + 1080p+audio merge + bot/age error map) | Pending real-device run | High-resolution formats (`1080p+`) merge via `FfmpegMediaMerger` with MKV fallback; JS challenges use bundled QuickJS/EJS + updatable `yt-dlp`. |
| 6 | **X (Twitter)** | `x.com/.../status/...`, `twitter.com/.../status/...`, `t.co/...` | Verified (URL + single/HLS stream rules) | Pending real-device run | Text-only/image-only posts map to `NO_SUITABLE_FORMAT`; protected/NSFW logged-in posts map cleanly without crashes. |
| 7 | **Reddit** | `reddit.com/r/.../comments/...`, `v.redd.it/...` | Verified (URL + separated video/audio merge rule) | Pending real-device run | `v.redd.it` commonly serves separate DASH video + audio tracks and silent GIF-style MP4s; fixed `FormatSelectionRules` handles both. |
| 8 | **Vimeo** | `vimeo.com/<id>`, `player.vimeo.com/video/...` | Verified (URL + container/preset rules) | Pending real-device run | Publicly shared clips extract directly; password-protected/private embeds map cleanly to restricted error. |
| 9 | **Twitch** | `twitch.tv/videos/...`, `clips.twitch.tv/...` | Verified (URL + format rules) | Pending real-device run | VODs and clips are supported; live streams with non-finite streams or subscriber-only VODs report appropriate failure states. |
| 10 | **Snapchat** | `snapchat.com/spotlight/...`, `t.snapchat.com/...` | Verified (URL + public Spotlight format rules) | Pending real-device run | Public Spotlight clips only; private snaps are inaccessible. |
| 11 | **Telegram** | `t.me/<channel>/<post_id>` | Verified (URL + MP4 extraction rules) | Pending real-device run | Public channel media posts work when web preview exposes video; private channels/invite-only groups cannot be accessed without auth. |
| 12 | **Dailymotion** | `dailymotion.com/video/...`, `dai.ly/...` | Verified (URL + HLS/MP4 rules) | Pending real-device run | Geo-blocked or private videos surface localized error details. |

---

## General Video Sites & Media URLs
- Any other valid `http://` or `https://` page or direct media link supported by `yt-dlp` (e.g., Archive.org, Wikimedia Commons, PeerTube, generic HTML5 video embeds) is forwarded cleanly without a hardcoded domain whitelist.
- Post-download output verification (`FfmpegMediaMerger.inspect` + `DownloadQueueManager`) confirms valid playable container headers and dimensions/duration while avoiding false failures on legitimate muted/silent clips (`FormatKind.VIDEO_WITH_AUDIO`).
