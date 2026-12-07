# E-MA (`ani-gui`) Project Map

> **Codebase Separation Rule:** Android (`android/`) and Desktop (`src/`, `mpv-config/`, `linux/`, `windows/`) are completely separate codebases. **Never scan, read, or edit one when working on the other** unless explicitly asked to touch both.

---

## 1. Android App (`android/`)
Kotlin + Jetpack Compose + Media3 ExoPlayer (`android/app/src/main/java/com/anigui/app/`).

- **Entry, Shell & Navigation**:
  - `android/app/src/main/java/com/anigui/app/MainActivity.kt` — Activity entry, fullscreen/PIP, back handling
  - `android/app/src/main/java/com/anigui/app/AniGuiApp.kt` — Application class & Coil/app init
  - `android/app/src/main/java/com/anigui/app/ui/MainAppShell.kt` — Floating pill nav bar & top-level screen routing
  - `android/app/src/main/AndroidManifest.xml` — Permissions, foreground service, 5 dynamic launcher icon aliases
- **Home / Latest Episodes**:
  - `android/app/src/main/java/com/anigui/app/ui/HomeScreen.kt` — Continue Watching, Trending/Latest Episodes, Movies/Series sections
- **Search & Discover**:
  - `android/app/src/main/java/com/anigui/app/ui/SearchDiscoverScreen.kt` — Anime/Movie/Series search & discovery UI
- **Details & Episode Picker**:
  - `android/app/src/main/java/com/anigui/app/ui/DetailsScreen.kt` — Media metadata, Watch Order/Related, episode list, server/quality & download triggers
- **Video Player**:
  - `android/app/src/main/java/com/anigui/app/player/ExoPlayerView.kt` — Media3 ExoPlayer surface, custom touch/seek controls, Skip Intro/Outro, subtitle overlay
  - `android/app/src/main/java/com/anigui/app/ui/SubtitleUi.kt` — Arabic subtitle picker, sync offset & styling controls
- **Offline Download & Muxing**:
  - `android/app/src/main/java/com/anigui/app/data/DownloadManager.kt` — Queue, pause/resume, HLS/MP4 downloading, local file index
  - `android/app/src/main/java/com/anigui/app/data/DownloadForegroundService.kt` — Background foreground service & progress notifications
  - `android/app/src/main/java/com/anigui/app/data/MediaMuxerHelper.kt` — Single-file media muxing (`MediaMuxer`/`MediaExtractor`; desktop uses FFmpeg)
  - `android/app/src/main/java/com/anigui/app/ui/DownloadsScreen.kt` — Offline downloads manager UI
- **API / Data Clients**:
  - `android/app/src/main/java/com/anigui/app/data/MiruroClient.kt` — Miruro anime search, episodes & HLS stream resolver
  - `android/app/src/main/java/com/anigui/app/data/CinemaClient.kt` — Movies/Series metadata (Cinemeta) & Vixsrc/Vidsrc streams
  - `android/app/src/main/java/com/anigui/app/data/ExternalApis.kt` — AniList GraphQL, AniSkip v2, AnimeSchedule APIs
  - `android/app/src/main/java/com/anigui/app/data/SubtitleEngine.kt` — Arabic subtitle search, SDH filtering & timing sync
  - `android/app/src/main/java/com/anigui/app/data/SyncBackend.kt` — Cloud profile sync client (talks to `server/cloudflare-worker.js`)
  - `android/app/src/main/java/com/anigui/app/data/HttpClient.kt` — Shared OkHttp client & headers
  - `android/app/src/main/java/com/anigui/app/data/AppUpdater.kt` — GitHub release update checker & APK installer
- **State / ViewModel & Persistence**:
  - `android/app/src/main/java/com/anigui/app/state/AppViewModel.kt` — Central app state, navigation, playback, library & sync orchestration
  - `android/app/src/main/java/com/anigui/app/data/Models.kt` — Domain models (`AnimeItem`, `StreamCandidate`, lists, settings)
  - `android/app/src/main/java/com/anigui/app/data/Store.kt` — Local encrypted session, library, history & resume storage
  - `android/app/src/main/java/com/anigui/app/data/ThemeManager.kt` — 5-theme persistence & dynamic launcher icon switching
- **Auth, Library, Settings & Theme UI**:
  - `android/app/src/main/java/com/anigui/app/ui/LoginScreens.kt` — Profile login & PIN screens
  - `android/app/src/main/java/com/anigui/app/ui/LibraryScreens.kt` — Status lists & custom collections UI
  - `android/app/src/main/java/com/anigui/app/ui/AccountsSettingsScreens.kt` — Accounts, cloud sync & app settings UI
  - `android/app/src/main/java/com/anigui/app/ui/Theme.kt` — Compose palettes & typography
  - `android/app/src/main/java/com/anigui/app/ui/Strings.kt` — EN/AR localized UI strings

