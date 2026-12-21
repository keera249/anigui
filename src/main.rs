#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod accounts;
mod app_icon;
mod arabic_text;
mod cinema;
mod discovery;
mod downloads;
mod filler;
mod history;
mod http;
mod i18n;
mod library;
mod liquid_glass;
mod miruro;
mod models;
mod mpv_config;
mod next_episode;
mod notifications;
mod player;
mod posters;
mod scroll_physics;
mod stats;
mod subtitles;
mod theme;
mod ui;
mod updater;
mod views;
mod watch_party;

use crate::downloads::{find_companion_subtitle, find_saved_episode, load_and_scan_saved_downloads};
use crate::history::{clear_all_history, update_history};
use crate::miruro::{
    extract_anilist_id, extract_mal_id, fetch_next_episode_countdown, miruro_media,
    select_quality_index,
};
use crate::models::{AppSettings, PlayerKind, VERSION_NUMBER, WatchMode};
use crate::mpv_config::ensure_managed_mpv_config;
use crate::player::fetch_aniskip_raw_json;
use crate::subtitles::{
    SubtitleProviderKeys, fetch_external_sub_ar, resolve_episode_subtitle_with_candidates,
    translate_subtitle_file,
};
use crate::ui::{EmaApp, StartupOptions, apply_saved_gui_settings};
use clap::Parser;
use std::path::PathBuf;
use std::process::Command;

#[derive(Parser, Debug)]
#[command(
    name = "e-ma",
    disable_version_flag = true,
    about = "E-MA — Native Desktop Anime, Movies & Series Streamer & Downloader"
)]
struct CliArgs {
    /// Continue watching from history
    #[arg(short = 'c', long = "continue")]
    continue_watching: bool,

    /// Download the video instead of playing it
    #[arg(short = 'd', long = "download")]
    download: bool,

    /// Delete history and mpv resume states
    #[arg(short = 'D', long = "delete")]
    delete_history: bool,

    /// Show system journal logs for ani-cli
    #[arg(short = 'l', long = "logview")]
    logview: bool,

    /// Use Syncplay to watch with friends
    #[arg(short = 's', long = "syncplay")]
    syncplay: bool,

    /// Select nth search entry automatically
    #[arg(short = 'S', long = "select-nth")]
    select_nth: Option<usize>,

    /// Specify the video quality (best, 1080p, 720p, 480p, worst)
    #[arg(short = 'q', long = "quality")]
    quality: Option<String>,

    /// Use VLC to play the video
    #[arg(short = 'v', long = "vlc")]
    vlc: bool,

    /// Show the version and exit
    #[arg(short = 'V', long = "version")]
    version: bool,

    /// Specify episode or range to watch (e.g. 2, 5-6, -1)
    #[arg(short = 'e', long = "episode", visible_short_alias = 'r', visible_alias = "range")]
    episode: Option<String>,

    /// Play dubbed version
    #[arg(long = "dub")]
    dub: bool,

    /// Use ani-skip to skip the intro of the episode (mpv only)
    #[arg(long = "skip")]
    skip: bool,

    /// Don't detach the player
    #[arg(long = "no-detach")]
    no_detach: bool,

    /// Exit after playback finishes
    #[arg(long = "exit-after-play")]
    exit_after_play: bool,

    /// Display a countdown to the next episode (CLI mode)
    #[arg(short = 'N', long = "nextep-countdown")]
    nextep_countdown: bool,

    /// Built-in ani-sub-ar compatible subtitle translation (`--translate-sub <IN> <OUT>`)
    #[arg(long = "translate-sub", num_args = 2, value_names = ["INPUT_SUB", "OUTPUT_SUB"])]
    translate_sub: Option<Vec<PathBuf>>,

    /// Built-in ani-sub-ar compatible external Arabic fetch (`--fetch-sub <TITLE> <EP> <CACHE_DIR>`)
    #[arg(long = "fetch-sub", num_args = 3, value_names = ["TITLE", "EPISODE", "CACHE_DIR"])]
    fetch_sub: Option<Vec<String>>,

    /// Resolve stream + synced subtitle for in-player mpv episode switching (`--resolve-episode <ANIME_ID> <TITLE> <EP> <QUALITY> <MODE>`)
    #[arg(long = "resolve-episode", num_args = 5, allow_hyphen_values = true, value_names = ["ANIME_ID", "TITLE", "EPISODE", "QUALITY", "MODE"])]
    resolve_episode: Option<Vec<String>>,

    /// Fetch AniSkip v2 JSON for in-player mpv skip buttons (`--aniskip <MAL_ID> <EPISODE>`)
    #[arg(long = "aniskip", num_args = 2, value_names = ["MAL_ID", "EPISODE"])]
    aniskip: Option<Vec<String>>,

