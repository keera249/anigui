# Ani-GUI

Native Rust Linux Desktop GUI copy of your edited `~/.local/bin/ani-cli` and `~/.local/bin/ani-sub-ar`, built with `eframe`/`egui` (Wayland + X11) and verified with **REA** (`rea-agents`).

## Features Replicated from Edited `ani-cli` + `ani-sub-ar`

- **Miruro Scraper (`https://miruro.cx`) + `curl-impersonate` Failover**
  - Searches English & Romaji titles with optional **Exact Match** (`ANI_CLI_EXACT`) normalization.
  - Parses SvelteKit stream providers (`ssub`, `sub`, `dub`), hoisted subtitle arrays, and HLS `.m3u8` master/variant playlists with separate `#EXT-X-MEDIA:TYPE=AUDIO` stream handling.
  - Automatically promotes stream candidates with **Native Arabic** subtitles at the selected resolution (`best`, `1080p`, `720p`, `480p`, `360p`, `worst`).
- **Built-in Arabic Subtitle Engine (Pure Rust port of `ani-sub-ar`)**
  - Priority chain in `SUB` mode:
    1. Native Arabic stream subtitles (`ar`, `ara`, `Arabic`, `العربية`).
    2. External human-translated Arabic subtitles from **SubDL**, **SubSource**, and **OpenSubtitles REST v1** (reading `~/.config/ani-cli/subtitles.conf` and environment variables, cached in `~/.cache/ani-cli/subs-ar/ext_<sha256[:24]>.<ass|srt|vtt>`, supporting ZIP extraction and UTF-8 / Windows-1256 Arabic decoding).
    3. Automatic parallel Google GTX Arabic subtitle translation for `.vtt`, `.srt`, and `.ass` cues (preserving timestamps, tags, and prepending Unicode Right-to-Left Mark `U+200F`, cached in `~/.cache/ani-cli/subs-ar/<sha256>.<ext>`).
  - Includes a standalone local subtitle translator inside **Settings & AR** (and `--translate-sub <IN> <OUT>` CLI mode).
- **Shared Watch History, 30-Day Pruning & Exact `mpv` Resume**
  - Reads and updates `~/.local/state/ani-cli/ani-hsts` and `~/.local/state/mpv/resume/al_<anilist_id>_ep_<ep>.conf`.
  - **Continue Watching** view displays `[Continue] ... (stopped at MM:SS)` with visual progress bars and `[Next] ... (last watched Ep X)` one-click playback, plus 30-day automatic pruning (`prune_old_state`).
  - Passes `--slang=ar,ara` and `--script-opts-append=ani_resume_key=al_<id>_ep_<ep>` to `mpv` (and auto-supplies an embedded `ani_resume.lua` fallback only if `~/.config/mpv/scripts` has no resume script).
- **Players, Ani-Skip, Batch Ranges & Downloader**
  - Supports `mpv`, Flatpak `io.mpv.Mpv`, `vlc`, `syncplay`, **Stream Debug Inspector**, and background episode + Arabic subtitle downloading via `yt-dlp` (`-N 16`) or `ffmpeg`.
  - Episode range support (`1-5`, `0`, `-1` for latest) and post-playback **Previous / Replay / Next / Switch Quality & Server** controls.
  - **Release Countdown** tab powered by `animeschedule.net` (`-N / --nextep-countdown`).

## Usage

```bash
# Launch the Linux Desktop GUI
./target/release/ani-gui

# Launch GUI directly with an initial search query or episode
./target/release/ani-gui cyberpunk edgerunners
./target/release/ani-gui -q 1080p --skip one piece -e 2

# CLI-compatible utility flags
./target/release/ani-gui -V
./target/release/ani-gui -D
./target/release/ani-gui -N solo leveling
./target/release/ani-gui --translate-sub input.en.srt output.ar.srt
```
