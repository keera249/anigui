# Ani-GUI Android (`v1.0.0`)

Native Android port of **Ani-GUI** built from scratch with **Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, OkHttp, and Coil**, connected to the existing Ani-GUI Cloudflare Workers + KV cloud sync backend.

## Features
- **Cloud Sync & Multi-User Profiles**: Exact schema v2 bidirectional sync with desktop Linux/Windows Ani-GUI (`https://ani-gui-sync.anisuda.workers.dev`), 4-digit PIN authentication, 8 built-in anime avatars + gallery upload, and Keera Admin panel.
- **Miruro & AniList Integration**: Search with live autocomplete, Discover (Latest Releases, Trending Worldwide, Top Rated + Show All), 6-hop chronological Franchise season/movie selector, 7-day Latest Episodes tracker, AniSkip v2, and AnimeSchedule countdown.
- **Built-in Arabic Subtitle Engine (ANI-SUB-AR)**: Native Stream Arabic → SubDL → SubSource → Parallel Google GTX Arabic Translator with Cue-Grid Auto-Sync, RTL marks, and an offline local `.srt/.vtt/.ass` translator.
- **Native Media3 ExoPlayer**: HLS + separate audio merging, custom `Referer`/`Origin` headers, live `NotoNaskhArabic` subtitle overlay with instant caption delay controls, floating Skip Intro/Recap/Outro & Next Ep buttons, hold-to-2× speed, double-tap seek, server/quality switcher, and exact resume sync.
- **Download Manager**: Pre-download quality & full episode size preview, up to 3 concurrent downloads, resumable MP4 & 10-worker parallel HLS segment downloads, pause/resume/retry/cancel, organized `<Anime>/<Season>/Episode NN` folders, companion Arabic subtitles, and offline playback.
- **Cinematic Dark Mode & Bilingual EN/AR RTL**: Instant English ↔ Arabic switching with full RTL layout mirroring.

## Build
```bash
gradle assembleRelease
```
Or download the latest signed APK from the **Releases** page.