    /// Optional anime search query
    #[arg(trailing_var_arg = true)]
    query: Vec<String>,
}

fn main() -> anyhow::Result<()> {
    let args = CliArgs::parse();

    if args.version {
        println!("{VERSION_NUMBER}");
        return Ok(());
    }

    if let Some(aniskip_args) = args.aniskip {
        let json = fetch_aniskip_raw_json(&aniskip_args[0], &aniskip_args[1])?;
        print!("{json}");
        return Ok(());
    }

    if args.delete_history {
        clear_all_history()?;
        return Ok(());
    }

    if args.logview {
        let status = Command::new("journalctl")
            .args(["-t", "ani-cli"])
            .status()?;
        std::process::exit(status.code().unwrap_or(0));
    }

    let mut settings = AppSettings::default();
    apply_saved_gui_settings(&mut settings);
    crate::theme::set_active_theme(settings.theme);
    if args.vlc {
        settings.player = PlayerKind::Vlc;
    }
    if args.syncplay {
        settings.player = PlayerKind::Syncplay;
    }
    if args.download {
        settings.player = PlayerKind::Download;
    }
    if let Some(q) = args.quality {
        settings.quality = q;
    }
    if args.dub {
        settings.mode = WatchMode::Dub;
    }
    if args.skip {
        settings.skip_intro = true;
    }
    if args.no_detach || args.exit_after_play {
        settings.no_detach = true;
    }
    if args.exit_after_play {
        settings.exit_after_play = true;
    }

    if let Some(r_args) = args.resolve_episode {
        let anime_id = &r_args[0];
        let anime_title = &r_args[1];
        let ep_no = &r_args[2];
        let quality = &r_args[3];
        let mode = if r_args[4].eq_ignore_ascii_case("dub") {
            WatchMode::Dub
        } else {
            WatchMode::Sub
        };
        let al_id = extract_anilist_id(anime_id);
        let saved_list = load_and_scan_saved_downloads(
            std::path::Path::new(&settings.download_dir),
            &std::collections::BTreeMap::new(),
        );
        if let Some(saved) = find_saved_episode(&saved_list, al_id, anime_title, ep_no) {
            let sub_link = saved
                .subtitle_path
                .as_ref()
                .filter(|p| p.is_file())
                .cloned()
                .or_else(|| find_companion_subtitle(&saved.video_path))
                .map(|p| p.to_string_lossy().into_owned())
                .unwrap_or_default();
            let mal = if !saved.mal_id.is_empty() {
                saved.mal_id.as_str()
            } else {
                extract_mal_id(anime_id)
            };
            let _ = update_history(anime_id, ep_no, anime_title);
            crate::downloads::mark_download_opened_on_disk(
                std::path::Path::new(&settings.download_dir),
                &saved.video_path,
            );
            println!("video_link={}", saved.video_path.display());
            println!("audio_link=");
            println!("sub_link={sub_link}");
            println!("refr=");
            println!("origin=");
            println!("hls=0");
            println!("force_hls=0");
            println!("mal_id={mal}");
            println!("skip_times={}", saved.skip_times);
            return Ok(());
        }
        if !network_reachable() {
            anyhow::bail!("[offline] Episode {ep_no} is not downloaded and there is no internet connection");
        }
        let is_cinema = al_id.starts_with("mv_") || al_id.starts_with("tv_");
        let (candidates, sub) = if is_cinema {
            let kind = if al_id.starts_with("mv_") {
                crate::models::MediaKind::Movie
            } else {
                crate::models::MediaKind::Series
            };
            let imdb = al_id
                .strip_prefix("mv_")
                .or_else(|| al_id.strip_prefix("tv_"))
                .filter(|s| s.starts_with("tt"))
                .map(str::to_string);
            let placeholder = crate::models::AnimeSearchResult {
                anime_id: anime_id.to_string(),
                anilist_id: al_id.to_string(),
                miruro_id: String::new(),
                mal_id: String::new(),
                title: anime_title.to_string(),
                english_title: Some(anime_title.to_string()),
                romaji_title: None,
                format: None,
                cover_url: None,
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: kind,
                imdb_id: imdb,
                tmdb_id: None,
            };
            let cands = crate::cinema::fetch_cinema_streams(&placeholder, ep_no).map_err(|e| {
                anyhow::anyhow!("Episode {ep_no} is not downloaded for offline playback ({e})")
            })?;
            let idx = select_quality_index(&cands, quality)
                .ok_or_else(|| anyhow::anyhow!("No valid sources for episode {ep_no}!"))?;
            let sub = crate::subtitles::resolve_media_subtitle_with_candidates(
                &placeholder,
                ep_no,
                mode,
                idx,
                &cands,
                &settings,
            );
            (cands, sub)
        } else {
            let cands = miruro_media(anime_id, ep_no, mode, &settings.miruro_base).map_err(|e| {
                anyhow::anyhow!("Episode {ep_no} is not downloaded for offline playback ({e})")
            })?;
            let idx = select_quality_index(&cands, quality)
                .ok_or_else(|| anyhow::anyhow!("No valid sources for episode {ep_no}!"))?;
            let sub = resolve_episode_subtitle_with_candidates(
                anime_title,
                ep_no,
                mode,
                idx,
                &cands,
                &settings,
            );
            (cands, sub)
        };
        let idx = select_quality_index(&candidates, quality)
            .ok_or_else(|| anyhow::anyhow!("No valid sources for episode {ep_no}!"))?;
        let chosen = &candidates[idx];
        let sub_arg = sub.as_player_arg();
        let force_hls = crate::player::should_force_hls_demuxer(chosen, sub_arg.as_deref());
        let _ = update_history(anime_id, ep_no, anime_title);
        println!("video_link={}", chosen.video_url);
        println!("audio_link={}", chosen.audio_url);
        println!("sub_link={}", sub_arg.unwrap_or_default());
        println!("refr={}", chosen.referer);
        println!("origin={}", chosen.origin);
        println!("hls={}", u8::from(chosen.is_hls));
        println!("force_hls={}", u8::from(force_hls));
        println!("mal_id={}", extract_mal_id(anime_id));
        println!("skip_times={}", chosen.skip_times);
        return Ok(());
    }

    if let Some(paths) = args.translate_sub {
        translate_subtitle_file(&paths[0], &paths[1], "ar")?;
        print!("{}", paths[1].display());
        return Ok(());
    }

    if let Some(fetch_args) = args.fetch_sub {
        let keys = SubtitleProviderKeys::load_merged(&settings);
        let cache_dir = PathBuf::from(&fetch_args[2]);
        if let Some((saved, provider)) =
            fetch_external_sub_ar(&fetch_args[0], &fetch_args[1], &cache_dir, &keys)?
        {
            eprintln!("Arabic subtitles loaded from {provider}");
            print!("{}", saved.display());
            return Ok(());
        }
        std::process::exit(1);
    }

    let joined_query = args.query.join(" ").trim().to_string();
    if args.nextep_countdown {
        if joined_query.is_empty() {
            anyhow::bail!("Provide an anime query with -N / --nextep-countdown");
        }
        let items = fetch_next_episode_countdown(&joined_query)?;
        for item in items {
            println!("Eng: {}", item.english_title);
            println!("Jpn: {}", item.romaji_title);
            println!("Status: {}", item.status);
            if item.status != "Finished" {
                match (&item.next_sub_ep, &item.next_sub_countdown) {
                    (Some(ep), Some(cd)) => println!("Next Sub: Episode {ep} in {cd}"),
                    _ => println!("Next Sub: N/A"),
                }
                match (&item.next_dub_ep, &item.next_dub_countdown) {
                    (Some(ep), Some(cd)) => println!("Next Dub: Episode {ep} in {cd}"),
                    _ => println!("Next Dub: N/A"),
                }
            }
            println!();
        }
        return Ok(());
    }

    let _ = ensure_managed_mpv_config();

    let startup = StartupOptions {
        initial_query: (!joined_query.is_empty()).then_some(joined_query),
        initial_episode: args.episode,
        open_continue_tab: args.continue_watching,
        select_nth: args.select_nth,
    };

    let mut viewport = egui::ViewportBuilder::default()
        .with_title("E-MA")
        .with_app_id("e-ma")
        .with_inner_size([1180.0, 740.0])
        .with_min_inner_size([480.0, 420.0]);
    if let Ok(icon) = eframe::icon_data::from_png_bytes(settings.theme.logo_png_bytes())
        .or_else(|_| eframe::icon_data::from_png_bytes(include_bytes!("../assets/ema_logo.png")))
    {
        viewport = viewport.with_icon(std::sync::Arc::new(icon));
    }

    let native_options = eframe::NativeOptions {
        viewport,
        ..Default::default()
    };

    eframe::run_native(
        "E-MA",
        native_options,
        Box::new(move |cc| Ok(Box::new(EmaApp::new(cc, settings, startup)))),
    )
    .map_err(|e| anyhow::anyhow!("GUI error: {e}"))
}

/// Quick connectivity probe used before an online fallback from offline playback.
fn network_reachable() -> bool {
    use std::net::{SocketAddr, TcpStream};
    use std::time::Duration;
    ["1.1.1.1:443", "8.8.8.8:53"].iter().any(|a| {
        a.parse::<SocketAddr>()
            .ok()
            .is_some_and(|addr| TcpStream::connect_timeout(&addr, Duration::from_secs(2)).is_ok())
    })
}