---

## 2. Desktop App (`src/`, `mpv-config/`, `linux/`, `windows/`)
Rust + `eframe`/`egui` GUI + embedded `mpv` Lua OSC (`Cargo.toml`).

- **UI & Views**:
  - `src/main.rs` — Binary entry point & CLI flags (`--resolve-episode`, `--aniskip`)
  - `src/ui.rs` — Top-level `eframe::App` shell, navigation tabs, async worker loop & theme switching
  - `src/views/home.rs` — Home / Continue Watching / Trending & Latest Episodes view
  - `src/views/search.rs` — Search & Discover view
  - `src/views/details.rs` — Details, Watch Order/Related, episodes & download/play controls
  - `src/views/lists.rs` — Status watchlists view
  - `src/views/collections.rs` — Custom collections view
  - `src/views/accounts.rs` — Profiles, login/PIN & cloud sync UI
  - `src/views/utility.rs` — Downloads, settings, subtitle picker & debug panels
  - `src/theme.rs`, `src/i18n.rs`, `src/arabic_text.rs`, `src/posters.rs` — 5 themes, EN/AR i18n, RTL Arabic shaping, poster cache
- **mpv Player & Custom OSC Controls**:
  - `src/player.rs` — `mpv`/VLC/Syncplay launcher, mpv IPC socket/pipe (live sub attach/delay), offline download + FFmpeg single-file MKV muxer
  - `src/mpv_config.rs` — Embeds `mpv-config/*` & Arabic fonts via `include_bytes!`, materializes to `~/.local/share/ani-gui/mpv/` (Linux) / `%LOCALAPPDATA%\ani-gui\mpv\` (Windows)
  - `mpv-config/scripts/ani_controls.lua` — Custom VLC-inspired ASS OSD control bar, seek/hover/auto-hide, CC sync menu, Skip Intro/Outro & Next Episode
  - `mpv-config/scripts/hold_space_2x.lua` — Tap Space pause, hold Space 2x speed
  - `mpv-config/scripts/resume_playback.lua` — Per-episode playback resume & 30-day cleanup
  - `mpv-config/mpv.conf`, `mpv-config/input.conf` — `osc=no`, `osd-bar=no`, Arabic sub font, key/wheel bindings
- **Providers, Search, Subtitles & Downloads**:
  - `src/miruro.rs` — Miruro anime search, episodes & HLS resolver
  - `src/cinema.rs` — Movies/Series (Cinemeta + Vixsrc/Vidsrc) resolver
  - `src/subtitles.rs` — Arabic subtitle search, SDH filtering, FFmpeg VAD audio sync & delay memory
  - `src/downloads.rs` — Offline download directory layout, sidecar metadata & saved episode scanner
  - `src/http.rs` — Shared HTTP client & binary lookup (`which_binary`)
- **State, History, Library, Sync & Updates**:
  - `src/models.rs` — Shared Rust domain models & settings
  - `src/accounts.rs` — Profiles, PIN auth, encrypted session & cloud sync client
  - `src/history.rs` — Watch history & resume state persistence
  - `src/library.rs` — Status lists, custom collections & merge/tombstone logic
  - `src/updater.rs` — GitHub release update checker
  - `server/cloudflare-worker.js` — Shared Cloudflare Worker backend for Desktop & Android cloud sync
- **Packaging & Install**:
  - `install.sh` — Builds release binary & installs `~/.local/bin/ani-gui` + `.desktop`
  - `linux/build_deb.sh` — Builds Debian `.deb` package
  - `windows/build.sh`, `windows/ani-gui.nsi` — Windows cross-build & NSIS installer

---

## 3. Build & Verification Rules
- **Strict Separation**: Treat `android/` and Desktop (`src/`, `mpv-config/`, `linux/`, `windows/`) as isolated projects; do not search or edit the other platform unless explicitly requested.
- **Android JDK 17 Requirement**: Android Gradle builds **MUST** use JDK 17 instead of the system's default JDK 25:
  ```bash
  JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 gradle -p android assembleDebug
  # or assembleRelease
  ```
- **Desktop Build & Verification**:
  - Run `cargo test` (also validates `mpv_config` manifest & `ani_controls.lua` syntax via `luac`).
  - Changes in `mpv-config/` are compiled into the binary via `include_bytes!`; rebuild/reinstall with `./install.sh` (or `cargo build --release`) so local binaries embed updated scripts.
