use crate::downloads::{
    EpisodeSidecarMeta, SavedDownload, active_staging_root, cleanup_staging_dir,
    episode_download_dir_for_ep, find_companion_subtitle, format_media_filename_stem,
    resolve_anime_folder_and_season_for_ep, sanitize_filename, write_episode_sidecar,
};
use crate::history::{hist_dir, resume_dir, update_history};
use crate::http::{hide_console_on_windows, http_get_bytes, http_get_text, which_binary};
use crate::miruro::{extract_anilist_id, extract_mal_id, resolve_m3u8_url};
use crate::models::{
    AnimeSearchResult, AppSettings, DEFAULT_USER_AGENT, PlayerKind, RawSubtitleRef,
    ResolvedSubtitle, StreamCandidate,
};
use crate::mpv_config::ensure_managed_mpv_config;
use anyhow::{Context, Result, bail};
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

fn write_mpv_session_file(
    anime: &AnimeSearchResult,
    ep_no: &str,
    episodes: &[String],
    candidate: &StreamCandidate,
    settings: &AppSettings,
) -> Option<PathBuf> {
    let al_id = extract_anilist_id(&anime.anime_id);
    let mal_id = extract_mal_id(&anime.anime_id);
    let cache_dir = std::env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .or_else(dirs::cache_dir)
        .unwrap_or_else(std::env::temp_dir)
        .join("ani-cli");
    if std::fs::create_dir_all(&cache_dir).is_err() {
        return None;
    }
    let session_path = cache_dir.join(format!("session_{al_id}.conf"));
    let tmp_path = cache_dir.join(format!("session_{al_id}.conf.tmp"));
    let ep_csv = episodes.join(",");
    let bin_path = std::env::current_exe()
        .ok()
        .map(|p| p.to_string_lossy().into_owned())
        .unwrap_or_else(|| "ani-cli".to_string());

    let clean_title = anime.title.replace(['\n', '\r'], " ");
    let lang_code = if settings.language.is_rtl() { "ar" } else { "en" };
    let (filler_eps, skip_filler) = if anime.is_cinema() {
        (Vec::new(), false)
    } else {
        crate::filler::session_filler_flags(
            &anime.anilist_id,
            (!mal_id.is_empty()).then_some(mal_id),
        )
    };
    let filler_csv: String = filler_eps
        .iter()
        .map(|n| n.to_string())
        .collect::<Vec<_>>()
        .join(",");
    let skip_filler_flag = if skip_filler { "1" } else { "0" };
    let bm_trigger_file = cache_dir.join(format!("bookmark_trigger_{al_id}.json"));
    let bm_thumb_dir = crate::accounts::bookmark_thumbs_dir();
    let _ = std::fs::create_dir_all(&bm_thumb_dir);
    let accent_bgr = crate::theme::ass_bgr(settings.theme.primary_accent());
    let accent_hi_bgr = crate::theme::ass_bgr(settings.theme.accent_hover());
    let on_accent_bgr = crate::theme::ass_bgr(settings.theme.on_accent());
    let liquid_glass_flag = if settings.liquid_glass { "1" } else { "0" };
    let night_audio_flag = if settings.night_audio_mode { "1" } else { "0" };
    let night_audio_state_file = cache_dir.join("night_audio_state.txt");
    let screenshot_dir = dirs::picture_dir()
        .or_else(dirs::home_dir)
        .unwrap_or_else(|| PathBuf::from("."))
        .join("E-MA");
    let _ = std::fs::create_dir_all(&screenshot_dir);
    let body = format!(
        "anime_id={}\n\
         al_id={al_id}\n\
         mal_id={mal_id}\n\
         anime_title={clean_title}\n\
         ep_no={ep_no}\n\
         ep_list={ep_csv}\n\
         quality={}\n\
         mode={}\n\
         lang={lang_code}\n\
         skip_times={}\n\
         filler_eps={filler_csv}\n\
         skip_filler={skip_filler_flag}\n\
         bookmark_trigger_file={}\n\
         bookmark_thumb_dir={}\n\
         night_audio={night_audio_flag}\n\
         night_audio_state_file={}\n\
         screenshot_dir={}\n\
         accent_bgr={accent_bgr}\n\
         accent_hi_bgr={accent_hi_bgr}\n\
         on_accent_bgr={on_accent_bgr}\n\
         liquid_glass={liquid_glass_flag}\n\
         ani_cli_bin={bin_path}\n",
        anime.anime_id,
        settings.quality,
        settings.mode.as_str(),
        candidate.skip_times,
        bm_trigger_file.display(),
        bm_thumb_dir.display(),
        night_audio_state_file.display(),
        screenshot_dir.display(),
    );
    if std::fs::write(&tmp_path, body).is_ok() && std::fs::rename(&tmp_path, &session_path).is_ok() {
        Some(session_path)
    } else {
        None
    }
}

pub fn mpv_log_path() -> PathBuf {
    hist_dir().join("mpv.log")
}

fn mpv_ipc_socket_path(al_id: &str) -> PathBuf {
    #[cfg(windows)]
    {
        PathBuf::from(format!(r"\\.\pipe\e_ma_mpv_{al_id}"))
    }
    #[cfg(not(windows))]
    {
        std::env::temp_dir().join(format!("e_ma_mpv_{al_id}.sock"))
    }
}

pub fn mpv_ipc_socket_for_anilist_id(anilist_id: &str) -> PathBuf {
    let al_id = extract_anilist_id(anilist_id);
    mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id })
}

#[cfg(unix)]
fn connect_mpv_ipc(path: &Path, timeout_ms: u64) -> Result<std::os::unix::net::UnixStream> {
    let stream = std::os::unix::net::UnixStream::connect(path)
        .with_context(|| format!("No live mpv IPC socket at {}", path.display()))?;
    let dur = Some(std::time::Duration::from_millis(timeout_ms));
    let _ = stream.set_read_timeout(dur);
    let _ = stream.set_write_timeout(dur);
    Ok(stream)
}

#[cfg(windows)]
fn connect_mpv_ipc(path: &Path, _timeout_ms: u64) -> Result<std::fs::File> {
    std::fs::OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)
        .with_context(|| format!("No live mpv IPC pipe at {}", path.display()))
}

pub fn attach_mpv_subtitle(anilist_id: &str, subtitle_path_or_url: &str) -> Result<()> {
    attach_mpv_subtitle_ex(anilist_id, subtitle_path_or_url, false)
}

pub fn attach_mpv_subtitle_ex(
    anilist_id: &str,
    subtitle_path_or_url: &str,
    replace_existing: bool,
) -> Result<()> {
    use std::io::{BufRead, BufReader, Write};
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });

    let mut stream = None;
    for _ in 0..60 {
        if let Ok(s) = connect_mpv_ipc(&sock_path, 800) {
            stream = Some(s);
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(125));
    }
    let mut stream =
        stream.with_context(|| format!("Timed out waiting for mpv IPC at {}", sock_path.display()))?;

    if replace_existing {
        let rm_cmd = serde_json::json!({
            "command": ["sub-remove"],
            "request_id": 98
        });
        let _ = writeln!(stream, "{}", rm_cmd);
        let delay_cmd = serde_json::json!({
            "command": ["set_property", "sub-delay", 0.0],
            "request_id": 99
        });
        let _ = writeln!(stream, "{}", delay_cmd);
    }

    // Clear any initial forced lavf demuxer format (e.g., hls) before sub-add opens the subtitle file.
    let reset_cmd = serde_json::json!({
        "command": ["set_property", "demuxer-lavf-format", ""],
        "request_id": 100
    });
    writeln!(stream, "{}", reset_cmd)?;
    let cmd = serde_json::json!({
        "command": ["sub-add", subtitle_path_or_url, "select"],
        "request_id": 101
    });
    writeln!(stream, "{}", cmd)?;
    let _ = stream.flush();

    let mut reader = BufReader::new(stream);
    let mut line = String::new();
    for _ in 0..32 {
        line.clear();
        if reader.read_line(&mut line).unwrap_or(0) == 0 {
            break;
        }
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(&line) {
            if v.get("request_id").and_then(|r| r.as_i64()) == Some(101) {
                let err_str = v.get("error").and_then(|e| e.as_str()).unwrap_or("");
                if !err_str.is_empty() && err_str != "success" {
                    anyhow::bail!("mpv sub-add failed: {err_str}");
                }
                break;
            }
        }
    }
    Ok(())
}

pub fn is_mpv_ipc_alive(anilist_id: &str) -> bool {
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });
    connect_mpv_ipc(&sock_path, 250).is_ok()
}

pub const NIGHT_AUDIO_AF_SPEC: &str = "@night_audio:lavfi=[highpass=f=80,equalizer=f=2400:t=q:w=1.15:g=5,acompressor=threshold=-20dB:ratio=4:attack=8:release=180:makeup=2.5]";

pub fn night_audio_state_file_path() -> PathBuf {
    hist_dir().join("night_audio_state.txt")
}

pub fn set_mpv_night_audio_live(anilist_id: &str, enabled: bool) -> Result<()> {
    use std::io::Write;
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });
    let mut stream = connect_mpv_ipc(&sock_path, 500)?;
    let remove_cmd = serde_json::json!({ "command": ["af", "remove", "@night_audio"] });
    let _ = writeln!(stream, "{remove_cmd}");
    if enabled {
        let add_cmd = serde_json::json!({ "command": ["af", "add", NIGHT_AUDIO_AF_SPEC] });
        let _ = writeln!(stream, "{add_cmd}");
    }
    let _ = stream.flush();
    Ok(())
}

fn send_mpv_sub_delay_command(
    anilist_id: &str,
    command: serde_json::Value,
    fallback: f64,
) -> Result<f64> {
    use std::io::{BufRead, BufReader, Write};
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });
    let mut stream = connect_mpv_ipc(&sock_path, 800)?;

    let cmd = serde_json::json!({ "command": command, "request_id": 1 });
    writeln!(stream, "{}", cmd)?;
    let _ = stream.flush();

    let get_cmd = serde_json::json!({ "command": ["get_property", "sub-delay"], "request_id": 2 });
    writeln!(stream, "{}", get_cmd)?;
    let _ = stream.flush();

    let mut reader = BufReader::new(stream);
    let mut line = String::new();
    let mut new_delay = None;
    for _ in 0..32 {
        line.clear();
        if reader.read_line(&mut line).unwrap_or(0) == 0 {
            break;
        }
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(&line) {
            if v.get("request_id").and_then(|r| r.as_i64()) == Some(2) {
                if let Some(d) = v.get("data").and_then(|x| x.as_f64()) {
                    new_delay = Some(d);
                }
                break;
            }
        }
    }
    Ok(new_delay.unwrap_or(fallback))
}

pub fn send_mpv_sub_delay_delta(anilist_id: &str, delta_secs: f64) -> Result<f64> {
    send_mpv_sub_delay_command(
        anilist_id,
        serde_json::json!(["add", "sub-delay", delta_secs]),
        delta_secs,
    )
}

pub fn send_mpv_sub_delay_reset(anilist_id: &str) -> Result<f64> {
    send_mpv_sub_delay_command(
        anilist_id,
        serde_json::json!(["set_property", "sub-delay", 0.0]),
        0.0,
    )
}

pub fn fetch_aniskip_raw_json(mal_id: &str, ep_no: &str) -> Result<String> {
    let ep_num: String = ep_no
        .chars()
        .take_while(|c| c.is_ascii_digit())
        .collect();
    if mal_id.is_empty() || ep_num.is_empty() {
        bail!("Missing MAL ID or episode number for AniSkip");
    }
    let api_url = format!(
        "https://api.aniskip.com/v2/skip-times/{mal_id}/{ep_num}?types=op&types=ed&types=mixed-op&types=mixed-ed&types=recap&episodeLength=0"
    );
    http_get_text(&api_url, &[], 6)
}

fn resolve_ani_skip_flags(mal_id: &str, ep_no: &str) -> Vec<String> {
    if mal_id.is_empty() {
        return Vec::new();
    }
    if which_binary("ani-skip").is_some() {
        let mut cmd = Command::new("ani-skip");
        hide_console_on_windows(&mut cmd);
        if let Ok(out) = cmd.args(["-i", mal_id, "-e", ep_no]).output() {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout);
                return text.split_whitespace().map(String::from).collect();
            }
        }
    }

    // Pure-Rust fallback against AniSkip v2 API if `ani-skip` CLI isn't installed
    let Ok(raw) = fetch_aniskip_raw_json(mal_id, ep_no) else {
        return Vec::new();
    };
    let Ok(json) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return Vec::new();
    };
    let Some(results) = json.get("results").and_then(|v| v.as_array()) else {
        return Vec::new();
    };
    if results.is_empty() {
        return Vec::new();
    }

    let mut chapters = String::from(";FFMETADATA1\n");
    for item in results {
        let skip_type = item
            .get("skipType")
            .and_then(|v| v.as_str())
            .unwrap_or("op");
        let title = match skip_type {
            "ed" | "mixed-ed" => "Ending",
            "recap" => "Recap",
            _ => "Opening",
        };
        let Some(interval) = item.get("interval") else {
            continue;
        };
        let Some(start) = interval.get("startTime").and_then(|v| v.as_f64()) else {
            continue;
        };
        let Some(end) = interval.get("endTime").and_then(|v| v.as_f64()) else {
            continue;
        };
        let start_ms = (start * 1000.0) as u64;
        let end_ms = (end * 1000.0) as u64;
        chapters.push_str(&format!(
            "[CHAPTER]\nTIMEBASE=1/1000\nSTART={start_ms}\nEND={end_ms}\nTITLE={title}\n"
        ));
    }

    let chap_file = std::env::temp_dir().join(format!("e_ma_chapters_{mal_id}_{ep_no}.ffmeta"));
    if std::fs::write(&chap_file, chapters).is_ok() {
        vec![format!("--chapters-file={}", chap_file.display())]
    } else {
        Vec::new()
    }
}

fn log_to_syslog(title: &str, ep_no: &str) {
    if which_binary("logger").is_some() {
        let _ = Command::new("logger")
            .args(["-t", "ani-cli", &format!("{title} {ep_no}")])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn();
    }
}

pub fn format_debug_report(
    candidates: &[StreamCandidate],
    selected: &StreamCandidate,
    sub: &ResolvedSubtitle,
) -> String {
    let mut out = String::from("All links:\n");
    for c in candidates {
        out.push_str(&format!(
            "{} {} >{}|{}|{}|{}|{}|{:?}\n",
            c.quality,
            c.server,
            c.video_url,
            c.referer,
            c.origin,
            u8::from(c.is_hls),
            c.audio_url,
            c.subtitle
        ));
    }
    out.push_str(&format!(
        "\nSelected link:\n{}\nReferer:\n{}\nOrigin:\n{}\nAudio:\n{}\nSubtitles:\n{}\n",
        selected.video_url,
        selected.referer,
        selected.origin,
        selected.audio_url,
        sub.summary()
    ));
    out
}

/// Launches the configured media player (`mpv`, `flatpak mpv`, `vlc`, `syncplay`) or downloader
/// with exact argument parity to edited `ani-cli`'s `play_episode()`.
pub fn launch_playback(
    anime: &AnimeSearchResult,
    ep_no: &str,
    episodes: &[String],
    candidate: &StreamCandidate,
    resolved_sub: &ResolvedSubtitle,
    settings: &AppSettings,
    wait_for_exit: bool,
) -> Result<Option<i32>> {
    launch_playback_with_start(
        anime,
        ep_no,
        episodes,
        candidate,
        resolved_sub,
        settings,
        wait_for_exit,
        None,
    )
}

#[allow(clippy::too_many_arguments)]
pub fn launch_playback_with_start(
    anime: &AnimeSearchResult,
    ep_no: &str,
    episodes: &[String],
    candidate: &StreamCandidate,
    resolved_sub: &ResolvedSubtitle,
    settings: &AppSettings,
    wait_for_exit: bool,
    initial_sync_state: Option<(bool, f64)>,
) -> Result<Option<i32>> {
    if settings.log_episode
        && !matches!(settings.player, PlayerKind::Debug | PlayerKind::Download)
    {
        log_to_syslog(&anime.title, ep_no);
    }

    if settings.player == PlayerKind::Download {
        download_episode(anime, ep_no, candidate, resolved_sub, settings)?;
        update_history(&anime.anime_id, ep_no, &anime.title)?;
        return Ok(Some(0));
    }

    if settings.player == PlayerKind::Debug {
        update_history(&anime.anime_id, ep_no, &anime.title)?;
        return Ok(Some(0));
    }

    let al_id = extract_anilist_id(&anime.anime_id);
    let mal_id = extract_mal_id(&anime.anime_id);
    let media_title = if anime.is_movie_display() {
        anime.title.clone()
    } else if anime.is_series() {
        format!("{} {}", anime.title, ep_no)
    } else {
        format!("{} Episode {}", anime.title, ep_no)
    };
    let sub_arg = resolved_sub.as_player_arg();
    let has_ids = !anime.anime_id.trim().is_empty();
    let resume_opt = if has_ids && !al_id.is_empty() {
        format!("--script-opts-append=ani_resume_key=al_{al_id}_ep_{ep_no}")
    } else {
        format!(
            "--script-opts-append=ani_resume_key=local_{}_ep_{ep_no}",
            sanitize_filename(&anime.title)
        )
    };
    let session_opt = write_mpv_session_file(anime, ep_no, episodes, candidate, settings)
        .map(|p| format!("--script-opts-append=ani_session_file={}", p.display()));
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });
    #[cfg(unix)]
    if sock_path.exists() {
        // Remove stale dead IPC socket from an earlier player run so mpv binds cleanly.
        if std::os::unix::net::UnixStream::connect(&sock_path).is_err() {
            let _ = std::fs::remove_file(&sock_path);
        }
    }
    let ipc_opt = format!(
        "--input-ipc-server={}",
        sock_path.display()
    );
    // ani_controls.lua already fetches AniSkip asynchronously inside mpv/Flatpak mpv, so don't
    // block launching the player window waiting on api.aniskip.com.
    let skip_flags = if settings.skip_intro
        && !mal_id.is_empty()
        && matches!(settings.player, PlayerKind::Syncplay)
    {
        resolve_ani_skip_flags(mal_id, ep_no)
    } else {
        Vec::new()
    };
    let mut extra_flags: Vec<String> = settings
        .player_extra_flags
        .split_whitespace()
        .map(String::from)
        .collect();
    if let Some((start_playing, start_pos_sec)) = initial_sync_state {
        if matches!(settings.player, PlayerKind::Mpv | PlayerKind::FlatpakMpv) {
            let safe_start = if start_pos_sec.is_finite() && start_pos_sec >= 0.0 {
                start_pos_sec
            } else {
                0.0
            };
            extra_flags.push(format!("--start={safe_start:.2}"));
            if !start_playing {
                extra_flags.push("--pause".to_string());
            }
        }
    }

    let rdir = resume_dir();
    let _ = std::fs::create_dir_all(&rdir);
    let resume_dir_opt = format!("--script-opts-append=ani_resume_dir={}", rdir.display());
    let managed_mpv_dir = ensure_managed_mpv_config().ok();

    let sub_delay_secs = if let Some(saved_ms) = crate::subtitles::load_saved_sub_delay_ms(&anime.anilist_id) {
        saved_ms as f32 / 1000.0
    } else if settings.auto_sub_sync {
        0.0
    } else {
        settings.default_sub_delay_secs
    };
    let mut cmd = match settings.player {
        PlayerKind::Mpv => {
            let mpv_bin = which_binary("mpv")
                .context("mpv not found on PATH. Install mpv or switch player in Settings.")?;
            let mut c = Command::new(mpv_bin);
            append_mpv_args(
                &mut c,
                managed_mpv_dir.as_deref(),
                candidate,
                sub_arg.as_deref(),
                sub_delay_secs,
                &resume_opt,
                &resume_dir_opt,
                session_opt.as_deref(),
                Some(&ipc_opt),
                &skip_flags,
                &extra_flags,
                &media_title,
            );
            c
        }
        PlayerKind::FlatpakMpv => {
            let flatpak_bin = which_binary("flatpak").context("flatpak not found on PATH.")?;
            let mut c = Command::new(flatpak_bin);
            c.args(["run", "io.mpv.Mpv"])
                .arg(format!("--env=ANI_CLI_HIST_DIR={}", hist_dir().display()))
                .arg(format!("--env=ANI_CLI_RESUME_DIR={}", rdir.display()));
            if let Some(ref cfg_dir) = managed_mpv_dir {
                c.arg(format!("--filesystem={}:ro", cfg_dir.display()));
            }
            append_mpv_args(
                &mut c,
                managed_mpv_dir.as_deref(),
                candidate,
                sub_arg.as_deref(),
                sub_delay_secs,
                &resume_opt,
                &resume_dir_opt,
                session_opt.as_deref(),
                None,
                &skip_flags,
                &extra_flags,
                &media_title,
            );
            c
        }
        PlayerKind::Vlc => {
            let vlc_bin = which_binary("vlc").context("vlc not found on PATH.")?;
            let mut c = Command::new(vlc_bin);
            let ua = if candidate.user_agent.trim().is_empty() {
                DEFAULT_USER_AGENT
            } else {
                candidate.user_agent.trim()
            };
            c.arg(format!("--http-user-agent={ua}"));
            if !candidate.referer.is_empty() {
                c.arg(format!("--http-referrer={}", candidate.referer));
            }
            for f in &extra_flags {
                c.arg(f);
            }
            c.arg("--play-and-exit")
                .arg(format!("--meta-title={media_title}"))
                .arg(&candidate.video_url);
            let mut slave = sub_arg.clone().unwrap_or_default();
            if !candidate.audio_url.is_empty() {
                if !slave.is_empty() {
                    slave.push('#');
                }
                slave.push_str(&candidate.audio_url);
            }
            if !slave.is_empty() {
                c.arg(format!(":input-slave={slave}"));
            }
            c
        }
        PlayerKind::Syncplay => {
            let sp_bin = which_binary("syncplay").context("syncplay not found on PATH.")?;
            let mut c = Command::new(sp_bin);
            for f in &extra_flags {
                c.arg(f);
            }
            c.arg(&candidate.video_url).arg("--");
            for sf in &skip_flags {
                c.arg(sf);
            }
            let ua = if candidate.user_agent.trim().is_empty() {
                DEFAULT_USER_AGENT
            } else {
                candidate.user_agent.trim()
            };
            c.arg(format!("--user-agent={ua}"));
            if !candidate.referer.is_empty() {
                c.arg(format!("--referrer={}", candidate.referer));
            }
            if !candidate.origin.is_empty() {
                c.arg(format!("--http-header-fields=Origin: {}", candidate.origin));
            }
            if should_force_hls_demuxer(candidate, sub_arg.as_deref()) {
                c.arg("--demuxer-lavf-format=hls");
            }
            if !candidate.audio_url.is_empty() {
                c.arg(format!("--audio-file={}", candidate.audio_url));
            }
            if let Some(ref s) = sub_arg {
                c.arg(format!("--sub-file={s}"));
            }
            c.arg(format!("--sub-delay={sub_delay_secs:.2}"))
                .arg(format!("--force-media-title={media_title}"));
            c
        }
        PlayerKind::Download | PlayerKind::Debug => unreachable!(),
    };

    cmd.env("ANI_CLI_HIST_DIR", hist_dir())
        .env("ANI_CLI_RESUME_DIR", &rdir);

    if has_ids {
        update_history(&anime.anime_id, ep_no, &anime.title)?;
    }

    if wait_for_exit || settings.no_detach || settings.exit_after_play {
        let status = cmd.status().context("Failed waiting for player process")?;
        Ok(status.code())
    } else {
        cmd.stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .context("Failed spawning detached player process")?;
        Ok(None)
    }
}

pub fn should_force_hls_demuxer(candidate: &StreamCandidate, sub_arg: Option<&str>) -> bool {
    if !candidate.is_hls || sub_arg.is_some() {
        return false;
    }
    let lower = candidate.video_url.to_ascii_lowercase();
    !(lower.contains(".m3u8") || lower.contains("vixsrc") || lower.contains("vidsrc"))
}

#[allow(clippy::too_many_arguments)]
fn build_mpv_args(
    managed_config_dir: Option<&Path>,
    log_file: &Path,
    candidate: &StreamCandidate,
    sub_arg: Option<&str>,
    sub_delay_secs: f32,
    resume_opt: &str,
    resume_dir_opt: &str,
    session_opt: Option<&str>,
    ipc_opt: Option<&str>,
    skip_flags: &[String],
    extra_flags: &[String],
    media_title: &str,
) -> Vec<String> {
    let mut args = Vec::new();
    if let Some(cfg_dir) = managed_config_dir {
        args.push(format!("--config-dir={}", cfg_dir.display()));
        args.push(format!("--sub-fonts-dir={}", cfg_dir.join("fonts").display()));
    }
    args.extend([
        "--slang=ar,ara".to_string(),
        "--hwdec=auto-safe".to_string(),
        "--cache=yes".to_string(),
        "--demuxer-max-bytes=32MiB".to_string(),
        "--demuxer-max-back-bytes=16MiB".to_string(),
        "--demuxer-readahead-secs=5".to_string(),
        "--autosync=30".to_string(),
        "--hr-seek=yes".to_string(),
        "--hr-seek-framedrop=no".to_string(),
        "--force-seekable=yes".to_string(),
        "--framedrop=vo".to_string(),
        "--demuxer-lavf-o=http_persistent=1".to_string(),
        "--stream-lavf-o=reconnect=1,reconnect_streamed=1,reconnect_delay_max=4,reconnect_on_http_error=429".to_string(),
        format!("--log-file={}", log_file.display()),
    ]);
    let ua = if candidate.user_agent.trim().is_empty() {
        DEFAULT_USER_AGENT
    } else {
        candidate.user_agent.trim()
    };
    args.push(format!("--user-agent={ua}"));
    if !candidate.referer.is_empty() {
        args.push(format!("--referrer={}", candidate.referer));
    }
    if !candidate.origin.is_empty() {
        args.push(format!("--http-header-fields=Origin: {}", candidate.origin));
    }
    if should_force_hls_demuxer(candidate, sub_arg) {
        args.push("--demuxer-lavf-format=hls".to_string());
    }
    if !candidate.audio_url.is_empty() {
        args.push(format!("--audio-file={}", candidate.audio_url));
    }
    if let Some(sub) = sub_arg {
        args.push(format!("--sub-file={sub}"));
    }
    args.push(format!("--sub-delay={sub_delay_secs:.2}"));
    args.push(resume_opt.to_string());
    args.push(resume_dir_opt.to_string());
    if let Some(s_opt) = session_opt {
        args.push(s_opt.to_string());
    }
    if let Some(i_opt) = ipc_opt {
        args.push(i_opt.to_string());
    }
    args.extend(skip_flags.iter().cloned());
    args.extend(extra_flags.iter().cloned());
    args.push(format!("--force-media-title={media_title}"));
    args.push(candidate.video_url.clone());
    args
}

#[allow(clippy::too_many_arguments)]
fn append_mpv_args(
    cmd: &mut Command,
    managed_config_dir: Option<&Path>,
    candidate: &StreamCandidate,
    sub_arg: Option<&str>,
    sub_delay_secs: f32,
    resume_opt: &str,
    resume_dir_opt: &str,
    session_opt: Option<&str>,
    ipc_opt: Option<&str>,
    skip_flags: &[String],
    extra_flags: &[String],
    media_title: &str,
) {
    let log_file = mpv_log_path();
    if let Some(parent) = log_file.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    for arg in build_mpv_args(
        managed_config_dir,
        &log_file,
        candidate,
        sub_arg,
        sub_delay_secs,
        resume_opt,
        resume_dir_opt,
        session_opt,
        ipc_opt,
        skip_flags,
        extra_flags,
        media_title,
    ) {
        cmd.arg(arg);
    }
}

pub struct DownloadArtifact {
    pub video_path: PathBuf,
    pub subtitle_path: Option<PathBuf>,
    pub season_name: String,
    pub skip_times: String,
    pub duration_secs: Option<f64>,
    pub has_embedded_subtitle: bool,
}

pub fn build_local_playback_candidate_and_sub(
    saved: &SavedDownload,
) -> (StreamCandidate, ResolvedSubtitle) {
    let sub_path = saved
        .subtitle_path
        .as_ref()
        .filter(|p| p.is_file())
        .cloned()
        .or_else(|| find_companion_subtitle(&saved.video_path));

    let (raw_sub, resolved_sub) = match sub_path {
        Some(path) => (
            RawSubtitleRef::NativeArabic(path.to_string_lossy().into_owned()),
            ResolvedSubtitle::LocalExternalArabic {
                path,
                provider: "Saved Offline File".to_string(),
                sync_note: None,
            },
        ),
        None => (RawSubtitleRef::None, ResolvedSubtitle::None),
    };

    let cand = StreamCandidate {
        quality: "Offline".to_string(),
        server: "Saved on Device".to_string(),
        video_url: saved.video_path.to_string_lossy().into_owned(),
        referer: String::new(),
        origin: String::new(),
        is_hls: false,
        audio_url: String::new(),
        subtitle: raw_sub,
        skip_times: saved.skip_times.clone(),
        user_agent: String::new(),
    };
    (cand, resolved_sub)
}

pub fn effective_offline_player(player: PlayerKind) -> PlayerKind {
    match player {
        PlayerKind::Download | PlayerKind::Debug => PlayerKind::Mpv,
        other => other,
    }
}

#[derive(Debug, Clone, Default)]
pub struct DownloadProgressSnapshot {
    pub downloaded_bytes: u64,
    pub total_bytes: Option<u64>,
    pub speed_bytes_per_sec: f64,
    pub completed_segments: usize,
    pub total_segments: usize,
}

impl DownloadProgressSnapshot {
    pub fn fraction(&self) -> f32 {
        match self.total_bytes {
            Some(total) if total > 0 => (self.downloaded_bytes as f64 / total as f64).clamp(0.0, 1.0) as f32,
            _ => 0.0,
        }
    }

    pub fn percent(&self) -> Option<u8> {
        self.total_bytes
            .filter(|&t| t > 0)
            .map(|t| ((self.downloaded_bytes as f64 / t as f64) * 100.0).clamp(0.0, 100.0).round() as u8)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DownloadStopReason {
    Paused,
    Cancelled,
}

#[derive(Debug, Clone)]
pub enum DownloadFailure {
    Stopped(DownloadStopReason),
    Error(String),
}

pub struct DownloadControl {
    pub part_dir: PathBuf,
    pub pause_requested: AtomicBool,
    pub cancel_requested: AtomicBool,
    pub authoritative_total: AtomicBool,
    pub active_generation: AtomicU64,
    pub progress: Mutex<DownloadProgressSnapshot>,
    child_process: Mutex<Option<Child>>,
    worker_lock: Mutex<()>,
}

impl DownloadControl {
    pub fn new(part_dir: PathBuf) -> Arc<Self> {
        Arc::new(Self {
            part_dir,
            pause_requested: AtomicBool::new(false),
            cancel_requested: AtomicBool::new(false),
            authoritative_total: AtomicBool::new(false),
            active_generation: AtomicU64::new(0),
            progress: Mutex::new(DownloadProgressSnapshot::default()),
            child_process: Mutex::new(None),
            worker_lock: Mutex::new(()),
        })
    }

    /// Starts a new worker generation, clearing any pending pause flag and zeroing live speed.
    /// Older worker generations still winding down will observe `is_stale_generation(gen)` and
    /// exit immediately without mutating shared staging state or reporting stale UI events.
    pub fn begin_generation(&self) -> u64 {
        let next_gen = self.active_generation.fetch_add(1, Ordering::SeqCst) + 1;
        self.pause_requested.store(false, Ordering::SeqCst);
        if let Ok(mut g) = self.progress.lock() {
            g.speed_bytes_per_sec = 0.0;
        }
        next_gen
    }

    pub fn current_generation(&self) -> u64 {
        self.active_generation.load(Ordering::SeqCst)
    }

    pub fn is_stale_generation(&self, gen_id: u64) -> bool {
        self.current_generation() != gen_id
    }

    pub fn should_stop_for_generation(&self, gen_id: u64) -> bool {
        self.is_cancelled() || self.is_paused() || self.is_stale_generation(gen_id)
    }

    pub fn acquire_worker_guard(&self) -> std::sync::MutexGuard<'_, ()> {
        match self.worker_lock.lock() {
            Ok(g) => g,
            Err(poisoned) => poisoned.into_inner(),
        }
    }

    pub fn snapshot(&self) -> DownloadProgressSnapshot {
        self.progress
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default()
    }

    pub fn set_progress(&self, downloaded: u64, total: Option<u64>, speed: f64) {
        if let Ok(mut g) = self.progress.lock() {
            g.downloaded_bytes = downloaded;
            if let Some(t) = total.filter(|&v| v > 0) {
                g.total_bytes = Some(t.max(downloaded));
            } else if let Some(prev) = g.total_bytes
                && downloaded > prev
            {
                g.total_bytes = Some(downloaded);
            }
            g.speed_bytes_per_sec = speed;
        }
    }

    pub fn set_segment_progress(&self, completed: usize, total: usize) {
        if let Ok(mut g) = self.progress.lock() {
            g.completed_segments = completed;
            g.total_segments = total;
        }
    }

    pub fn set_total_if_missing(&self, total: u64) {
        if total == 0 {
            return;
        }
        self.authoritative_total.store(true, Ordering::Release);
        if let Ok(mut g) = self.progress.lock() {
            if g.total_bytes.is_none_or(|t| t == 0) {
                g.total_bytes = Some(total.max(g.downloaded_bytes));
            }
        }
    }

    /// Records a measured total byte size (e.g. from HLS playlist probe or HTTP Content-Length),
    /// replacing any earlier rough heuristic estimate while keeping `total_bytes >= downloaded_bytes`.
    pub fn set_measured_total(&self, total: u64) {
        if total == 0 {
            return;
        }
        self.authoritative_total.store(true, Ordering::Release);
        if let Ok(mut g) = self.progress.lock() {
            g.total_bytes = Some(total.max(g.downloaded_bytes));
        }
    }

    pub fn has_authoritative_total(&self) -> bool {
        self.authoritative_total.load(Ordering::Acquire)
    }

    pub fn reset_progress(&self) {
        self.authoritative_total.store(false, Ordering::Release);
        if let Ok(mut g) = self.progress.lock() {
            *g = DownloadProgressSnapshot::default();
        }
    }

    pub fn is_paused(&self) -> bool {
        self.pause_requested.load(Ordering::SeqCst)
    }

    pub fn is_cancelled(&self) -> bool {
        self.cancel_requested.load(Ordering::SeqCst)
    }

    pub fn clear_pause(&self) {
        self.pause_requested.store(false, Ordering::SeqCst);
        if let Ok(mut g) = self.progress.lock() {
            g.speed_bytes_per_sec = 0.0;
        }
    }

    pub fn request_pause(&self) {
        self.pause_requested.store(true, Ordering::SeqCst);
        self.kill_active_child();
        if let Ok(mut g) = self.progress.lock() {
            g.speed_bytes_per_sec = 0.0;
        }
    }

    pub fn request_pause_async(self: &Arc<Self>) {
        self.pause_requested.store(true, Ordering::SeqCst);
        if let Ok(mut g) = self.progress.lock() {
            g.speed_bytes_per_sec = 0.0;
        }
        let me = Arc::clone(self);
        std::thread::spawn(move || {
            me.kill_active_child();
        });
    }

    pub fn request_cancel(&self) {
        self.cancel_requested.store(true, Ordering::SeqCst);
        self.kill_active_child();
        cleanup_staging_dir(&self.part_dir);
    }

    pub fn request_cancel_async(self: &Arc<Self>) {
        self.cancel_requested.store(true, Ordering::SeqCst);
        let me = Arc::clone(self);
        std::thread::spawn(move || {
            me.kill_active_child();
            cleanup_staging_dir(&me.part_dir);
        });
    }

    fn set_child(&self, child: Option<Child>) {
        if let Ok(mut g) = self.child_process.lock() {
            *g = child;
        }
    }

    fn kill_active_child(&self) {
        if let Ok(mut g) = self.child_process.lock() {
            if let Some(ref mut ch) = *g {
                let _ = ch.kill();
                let _ = ch.wait();
            }
            *g = None;
        }
    }
}

fn move_file_verified(src: &Path, dst: &Path) -> Result<()> {
    if let Some(parent) = dst.parent() {
        std::fs::create_dir_all(parent)?;
    }
    if std::fs::rename(src, dst).is_ok() {
        return Ok(());
    }
    let tmp_dst = dst.with_extension("mp4.fin");
    std::fs::copy(src, &tmp_dst)?;
    std::fs::rename(&tmp_dst, dst)?;
    let _ = std::fs::remove_file(src);
    Ok(())
}

fn sleep_interruptible(control: &DownloadControl, dur: Duration) -> bool {
    let step = Duration::from_millis(150);
    let mut waited = Duration::ZERO;
    while waited < dur {
        if control.is_cancelled() || control.is_paused() {
            return false;
        }
        let chunk = step.min(dur - waited);
        std::thread::sleep(chunk);
        waited += chunk;
    }
    !control.is_cancelled() && !control.is_paused()
}

fn resolve_download_skip_times(candidate: &StreamCandidate, mal_id: &str, ep_no: &str) -> String {
    let mut parts: Vec<String> = candidate
        .skip_times
        .split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .collect();
    let has_op = parts.iter().any(|p| {
        let low = p.to_ascii_lowercase();
        low.starts_with("op:") || low.starts_with("intro:") || low.starts_with("opening:")
    });
    let has_ed = parts.iter().any(|p| {
        let low = p.to_ascii_lowercase();
        low.starts_with("ed:") || low.starts_with("outro:") || low.starts_with("ending:")
    });
    if (!has_op || !has_ed) && !mal_id.is_empty() {
        if let Ok(raw) = fetch_aniskip_raw_json(mal_id, ep_no) {
            if let Ok(json) = serde_json::from_str::<serde_json::Value>(&raw) {
                if let Some(results) = json.get("results").and_then(|v| v.as_array()) {
                    for item in results {
                        let stype = item
                            .get("skipType")
                            .and_then(|v| v.as_str())
                            .unwrap_or("");
                        let tag = match stype {
                            "op" | "mixed-op" if !has_op => "op",
                            "ed" | "mixed-ed" if !has_ed => "ed",
                            "recap" => "recap",
                            _ => continue,
                        };
                        let Some(iv) = item.get("interval") else {
                            continue;
                        };
                        let (Some(s), Some(e)) = (
                            iv.get("startTime").and_then(|v| v.as_f64()),
                            iv.get("endTime").and_then(|v| v.as_f64()),
                        ) else {
                            continue;
                        };
                        if e > s {
                            parts.push(format!("{tag}:{s:.2}-{e:.2}"));
                        }
                    }
                }
            }
        }
    }
    parts.join(",")
}

fn stage_subtitle_in(
    part_dir: &Path,
    safe_name: &str,
    candidate: &StreamCandidate,
    resolved_sub: &ResolvedSubtitle,
) -> Option<PathBuf> {
    match resolved_sub {
        ResolvedSubtitle::LocalExternalArabic { path, .. }
        | ResolvedSubtitle::LocalTranslatedArabic { path, .. } => {
            let ext = path.extension().and_then(|e| e.to_str()).unwrap_or("vtt");
            let dest = part_dir.join(format!("{safe_name}.{ext}"));
            if dest.is_file() || std::fs::copy(path, &dest).is_ok() {
                Some(dest)
            } else {
                None
            }
        }
        ResolvedSubtitle::RemoteNativeArabic(url) => {
            for ext in ["ass", "srt", "vtt"] {
                let existing = part_dir.join(format!("{safe_name}.{ext}"));
                if existing.is_file() {
                    return Some(existing);
                }
            }
            let mut hdrs = vec![("User-Agent", DEFAULT_USER_AGENT)];
            if !candidate.referer.is_empty() {
                hdrs.push(("Referer", candidate.referer.as_str()));
            }
            if !candidate.origin.is_empty() {
                hdrs.push(("Origin", candidate.origin.as_str()));
            }
            for attempt in 0..3u32 {
                if let Ok(bytes) = http_get_bytes(url, &hdrs, 15) {
                    let text = crate::subtitles::decode_subtitle_bytes(&bytes);
                    let ext = if text.contains("[Events]") && text.contains("Dialogue:") {
                        "ass"
                    } else if text.trim_start().starts_with("WEBVTT") {
                        "vtt"
                    } else if text.contains("-->") {
                        "srt"
                    } else if url.to_ascii_lowercase().contains(".ass") {
                        "ass"
                    } else if url.to_ascii_lowercase().contains(".srt") {
                        "srt"
                    } else {
                        "vtt"
                    };
                    let dest = part_dir.join(format!("{safe_name}.{ext}"));
                    if std::fs::write(&dest, bytes).is_ok() {
                        return Some(dest);
                    }
                }
                if attempt < 2 {
                    std::thread::sleep(Duration::from_millis(400 * (1 << attempt)));
                }
            }
            None
        }
        ResolvedSubtitle::None => None,
    }
}

fn finalize_staged_download(
    part_dir: &Path,
    staged_video: &Path,
    staged_sub: Option<&Path>,
    target_dir: &Path,
    safe_stem: &str,
    anime: &AnimeSearchResult,
    ep_no: &str,
    season_name: String,
    skip_times: String,
    duration_secs: Option<f64>,
) -> Result<DownloadArtifact> {
    let meta = std::fs::metadata(staged_video)
        .with_context(|| format!("Staged download missing at {}", staged_video.display()))?;
    if meta.len() == 0 {
        bail!("Downloaded video file is empty (0 bytes)");
    }

    let mut out_path = target_dir.join(format!("{safe_stem}.mp4"));
    let mut resolved_sub_path: Option<PathBuf> = None;
    let mut has_embedded_subtitle = false;

    if let Some(sub_src) = staged_sub.filter(|p| p.is_file() && std::fs::metadata(p).is_ok_and(|m| m.len() > 0)) {
        let merged_mkv = part_dir.join(format!("{safe_stem}.merged.mkv"));
        if which_binary("ffmpeg").is_some()
            && crate::downloads::mux_streams_to_single_file(staged_video, None, Some(sub_src), &merged_mkv).is_ok()
            && std::fs::metadata(&merged_mkv).is_ok_and(|m| m.len() > 0)
        {
            out_path = target_dir.join(format!("{safe_stem}.mkv"));
            move_file_verified(&merged_mkv, &out_path)?;
            let _ = std::fs::remove_file(staged_video);
            let _ = std::fs::remove_file(sub_src);
            // Clean up any stale unmerged video or companion subtitle files for this episode
            let stale_mp4 = target_dir.join(format!("{safe_stem}.mp4"));
            if stale_mp4.is_file() {
                let _ = std::fs::remove_file(stale_mp4);
            }
            for ext in ["ass", "srt", "vtt"] {
                let stale_sub = target_dir.join(format!("{safe_stem}.{ext}"));
                if stale_sub.is_file() {
                    let _ = std::fs::remove_file(stale_sub);
                }
            }
            has_embedded_subtitle = true;
        } else {
            let _ = std::fs::remove_file(&merged_mkv);
            move_file_verified(staged_video, &out_path)?;
            let ext = sub_src.extension().and_then(|e| e.to_str()).unwrap_or("vtt");
            let dest_sub = target_dir.join(format!("{safe_stem}.{ext}"));
            if move_file_verified(sub_src, &dest_sub).is_ok() {
                resolved_sub_path = Some(dest_sub);
            } else {
                resolved_sub_path = find_companion_subtitle(&out_path);
            }
        }
    } else {
        move_file_verified(staged_video, &out_path)?;
        let stale_mkv = target_dir.join(format!("{safe_stem}.mkv"));
        if stale_mkv.is_file() {
            let _ = std::fs::remove_file(stale_mkv);
        }
        resolved_sub_path = find_companion_subtitle(&out_path);
    }

    write_episode_sidecar(
        &out_path,
        &EpisodeSidecarMeta {
            anime_id: anime.anime_id.clone(),
            anilist_id: anime.anilist_id.clone(),
            mal_id: extract_mal_id(&anime.anime_id).to_string(),
            title: anime.title.clone(),
            season_name: season_name.clone(),
            episode: ep_no.to_string(),
            skip_times: skip_times.clone(),
            duration_secs,
            has_embedded_subtitle,
            progress_percent: 0.0,
            last_opened_at: crate::history::unix_now() as i64,
            reached_90_at: None,
            pinned: false,
        },
    );
    cleanup_staging_dir(part_dir);

    Ok(DownloadArtifact {
        video_path: out_path,
        subtitle_path: resolved_sub_path,
        season_name,
        skip_times,
        duration_secs,
        has_embedded_subtitle,
    })
}

fn parse_content_range_total(header_val: &str) -> Option<u64> {
    let (_, total_str) = header_val.rsplit_once('/')?;
    total_str.trim().parse::<u64>().ok()
}

fn apply_stream_headers(
    mut req: ureq::Request,
    candidate: &StreamCandidate,
) -> ureq::Request {
    req = req
        .set("Connection", "keep-alive")
        .set("Accept-Encoding", "identity");
    if !candidate.referer.is_empty() {
        req = req.set("Referer", &candidate.referer);
    }
    if !candidate.origin.is_empty() {
        req = req.set("Origin", &candidate.origin);
    }
    req
}

fn probe_content_length_head(agent: &ureq::Agent, url: &str, candidate: &StreamCandidate) -> Option<u64> {
    if let Ok(resp) = apply_stream_headers(agent.head(url), candidate).call() {
        if let Some(len) = resp
            .header("Content-Length")
            .and_then(|s| s.trim().parse::<u64>().ok())
            .filter(|&len| len > 0)
        {
            return Some(len);
        }
    }
    // Fallback: some CDNs block HEAD or omit Content-Length on HEAD; probe 1 byte with Range
    let resp = apply_stream_headers(agent.get(url), candidate)
        .set("Range", "bytes=0-0")
        .call()
        .ok()?;
    if resp.status() == 206 {
        resp.header("Content-Range")
            .and_then(parse_content_range_total)
            .filter(|&len| len > 0)
    } else {
        resp.header("Content-Length")
            .and_then(|s| s.trim().parse::<u64>().ok())
            .filter(|&len| len > 0)
    }
}

fn parse_stream_inf_bandwidth(line: &str) -> (u64, Option<u64>) {
    let bw = line
        .split("BANDWIDTH=")
        .nth(1)
        .and_then(|s| s.split(',').next())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .unwrap_or(0);
    let avg_bw = line
        .split("AVERAGE-BANDWIDTH=")
        .nth(1)
        .and_then(|s| s.split(',').next())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .filter(|&v| v > 0);
    (bw, avg_bw.or_else(|| (bw > 0).then_some(bw)))
}

fn extract_m3u8_attr(line: &str, key: &str) -> Option<String> {
    let target = format!("{key}=");
    let bytes = line.as_bytes();
    let mut i = 0usize;
    let mut in_quotes = false;
    while i < line.len() {
        if bytes[i] == b'"' {
            in_quotes = !in_quotes;
            i += 1;
            continue;
        }
        if !in_quotes && line[i..].starts_with(&target) {
            let prev_ok = i == 0 || matches!(bytes[i - 1], b':' | b',' | b' ' | b'\t');
            if prev_ok {
                let val_start = i + target.len();
                let rest = &line[val_start..];
                if let Some(after_q) = rest.strip_prefix('"') {
                    let end = after_q.find('"')?;
                    return Some(after_q[..end].to_string());
                } else {
                    let end = rest.find(',').unwrap_or(rest.len());
                    return Some(rest[..end].trim().to_string());
                }
            }
        }
        i += 1;
    }
    None
}

/// Parses an HLS master playlist and picks the highest-bandwidth variant plus any
/// associated `#EXT-X-MEDIA:TYPE=AUDIO` rendition URI.
fn parse_hls_master_variant(
    m3u8: &str,
    base_url: &str,
) -> Option<(String, Option<u64>, Option<String>)> {
    let mut audio_groups: std::collections::HashMap<String, (u8, String)> =
        std::collections::HashMap::new();
    let mut best_bw: u64 = 0;
    let mut best_effective_bw: Option<u64> = None;
    let mut best_variant: Option<String> = None;
    let mut best_audio_group: Option<String> = None;
    let mut expect_inf: Option<(u64, Option<u64>, Option<String>)> = None;

    for raw_line in m3u8.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with("#EXT-X-MEDIA:") {
            let media_type = extract_m3u8_attr(line, "TYPE").unwrap_or_default();
            if media_type.eq_ignore_ascii_case("AUDIO") {
                if let (Some(group_id), Some(uri)) = (
                    extract_m3u8_attr(line, "GROUP-ID").filter(|s| !s.is_empty()),
                    extract_m3u8_attr(line, "URI").filter(|s| !s.is_empty()),
                ) {
                    let is_def = extract_m3u8_attr(line, "DEFAULT")
                        .is_some_and(|v| v.eq_ignore_ascii_case("YES"));
                    let is_auto = extract_m3u8_attr(line, "AUTOSELECT")
                        .is_some_and(|v| v.eq_ignore_ascii_case("YES"));
                    let prio = if is_def { 2 } else if is_auto { 1 } else { 0 };
                    let resolved_audio = resolve_m3u8_url(&uri, base_url);
                    let replace = audio_groups
                        .get(&group_id)
                        .is_none_or(|(cur_p, _)| prio > *cur_p);
                    if replace {
                        audio_groups.insert(group_id, (prio, resolved_audio));
                    }
                }
            }
        } else if line.starts_with("#EXT-X-STREAM-INF") {
            let (bw, eff_bw) = parse_stream_inf_bandwidth(line);
            let audio_grp = extract_m3u8_attr(line, "AUDIO").filter(|s| !s.is_empty());
            expect_inf = Some((bw, eff_bw, audio_grp));
        } else if !line.starts_with('#') {
            let (bw, eff_bw, audio_grp) = expect_inf.take().unwrap_or((0, None, None));
            if best_variant.is_none() || bw > best_bw {
                best_bw = bw;
                best_effective_bw = eff_bw;
                best_variant = Some(resolve_m3u8_url(line, base_url));
                best_audio_group = audio_grp;
            }
        }
    }

    let variant_url = best_variant?;
    let audio_url = best_audio_group
        .and_then(|g| audio_groups.get(&g).map(|(_, u)| u.clone()))
        .or_else(|| {
            audio_groups
                .values()
                .max_by_key(|(p, _)| *p)
                .map(|(_, u)| u.clone())
        });
    Some((variant_url, best_effective_bw, audio_url))
}

fn fetch_resolved_hls_playlist_with_audio(
    agent: &ureq::Agent,
    playlist_url: &str,
    candidate: &StreamCandidate,
    depth: u8,
) -> Option<(String, String, Option<u64>, Option<String>)> {
    if depth > 2 {
        return None;
    }
    let resp = apply_stream_headers(agent.get(playlist_url), candidate)
        .call()
        .ok()?;
    let final_url = resp.get_url().to_string();
    let text = resp.into_string().ok()?;
    if !text.contains("#EXTM3U") {
        return None;
    }

    // Master playlist (#EXT-X-STREAM-INF): follow highest-bandwidth variant sub-playlist
    if text.contains("#EXT-X-STREAM-INF") {
        let (variant_url, best_effective_bw, embedded_audio_url) =
            parse_hls_master_variant(&text, &final_url)?;
        let (resolved, sub_text, sub_bw, sub_audio) =
            fetch_resolved_hls_playlist_with_audio(agent, &variant_url, candidate, depth + 1)?;
        return Some((
            resolved,
            sub_text,
            sub_bw.or(best_effective_bw),
            sub_audio.or(embedded_audio_url),
        ));
    }

    Some((final_url, text, None, None))
}

#[allow(dead_code)]
fn fetch_resolved_hls_playlist(
    agent: &ureq::Agent,
    playlist_url: &str,
    candidate: &StreamCandidate,
    depth: u8,
) -> Option<(String, String, Option<u64>)> {
    let (resolved, text, bw, _) =
        fetch_resolved_hls_playlist_with_audio(agent, playlist_url, candidate, depth)?;
    Some((resolved, text, bw))
}

/// Selects representative evenly distributed interior segment indices (beginning, middle, end)
/// for HLS bitrate/size estimation, avoiding segment 0 (intro) and the final trailing partial.
fn select_hls_sample_indices(total_segs: usize) -> Vec<usize> {
    if total_segs == 0 {
        return Vec::new();
    }
    if total_segs <= 8 {
        return (0..total_segs).collect();
    }
    let mut out = Vec::with_capacity(7);
    for num in 1..=7 {
        let idx = ((num * total_segs) / 8).min(total_segs - 2).max(1);
        if !out.contains(&idx) {
            out.push(idx);
        }
    }
    out
}

/// Estimates total playlist size from sampled segment sizes, using `#EXTINF` durations when available.
fn extrapolate_hls_total_bytes(
    init_bytes: u64,
    samples: &[(u64, f64)],
    total_segs: usize,
    total_duration_secs: f64,
) -> Option<u64> {
    if samples.is_empty() || total_segs == 0 {
        return None;
    }
    let sum_bytes: u64 = samples.iter().map(|(b, _)| *b).sum();
    let sum_dur: f64 = samples.iter().map(|(_, d)| *d).sum();
    let body_bytes = if total_duration_secs > 0.0 && sum_dur > 0.0 && samples.iter().all(|(_, d)| *d > 0.0) {
        ((sum_bytes as f64 / sum_dur) * total_duration_secs).round() as u64
    } else {
        ((sum_bytes as f64 / samples.len() as f64) * total_segs as f64).round() as u64
    };
    let est = init_bytes.saturating_add(body_bytes);
    (est > 0).then_some(est)
}

fn estimate_hls_playlist_bytes_from_text(
    agent: &ureq::Agent,
    resolved_url: &str,
    text: &str,
    variant_bw_bps: Option<u64>,
    candidate: &StreamCandidate,
) -> Option<u64> {
    let mut byterange_total = 0u64;
    let mut has_byterange = false;
    let mut segment_entries: Vec<(String, f64)> = Vec::new();
    let mut pending_extinf_secs: f64 = 0.0;
    let mut total_duration_secs: f64 = 0.0;
    let mut init_url: Option<String> = None;
    let mut init_byterange_len: Option<u64> = None;

    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXTINF:") {
            let dur = rest
                .split(',')
                .next()
                .and_then(|s| s.trim().parse::<f64>().ok())
                .filter(|&d| d > 0.0)
                .unwrap_or(0.0);
            pending_extinf_secs = dur;
        } else if let Some(rest) = line.strip_prefix("#EXT-X-BYTERANGE:") {
            let len_str = rest.split('@').next().unwrap_or("").trim();
            if let Ok(len) = len_str.parse::<u64>() {
                byterange_total += len;
                has_byterange = true;
            }
        } else if line.starts_with("#EXT-X-MAP:") {
            if let Some(after) = line.split("URI=\"").nth(1) {
                if let Some(uri) = after.split('"').next() {
                    init_url = Some(resolve_m3u8_url(uri, resolved_url));
                }
            }
            if let Some(after) = line.split("BYTERANGE=\"").nth(1) {
                if let Some(br_spec) = after.split('"').next() {
                    if let Some(len) = br_spec
                        .split('@')
                        .next()
                        .and_then(|s| s.trim().parse::<u64>().ok())
                        .filter(|&l| l > 0)
                    {
                        init_byterange_len = Some(len);
                    }
                }
            }
        } else if !line.starts_with('#') {
            let dur = pending_extinf_secs;
            pending_extinf_secs = 0.0;
            total_duration_secs += dur;
            segment_entries.push((resolve_m3u8_url(line, resolved_url), dur));
        }
    }

    let init_bytes = init_byterange_len
        .or_else(|| {
            init_url
                .as_deref()
                .and_then(|u| probe_content_length_head(agent, u, candidate))
        })
        .unwrap_or(0);

    if has_byterange && byterange_total > 0 {
        return Some(init_bytes.saturating_add(byterange_total));
    }
    if segment_entries.is_empty() {
        return None;
    }

    let sample_indices = select_hls_sample_indices(segment_entries.len());
    let samples: Vec<(u64, f64)> = std::thread::scope(|s| {
        let handles: Vec<_> = sample_indices
            .iter()
            .map(|&idx| {
                let (ref seg_url, dur) = segment_entries[idx];
                s.spawn(move || {
                    probe_content_length_head(agent, seg_url, candidate).map(|len| (len, dur))
                })
            })
            .collect();
        handles
            .into_iter()
            .filter_map(|h| h.join().ok().flatten())
            .collect()
    });

    if let Some(est) =
        extrapolate_hls_total_bytes(init_bytes, &samples, segment_entries.len(), total_duration_secs)
    {
        return Some(est);
    }

    // Fallback to AVERAGE-BANDWIDTH / BANDWIDTH * total duration when HEAD omits Content-Length
    if let Some(bw) = variant_bw_bps.filter(|&b| b > 0)
        && total_duration_secs > 0.0
    {
        let bw_bytes = ((bw as f64 / 8.0) * total_duration_secs).round() as u64;
        let est = init_bytes.saturating_add(bw_bytes);
        if est > 0 {
            return Some(est);
        }
    }

    None
}

fn parse_hls_playlist_total_bytes(
    agent: &ureq::Agent,
    playlist_url: &str,
    candidate: &StreamCandidate,
) -> Option<u64> {
    let (resolved_url, text, variant_bw, _) =
        fetch_resolved_hls_playlist_with_audio(agent, playlist_url, candidate, 0)?;
    estimate_hls_playlist_bytes_from_text(agent, &resolved_url, &text, variant_bw, candidate)
}

fn estimate_hls_total_bytes(candidate: &StreamCandidate) -> Option<u64> {
    let agent = crate::http::shared_probe_agent();
    let (v_resolved, v_text, v_bw, embedded_audio) =
        fetch_resolved_hls_playlist_with_audio(agent, &candidate.video_url, candidate, 0)?;
    let eff_audio_url = if !candidate.audio_url.is_empty() {
        Some(candidate.audio_url.as_str())
    } else {
        embedded_audio.as_deref()
    };
    std::thread::scope(|s| {
        let v_handle = s.spawn(|| {
            estimate_hls_playlist_bytes_from_text(agent, &v_resolved, &v_text, v_bw, candidate)
        });
        let a_handle = eff_audio_url
            .map(|a_url| s.spawn(move || parse_hls_playlist_total_bytes(agent, a_url, candidate)));
        let video_est = v_handle.join().ok().flatten()?;
        let audio_est = a_handle.and_then(|h| h.join().ok().flatten()).unwrap_or(0);
        Some(video_est + audio_est)
    })
}

pub fn estimate_candidate_total_bytes(candidate: &StreamCandidate) -> Option<u64> {
    if candidate.video_url.is_empty() {
        return None;
    }
    if candidate.is_hls {
        return estimate_hls_total_bytes(candidate);
    }
    let agent = crate::http::shared_probe_agent();
    let video_bytes = probe_content_length_head(agent, &candidate.video_url, candidate)?;
    let audio_bytes = if !candidate.audio_url.is_empty() {
        probe_content_length_head(agent, &candidate.audio_url, candidate).unwrap_or(0)
    } else {
        0
    };
    Some(video_bytes + audio_bytes)
}

fn spawn_hls_size_probe(
    candidate: &StreamCandidate,
    control: &Arc<DownloadControl>,
    gen_id: u64,
) {
    let cand_c = candidate.clone();
    let ctl_c = Arc::clone(control);
    std::thread::spawn(move || {
        if ctl_c.should_stop_for_generation(gen_id) {
            return;
        }
        if let Some(hls_est) = estimate_hls_total_bytes(&cand_c) {
            if !ctl_c.should_stop_for_generation(gen_id) && hls_est > 0 {
                ctl_c.set_measured_total(hls_est);
            }
        }
    });
}

fn fetch_resolved_hls_playlist_with_retry(
    agent: &ureq::Agent,
    playlist_url: &str,
    candidate: &StreamCandidate,
    control: &DownloadControl,
    gen_id: u64,
    max_attempts: u32,
) -> Option<(String, String, Option<u64>, Option<String>)> {
    for attempt in 0..max_attempts {
        if control.should_stop_for_generation(gen_id) {
            return None;
        }
        if attempt > 0 {
            let backoff = Duration::from_secs((2u64 << (attempt - 1).min(4)).min(30));
            if !sleep_interruptible(control, backoff) || control.is_stale_generation(gen_id) {
                return None;
            }
        }
        if let Some(res) =
            fetch_resolved_hls_playlist_with_audio(agent, playlist_url, candidate, 0)
        {
            return Some(res);
        }
    }
    None
}

fn download_direct_mp4_resumable(
    candidate: &StreamCandidate,
    part_mp4: &Path,
    control: &DownloadControl,
    gen_id: u64,
) -> std::result::Result<(), DownloadFailure> {
    const MAX_CONSECUTIVE_NO_PROGRESS: u32 = 8;
    const MAX_TOTAL_RECONNECTS: u32 = 64;
    const STALL_TIMEOUT_SECS: u64 = 30;

    let agent = crate::http::shared_download_agent();

    let mut known_total: Option<u64> = None;
    let mut last_err = String::from("Direct HTTP failed");
    let mut consecutive_no_progress = 0u32;
    let mut total_reconnects = 0u32;
    let mut consecutive_416_unknown = 0u32;
    let mut transient_403_count = 0u32;
    let mut last_attempt_made_progress = false;

    while consecutive_no_progress < MAX_CONSECUTIVE_NO_PROGRESS
        && total_reconnects < MAX_TOTAL_RECONNECTS
    {
        if control.is_cancelled() {
            cleanup_staging_dir(&control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if control.is_paused() || control.is_stale_generation(gen_id) {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }

        if total_reconnects > 0 {
            let backoff = if last_attempt_made_progress {
                Duration::from_millis(500)
            } else {
                Duration::from_secs(
                    (2u64 << consecutive_no_progress.saturating_sub(1).min(4)).min(30),
                )
            };
            if !sleep_interruptible(control, backoff) || control.is_stale_generation(gen_id) {
                if control.is_cancelled() {
                    cleanup_staging_dir(&control.part_dir);
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                }
                return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
            }
        }
        last_attempt_made_progress = false;

        let mut existing_bytes = std::fs::metadata(part_mp4).map(|m| m.len()).unwrap_or(0);
        if let Some(tot) = known_total
            && existing_bytes >= tot
            && tot > 0
        {
            control.set_measured_total(tot);
            control.set_progress(existing_bytes, Some(tot), 0.0);
            return Ok(());
        }

        let mut req = apply_stream_headers(agent.get(&candidate.video_url), candidate);
        if existing_bytes > 0 {
            req = req.set("Range", &format!("bytes={existing_bytes}-"));
        }

        let resp = match req.call() {
            Ok(r) => {
                consecutive_416_unknown = 0;
                r
            }
            Err(ureq::Error::Status(416, _)) if existing_bytes > 0 => {
                let probed = known_total
                    .or_else(|| probe_content_length_head(agent, &candidate.video_url, candidate));
                if let Some(tot) = probed.filter(|&t| t > 0) {
                    consecutive_416_unknown = 0;
                    if existing_bytes == tot {
                        control.set_measured_total(tot);
                        control.set_progress(existing_bytes, Some(tot), 0.0);
                        return Ok(());
                    }
                    if existing_bytes > tot {
                        let _ = std::fs::remove_file(part_mp4);
                    }
                    consecutive_no_progress += 1;
                    total_reconnects += 1;
                    last_err = format!("HTTP 416 at {existing_bytes}/{tot} bytes");
                    continue;
                }
                consecutive_416_unknown += 1;
                consecutive_no_progress += 1;
                total_reconnects += 1;
                last_err = "HTTP 416 (unknown content length)".to_string();
                if consecutive_416_unknown >= 2 {
                    let _ = std::fs::remove_file(part_mp4);
                    consecutive_416_unknown = 0;
                }
                continue;
            }
            Err(ureq::Error::Status(403, _)) => {
                transient_403_count += 1;
                if transient_403_count > 2 {
                    return Err(DownloadFailure::Error("Direct HTTP status 403".to_string()));
                }
                consecutive_no_progress += 1;
                total_reconnects += 1;
                last_err = "Direct HTTP status 403".to_string();
                continue;
            }
            Err(ureq::Error::Status(code, _)) if matches!(code, 401 | 404 | 410 | 451) => {
                return Err(DownloadFailure::Error(format!("Direct HTTP status {code}")));
            }
            Err(e) => {
                consecutive_no_progress += 1;
                total_reconnects += 1;
                last_err = format!("Direct HTTP failed: {e}");
                continue;
            }
        };

        let status = resp.status();
        let ignored_range = status == 200 && existing_bytes > 0;
        if ignored_range {
            existing_bytes = 0;
        }

        let content_type = resp.header("Content-Type").unwrap_or("").to_ascii_lowercase();
        if content_type.contains("text/html") || content_type.contains("mpegurl") {
            return Err(DownloadFailure::Error("Stream is not direct video".to_string()));
        }

        let mut total_bytes = if status == 206 {
            resp.header("Content-Range")
                .and_then(parse_content_range_total)
                .or_else(|| {
                    resp.header("Content-Length")
                        .and_then(|s| s.trim().parse::<u64>().ok())
                        .map(|rem| existing_bytes + rem)
                })
        } else {
            resp.header("Content-Length")
                .and_then(|s| s.trim().parse::<u64>().ok())
        };
        if total_bytes.is_none() {
            total_bytes = known_total.or_else(|| probe_content_length_head(agent, &candidate.video_url, candidate));
        }
        if let Some(tot) = total_bytes.filter(|&t| t > 0) {
            known_total = Some(known_total.map_or(tot, |k| k.max(tot)));
            if let Some(kt) = known_total {
                control.set_measured_total(kt);
                total_bytes = Some(kt);
            }
        }

        if existing_bytes > 0 && total_bytes == Some(existing_bytes) {
            control.set_progress(existing_bytes, total_bytes, 0.0);
            return Ok(());
        }

        let mut file = match if existing_bytes > 0 && status == 206 {
            std::fs::OpenOptions::new()
                .create(true)
                .append(true)
                .open(part_mp4)
        } else {
            std::fs::File::create(part_mp4)
        } {
            Ok(f) => f,
            Err(e) => return Err(DownloadFailure::Error(format!("Failed opening part file: {e}"))),
        };

        let mut downloaded = existing_bytes;
        let mut attempt_bytes_read = 0u64;
        control.set_progress(downloaded, total_bytes, 0.0);

        let mut reader = resp.into_reader();
        let mut buf = vec![0u8; 262_144];
        let mut win_start = Instant::now();
        let mut win_bytes = 0u64;
        let mut smoothed_speed = 0.0_f64;
        let mut last_data_at = Instant::now();
        let mut need_retry = false;

        loop {
            if control.is_cancelled() {
                drop(file);
                cleanup_staging_dir(&control.part_dir);
                return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
            }
            if control.is_paused() || control.is_stale_generation(gen_id) {
                let _ = file.flush();
                return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
            }

            match reader.read(&mut buf) {
                Ok(0) => {
                    if let Some(tot) = total_bytes
                        && downloaded < tot
                    {
                        last_err = format!("Stream dropped early at {downloaded}/{tot} bytes");
                        need_retry = true;
                    }
                    break;
                }
                Ok(n) => {
                    last_data_at = Instant::now();
                    file.write_all(&buf[..n])
                        .map_err(|e| DownloadFailure::Error(format!("Disk write error: {e}")))?;
                    downloaded += n as u64;
                    attempt_bytes_read += n as u64;
                    win_bytes += n as u64;
                    let dt = win_start.elapsed().as_secs_f64();
                    if dt >= 0.25 {
                        let inst_speed = win_bytes as f64 / dt;
                        smoothed_speed = if smoothed_speed <= 1.0 {
                            inst_speed
                        } else {
                            smoothed_speed * 0.65 + inst_speed * 0.35
                        };
                        control.set_progress(downloaded, total_bytes, smoothed_speed);
                        win_start = Instant::now();
                        win_bytes = 0;
                    }
                }
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {
                    if last_data_at.elapsed() >= Duration::from_secs(STALL_TIMEOUT_SECS) {
                        last_err = "Stream stalled (30s watchdog)".to_string();
                        need_retry = true;
                        break;
                    }
                    continue;
                }
                Err(e) => {
                    if control.is_cancelled() {
                        drop(file);
                        cleanup_staging_dir(&control.part_dir);
                        return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                    }
                    if control.is_paused() || control.is_stale_generation(gen_id) {
                        let _ = file.flush();
                        return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
                    }
                    last_err = format!("Stream read error: {e}");
                    need_retry = true;
                    break;
                }
            }
        }

        let _ = file.flush();
        if !need_retry {
            control.set_progress(downloaded, total_bytes.or(Some(downloaded)), 0.0);
            return Ok(());
        }
        total_reconnects += 1;
        if attempt_bytes_read > 0 && !ignored_range {
            consecutive_no_progress = 0;
            last_attempt_made_progress = true;
        } else {
            consecutive_no_progress += 1;
        }
    }

    Err(DownloadFailure::Error(last_err))
}

fn parse_opt_f64(tok: &str) -> Option<f64> {
    let t = tok.trim();
    if t.is_empty() || t.eq_ignore_ascii_case("na") || t.eq_ignore_ascii_case("none") {
        None
    } else {
        t.parse::<f64>().ok()
    }
}

fn parse_ytdlp_progress_line(line: &str) -> Option<(u64, Option<u64>, f64)> {
    let payload = line.trim().strip_prefix("ANI_PROG:")?;
    let parts: Vec<&str> = payload.split('|').collect();
    if parts.len() < 4 {
        return None;
    }
    let dl = parse_opt_f64(parts[0]).unwrap_or(0.0).max(0.0) as u64;
    let mut total = parse_opt_f64(parts[1])
        .or_else(|| parse_opt_f64(parts[2]))
        .map(|v| v.max(0.0) as u64)
        .filter(|&v| v > 0);
    if total.is_none() && dl > 0 && parts.len() >= 6 {
        if let (Some(frag_idx), Some(frag_cnt)) = (parse_opt_f64(parts[4]), parse_opt_f64(parts[5])) {
            if frag_idx >= 1.0 && frag_cnt >= frag_idx {
                let est = ((dl as f64) * (frag_cnt / frag_idx)).round().max(dl as f64) as u64;
                if est > 0 {
                    total = Some(est);
                }
            }
        }
    }
    let speed = parse_opt_f64(parts[3]).unwrap_or(0.0).max(0.0);
    Some((dl, total, speed))
}

fn parse_ffmpeg_duration_us(line: &str) -> Option<u64> {
    let after = line.split("Duration:").nth(1)?;
    let time_tok = after.split(',').next()?.trim();
    if time_tok.is_empty() || time_tok.eq_ignore_ascii_case("N/A") {
        return None;
    }
    let mut parts = time_tok.split(':');
    let hours: f64 = parts.next()?.trim().parse().ok()?;
    let mins: f64 = parts.next()?.trim().parse().ok()?;
    let secs: f64 = parts.next()?.trim().parse().ok()?;
    if parts.next().is_some() {
        return None;
    }
    let total_secs = hours * 3600.0 + mins * 60.0 + secs;
    if total_secs > 0.0 {
        Some((total_secs * 1_000_000.0).round() as u64)
    } else {
        None
    }
}

fn estimate_ffmpeg_total_bytes(
    downloaded_bytes: u64,
    out_time_us: u64,
    duration_us: u64,
) -> Option<u64> {
    if downloaded_bytes == 0 || duration_us == 0 || out_time_us < 1_000_000 {
        return None;
    }
    let est = ((downloaded_bytes as f64) * (duration_us as f64 / out_time_us as f64))
        .round()
        .max(downloaded_bytes as f64) as u64;
    (est > 0).then_some(est)
}

fn probe_video_duration_secs(video_path: &Path) -> Option<f64> {
    let ffprobe = which_binary("ffprobe")?;
    let mut cmd = Command::new(ffprobe);
    hide_console_on_windows(&mut cmd);
    let out = cmd
        .args([
            "-v",
            "error",
            "-show_entries",
            "format=duration",
            "-of",
            "default=noprint_wrappers=1:nokey=1",
        ])
        .arg(video_path)
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    String::from_utf8_lossy(&out.stdout)
        .trim()
        .parse::<f64>()
        .ok()
        .filter(|&d| d > 0.0)
}

struct DownloadJobContext<'a> {
    anime: &'a AnimeSearchResult,
    ep_no: &'a str,
    candidate: &'a StreamCandidate,
    staged_sub: Option<&'a Path>,
    target_dir: &'a Path,
    safe_stem: &'a str,
    season_name: &'a str,
    mal_id: &'a str,
    control: &'a Arc<DownloadControl>,
    gen_id: u64,
}

fn finish_staged_download_job(
    ctx: &DownloadJobContext<'_>,
    staged_video: &Path,
    known_duration_secs: Option<f64>,
) -> std::result::Result<DownloadArtifact, DownloadFailure> {
    if let Ok(meta) = std::fs::metadata(staged_video) {
        let len = meta.len();
        if len > 0 {
            ctx.control.set_progress(len, Some(len), 0.0);
        }
    }
    let cached_skip_times = resolve_download_skip_times(ctx.candidate, ctx.mal_id, ctx.ep_no);
    let dur_secs = known_duration_secs.or_else(|| probe_video_duration_secs(staged_video));
    finalize_staged_download(
        &ctx.control.part_dir,
        staged_video,
        ctx.staged_sub,
        ctx.target_dir,
        ctx.safe_stem,
        ctx.anime,
        ctx.ep_no,
        ctx.season_name.to_string(),
        cached_skip_times,
        dur_secs,
    )
    .map_err(|e| DownloadFailure::Error(e.to_string()))
}

fn build_ffmpeg_download_args(
    candidate: &StreamCandidate,
    out_mp4: &Path,
    extra_flags: &str,
    allow_extension_picky: bool,
) -> Vec<String> {
    let mut args = vec!["-y".to_string()];
    let origin_hdr = if candidate.origin.is_empty() {
        String::new()
    } else {
        format!("Origin: {}\r\n", candidate.origin)
    };
    let append_net_flags = |list: &mut Vec<String>| {
        if candidate.is_hls && allow_extension_picky {
            list.extend(["-extension_picky".to_string(), "0".to_string()]);
        }
        // NOTE: Do NOT enable `-reconnect_at_eof 1` here — HLS playlists and chunked
        // CDN segments often end at HTTP EOF without Content-Length, causing FFmpeg
        // to loop reconnects until Input/output error.
        list.extend([
            "-user_agent".to_string(),
            DEFAULT_USER_AGENT.to_string(),
            "-rw_timeout".to_string(),
            "10000000".to_string(),
            "-reconnect".to_string(),
            "1".to_string(),
            "-reconnect_streamed".to_string(),
            "1".to_string(),
            "-reconnect_delay_max".to_string(),
            "8".to_string(),
        ]);
        if !candidate.referer.is_empty() {
            list.extend(["-referer".to_string(), candidate.referer.clone()]);
        }
        if !origin_hdr.is_empty() {
            list.extend(["-headers".to_string(), origin_hdr.clone()]);
        }
    };
    append_net_flags(&mut args);
    args.extend([
        "-loglevel".to_string(),
        "info".to_string(),
        "-nostats".to_string(),
        "-progress".to_string(),
        "pipe:1".to_string(),
        "-i".to_string(),
        candidate.video_url.clone(),
    ]);
    if !candidate.audio_url.is_empty() {
        append_net_flags(&mut args);
        args.extend(["-i".to_string(), candidate.audio_url.clone()]);
    }
    args.extend([
        "-c".to_string(),
        "copy".to_string(),
        "-f".to_string(),
        "mp4".to_string(),
        out_mp4.to_string_lossy().into_owned(),
    ]);
    for ef in extra_flags.split_whitespace() {
        args.push(ef.to_string());
    }
    args
}

fn download_via_ytdlp(
    ctx: &DownloadJobContext<'_>,
    ytdlp_path: &Path,
    ffmpeg_bin: Option<&Path>,
) -> std::result::Result<DownloadArtifact, DownloadFailure> {
    let staged_mp4 = ctx.control.part_dir.join(format!("{}.mp4", ctx.safe_stem));
    let tmp_sub_dir = ctx.control.part_dir.join("tmp");
    let _ = std::fs::create_dir_all(&tmp_sub_dir);
    let mut last_err = String::from("yt-dlp failed");

    for attempt in 0..4u32 {
        if ctx.control.is_cancelled() {
            cleanup_staging_dir(&ctx.control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if attempt > 0 {
            let backoff = Duration::from_secs(1u64 << (attempt - 1).min(3));
            if !sleep_interruptible(ctx.control, backoff) || ctx.control.is_stale_generation(ctx.gen_id) {
                if ctx.control.is_cancelled() {
                    cleanup_staging_dir(&ctx.control.part_dir);
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                }
                return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
            }
        }

        let mut cmd = Command::new(ytdlp_path);
        hide_console_on_windows(&mut cmd);
        if let Some(ff) = ffmpeg_bin {
            if let Some(ff_dir) = ff.parent() {
                cmd.arg("--ffmpeg-location").arg(ff_dir);
            }
        }
        cmd.arg("--user-agent").arg(DEFAULT_USER_AGENT);
        if !ctx.candidate.referer.is_empty() {
            cmd.arg("--referer").arg(&ctx.candidate.referer);
        }
        if !ctx.candidate.origin.is_empty() {
            cmd.arg("--add-header")
                .arg(format!("Origin: {}", ctx.candidate.origin));
        }
        cmd.arg(&ctx.candidate.video_url)
            .args([
                "--continue",
                "--part",
                "--newline",
                "--progress",
                "--progress-template",
                "download:ANI_PROG:%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.fragment_index)s|%(progress.fragment_count)s",
                "--socket-timeout",
                "30",
                "--retries",
                "5",
                "--fragment-retries",
                "5",
                "--retry-sleep",
                "http:exp=1:12",
                "--retry-sleep",
                "fragment:exp=1:12",
                "--no-skip-unavailable-fragments",
                "-N",
                "5",
                "-P",
            ])
            .arg(&ctx.control.part_dir)
            .arg("-P")
            .arg(format!("temp:{}", tmp_sub_dir.display()))
            .arg("-o")
            .arg(format!("{}.mp4", ctx.safe_stem));
        cmd.stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let mut child = cmd
            .spawn()
            .map_err(|e| DownloadFailure::Error(format!("Failed running yt-dlp: {e}")))?;
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();
        ctx.control.set_child(Some(child));

        let err_msg = Arc::new(Mutex::new(String::new()));
        let err_msg_c = Arc::clone(&err_msg);
        let err_handle = stderr.map(|err_pipe| {
            std::thread::spawn(move || {
                let reader = BufReader::new(err_pipe);
                for line in reader.lines().map_while(Result::ok) {
                    let t = line.trim();
                    if t.starts_with("ERROR:") {
                        if let Ok(mut g) = err_msg_c.lock() {
                            *g = t.to_string();
                        }
                    }
                }
            })
        });

        if let Some(out) = stdout {
            let reader = BufReader::new(out);
            for line in reader.lines().map_while(Result::ok) {
                if ctx.control.should_stop_for_generation(ctx.gen_id) {
                    ctx.control.kill_active_child();
                    break;
                }
                if let Some((dl, tot, spd)) = parse_ytdlp_progress_line(&line) {
                    let pass_tot = if ctx.control.has_authoritative_total() {
                        None
                    } else {
                        tot
                    };
                    ctx.control.set_progress(dl, pass_tot, spd);
                }
            }
        }

        if let Some(h) = err_handle {
            let _ = h.join();
        }
        let status = {
            let mut guard = ctx.control.child_process.lock().unwrap();
            if let Some(mut ch) = guard.take() {
                ch.wait().ok()
            } else {
                None
            }
        };

        if ctx.control.is_cancelled() {
            cleanup_staging_dir(&ctx.control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if status.is_some_and(|s| s.success()) && staged_mp4.is_file() {
            return finish_staged_download_job(ctx, &staged_mp4, None);
        }

        let captured = err_msg.lock().map(|g| g.clone()).unwrap_or_default();
        if !captured.is_empty() {
            last_err = captured.clone();
            if captured.contains("HTTP Error 403")
                || captured.contains("HTTP Error 404")
                || captured.contains("HTTP Error 410")
            {
                break;
            }
        } else if let Some(code) = status.and_then(|s| s.code()) {
            last_err = format!("yt-dlp exited with status {code}");
        }
    }

    Err(DownloadFailure::Error(last_err))
}

fn download_via_ffmpeg(
    ctx: &DownloadJobContext<'_>,
    ffmpeg_path: &Path,
) -> std::result::Result<DownloadArtifact, DownloadFailure> {
    let part_mp4 = ctx.control.part_dir.join(format!("{}.mp4.part", ctx.safe_stem));
    let mut last_err = String::from("ffmpeg download failed");
    let mut allow_extension_picky = true;

    for attempt in 0..5u32 {
        if ctx.control.is_cancelled() {
            cleanup_staging_dir(&ctx.control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if attempt > 0 {
            let backoff = Duration::from_secs(1u64 << (attempt - 1).min(3));
            if !sleep_interruptible(ctx.control, backoff) || ctx.control.is_stale_generation(ctx.gen_id) {
                if ctx.control.is_cancelled() {
                    cleanup_staging_dir(&ctx.control.part_dir);
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                }
                return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
            }
        }
        let _ = std::fs::remove_file(&part_mp4);

        let mut cmd = Command::new(ffmpeg_path);
        hide_console_on_windows(&mut cmd);
        cmd.args(build_ffmpeg_download_args(
            ctx.candidate,
            &part_mp4,
            "",
            allow_extension_picky,
        ));
        cmd.stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let mut child = cmd
            .spawn()
            .map_err(|e| DownloadFailure::Error(format!("Failed running ffmpeg: {e}")))?;
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();
        ctx.control.set_child(Some(child));

        let duration_us = Arc::new(AtomicU64::new(0));
        let duration_us_err = Arc::clone(&duration_us);
        let err_tail = Arc::new(Mutex::new(String::new()));
        let err_tail_c = Arc::clone(&err_tail);
        let unsupported_ext_picky = Arc::new(AtomicBool::new(false));
        let unsupported_ext_picky_c = Arc::clone(&unsupported_ext_picky);
        let err_handle = stderr.map(|err_pipe| {
            std::thread::spawn(move || {
                let reader = BufReader::new(err_pipe);
                for line in reader.lines().map_while(Result::ok) {
                    if let Some(dur) = parse_ffmpeg_duration_us(&line) {
                        duration_us_err.fetch_max(dur, Ordering::Relaxed);
                    }
                    let t = line.trim();
                    if t.contains("extension_picky") && t.contains("Unrecognized option") {
                        unsupported_ext_picky_c.store(true, Ordering::Release);
                    }
                    if t.contains("Error")
                        || t.contains("HTTP error")
                        || t.contains("403 Forbidden")
                        || t.contains("404 Not Found")
                        || t.contains("Invalid")
                        || t.contains("Unrecognized option")
                    {
                        if let Ok(mut g) = err_tail_c.lock() {
                            *g = t.to_string();
                        }
                    }
                }
            })
        });

        let mut prev_bytes = 0u64;
        let mut prev_t = Instant::now();
        let mut smoothed_speed = 0.0_f64;
        let mut last_sz: Option<u64> = None;
        let mut last_out_time_us: u64 = 0;

        if let Some(out) = stdout {
            let reader = BufReader::new(out);
            for line in reader.lines().map_while(Result::ok) {
                if ctx.control.should_stop_for_generation(ctx.gen_id) {
                    ctx.control.kill_active_child();
                    break;
                }
                let trimmed = line.trim();
                if let Some(val) = trimmed.strip_prefix("total_size=") {
                    if let Ok(sz) = val.trim().parse::<u64>()
                        && sz > 0
                    {
                        last_sz = Some(sz);
                    }
                } else if let Some(val) = trimmed.strip_prefix("out_time_us=") {
                    if let Ok(us) = val.trim().parse::<u64>() {
                        last_out_time_us = us;
                    }
                } else if trimmed.starts_with("progress=") {
                    let disk_sz = std::fs::metadata(&part_mp4).ok().map(|m| m.len()).unwrap_or(0);
                    let sz = last_sz.unwrap_or(0).max(disk_sz);
                    if sz > 0 || trimmed == "progress=end" {
                        let dt = prev_t.elapsed().as_secs_f64();
                        if dt >= 0.25 || trimmed == "progress=end" {
                            let inst = if dt > 0.0 {
                                sz.saturating_sub(prev_bytes) as f64 / dt
                            } else {
                                0.0
                            };
                            smoothed_speed = if smoothed_speed <= 1.0 {
                                inst
                            } else {
                                smoothed_speed * 0.65 + inst * 0.35
                            };
                            prev_bytes = sz;
                            prev_t = Instant::now();
                            let dur = duration_us.load(Ordering::Relaxed);
                            let est_total = if ctx.control.has_authoritative_total() {
                                None
                            } else if last_out_time_us >= 12_000_000 {
                                estimate_ffmpeg_total_bytes(sz, last_out_time_us, dur)
                            } else {
                                None
                            };
                            ctx.control.set_progress(sz, est_total, smoothed_speed);
                        }
                    }
                }
            }
        }

        if let Some(h) = err_handle {
            let _ = h.join();
        }

        let status = {
            let mut guard = ctx.control.child_process.lock().unwrap();
            if let Some(mut ch) = guard.take() {
                ch.wait().ok()
            } else {
                None
            }
        };

        if ctx.control.is_cancelled() {
            cleanup_staging_dir(&ctx.control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if status.is_some_and(|s| s.success()) && part_mp4.is_file() {
            let dur_secs = match duration_us.load(Ordering::Relaxed) {
                0 => None,
                us => Some(us as f64 / 1_000_000.0),
            };
            return finish_staged_download_job(ctx, &part_mp4, dur_secs);
        }

        if allow_extension_picky && unsupported_ext_picky.load(Ordering::Acquire) {
            allow_extension_picky = false;
            continue;
        }

        let tail = err_tail.lock().map(|g| g.clone()).unwrap_or_default();
        last_err = match (status.and_then(|s| s.code()), tail.is_empty()) {
            (Some(code), false) => format!("ffmpeg ({code}): {tail}"),
            (Some(code), true) => format!("ffmpeg exited with status {code}"),
            (None, false) => format!("ffmpeg: {tail}"),
            (None, true) => "ffmpeg terminated".to_string(),
        };
        if tail.contains("403 Forbidden") || tail.contains("404 Not Found") {
            break;
        }
    }

    Err(DownloadFailure::Error(last_err))
}

fn parse_simple_hls_segments(playlist_url: &str, text: &str) -> Option<Vec<String>> {
    if !text.contains("#EXT-X-ENDLIST") {
        return None;
    }
    let mut segments = Vec::new();
    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with('#') {
            if line.starts_with("#EXT-X-KEY:") && !line.contains("METHOD=NONE") {
                return None;
            }
            if line.starts_with("#EXT-X-MAP:")
                || line.starts_with("#EXT-X-BYTERANGE:")
                || line.starts_with("#EXT-X-DISCONTINUITY")
            {
                return None;
            }
            continue;
        }
        segments.push(resolve_m3u8_url(line, playlist_url));
    }
    (!segments.is_empty()).then_some(segments)
}

enum SegmentDownloadError {
    Stopped(DownloadStopReason),
    Fatal(String),
    Retryable(String),
}

fn download_hls_segment_to_file<F>(
    agent: &ureq::Agent,
    url: &str,
    candidate: &StreamCandidate,
    dest_path: &Path,
    control: &Arc<DownloadControl>,
    gen_id: u64,
    live_bytes: &Arc<AtomicU64>,
    on_chunk: &F,
) -> std::result::Result<u64, SegmentDownloadError>
where
    F: Fn(u64),
{
    let tmp_path = dest_path.with_extension("ts.part");
    let mut last_err = String::from("Segment HTTP failed");
    let mut retry_after_secs: Option<u64> = None;
    let mut transient_403_count = 0u32;

    for attempt in 0..6u32 {
        if control.is_cancelled() {
            let _ = std::fs::remove_file(&tmp_path);
            return Err(SegmentDownloadError::Stopped(DownloadStopReason::Cancelled));
        }
        if control.is_paused() || control.is_stale_generation(gen_id) {
            let _ = std::fs::remove_file(&tmp_path);
            return Err(SegmentDownloadError::Stopped(DownloadStopReason::Paused));
        }
        if attempt > 0 {
            let backoff = if let Some(ra) = retry_after_secs.take() {
                Duration::from_secs(ra)
            } else if last_err.contains("HTTP 429") {
                Duration::from_millis(2000 * (attempt.min(5) as u64)).min(Duration::from_secs(30))
            } else {
                Duration::from_secs((2u64 << (attempt - 1).min(4)).min(30))
            };
            if !sleep_interruptible(control, backoff) || control.is_stale_generation(gen_id) {
                let _ = std::fs::remove_file(&tmp_path);
                return Err(SegmentDownloadError::Stopped(if control.is_cancelled() {
                    DownloadStopReason::Cancelled
                } else {
                    DownloadStopReason::Paused
                }));
            }
        }

        let resp = match apply_stream_headers(agent.get(url), candidate).call() {
            Ok(r) => {
                transient_403_count = 0;
                r
            }
            Err(ureq::Error::Status(403, _)) => {
                transient_403_count += 1;
                if transient_403_count > 2 {
                    return Err(SegmentDownloadError::Fatal("Segment HTTP 403".to_string()));
                }
                last_err = "Segment HTTP 403".to_string();
                continue;
            }
            Err(ureq::Error::Status(code, _)) if matches!(code, 401 | 404 | 410 | 451) => {
                return Err(SegmentDownloadError::Fatal(format!("Segment HTTP {code}")));
            }
            Err(ureq::Error::Status(429, resp)) => {
                retry_after_secs = resp
                    .header("Retry-After")
                    .and_then(|s| s.trim().parse::<u64>().ok())
                    .map(|s| s.clamp(2, 15));
                last_err = "Segment HTTP 429".to_string();
                continue;
            }
            Err(e) => {
                last_err = format!("Segment request error: {e}");
                continue;
            }
        };

        let expected_len = resp
            .header("Content-Length")
            .and_then(|s| s.trim().parse::<u64>().ok())
            .filter(|&n| n > 0);

        let mut file = match std::fs::File::create(&tmp_path) {
            Ok(f) => f,
            Err(e) => return Err(SegmentDownloadError::Fatal(format!("Segment create error: {e}"))),
        };

        let mut reader = resp.into_reader();
        let mut buf = [0u8; 65_536];
        let mut written: u64 = 0;
        let mut seg_failed = false;

        loop {
            if control.is_cancelled() || control.is_paused() || control.is_stale_generation(gen_id) {
                drop(file);
                let _ = std::fs::remove_file(&tmp_path);
                live_bytes.fetch_sub(written, Ordering::Relaxed);
                return Err(SegmentDownloadError::Stopped(if control.is_cancelled() {
                    DownloadStopReason::Cancelled
                } else {
                    DownloadStopReason::Paused
                }));
            }
            match reader.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => {
                    if let Err(e) = file.write_all(&buf[..n]) {
                        drop(file);
                        let _ = std::fs::remove_file(&tmp_path);
                        live_bytes.fetch_sub(written, Ordering::Relaxed);
                        return Err(SegmentDownloadError::Fatal(format!("Disk write error: {e}")));
                    }
                    let n_u64 = n as u64;
                    written += n_u64;
                    let total_dl = live_bytes.fetch_add(n_u64, Ordering::Relaxed) + n_u64;
                    on_chunk(total_dl);
                }
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
                Err(e) => {
                    last_err = format!("Segment read error: {e}");
                    seg_failed = true;
                    break;
                }
            }
        }
        drop(file);

        let size_ok = !seg_failed && written > 0 && expected_len.is_none_or(|exp| written == exp);
        if size_ok && std::fs::rename(&tmp_path, dest_path).is_ok() {
            return Ok(written);
        }

        let _ = std::fs::remove_file(&tmp_path);
        live_bytes.fetch_sub(written, Ordering::Relaxed);
        if !seg_failed && written == 0 {
            last_err = "Empty HLS segment".to_string();
        } else if !seg_failed {
            last_err = "Truncated HLS segment".to_string();
        }
    }

    Err(SegmentDownloadError::Retryable(last_err))
}

fn concat_segment_files_streaming(paths: &[PathBuf], out_path: &Path) -> Result<()> {
    let mut out = std::io::BufWriter::with_capacity(262_144, std::fs::File::create(out_path)?);
    let mut buf = vec![0u8; 262_144];
    for p in paths {
        let mut f = std::fs::File::open(p)?;
        loop {
            let n = f.read(&mut buf)?;
            if n == 0 {
                break;
            }
            out.write_all(&buf[..n])?;
        }
    }
    out.flush()?;
    Ok(())
}

/// Validates that any pre-existing HLS segments in `segs_dir` belong to a compatible
/// `(v_count, a_count)` playlist layout before resuming; clears stale segments on mismatch.
fn validate_or_init_hls_meta(segs_dir: &Path, v_count: usize, a_count: usize) -> Result<()> {
    let meta_path = segs_dir.join("hls_meta.json");
    let matches_existing = std::fs::read_to_string(&meta_path)
        .ok()
        .and_then(|raw| serde_json::from_str::<serde_json::Value>(&raw).ok())
        .is_some_and(|val| {
            val.get("v").and_then(|x| x.as_u64()) == Some(v_count as u64)
                && val.get("a").and_then(|x| x.as_u64()) == Some(a_count as u64)
        });

    if !matches_existing {
        if let Ok(entries) = std::fs::read_dir(segs_dir) {
            for entry in entries.flatten() {
                let name = entry.file_name();
                let s = name.to_string_lossy();
                if s.ends_with(".ts") || s.ends_with(".ts.part") {
                    let _ = std::fs::remove_file(entry.path());
                }
            }
        }
        let payload = serde_json::json!({ "v": v_count, "a": a_count }).to_string();
        std::fs::write(&meta_path, payload)?;
    }
    Ok(())
}

fn is_raw_streamable_segment(path: &Path) -> bool {
    let Ok(mut f) = std::fs::File::open(path) else {
        return false;
    };
    let mut hdr = [0u8; 4];
    let Ok(n) = f.read(&mut hdr) else {
        return false;
    };
    if n == 0 {
        return false;
    }
    // MPEG-TS (0x47), ADTS AAC (0xFF 0xFx), or ID3-tagged audio stream
    hdr[0] == 0x47
        || (n >= 2 && hdr[0] == 0xFF && (hdr[1] & 0xF0) == 0xF0)
        || (n >= 3 && &hdr[..3] == b"ID3")
}

enum ParallelHlsOutcome {
    Finished(DownloadArtifact),
    Stopped(DownloadStopReason),
    Unsupported,
    Failed(String),
}

fn download_via_hls_parallel(
    ctx: &DownloadJobContext<'_>,
    ffmpeg_path: &Path,
) -> ParallelHlsOutcome {
    const PARALLEL_WORKERS: usize = 4;

    let probe_agent = crate::http::shared_probe_agent();
    let dl_agent = crate::http::shared_download_agent();

    let Some((v_resolved_url, v_text, v_bw, embedded_audio_url)) =
        fetch_resolved_hls_playlist_with_retry(
            dl_agent,
            &ctx.candidate.video_url,
            ctx.candidate,
            ctx.control,
            ctx.gen_id,
            5,
        )
    else {
        if ctx.control.is_cancelled() {
            cleanup_staging_dir(&ctx.control.part_dir);
            return ParallelHlsOutcome::Stopped(DownloadStopReason::Cancelled);
        }
        if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
            return ParallelHlsOutcome::Stopped(DownloadStopReason::Paused);
        }
        return ParallelHlsOutcome::Unsupported;
    };
    let Some(v_urls) = parse_simple_hls_segments(&v_resolved_url, &v_text) else {
        return ParallelHlsOutcome::Unsupported;
    };

    let eff_audio_url = if !ctx.candidate.audio_url.is_empty() {
        Some(ctx.candidate.audio_url.as_str())
    } else {
        embedded_audio_url.as_deref()
    };

    let (a_resolved_pair, a_urls) = if let Some(audio_url) = eff_audio_url {
        let Some((a_resolved_url, a_text, a_bw, _)) =
            fetch_resolved_hls_playlist_with_retry(
                dl_agent,
                audio_url,
                ctx.candidate,
                ctx.control,
                ctx.gen_id,
                5,
            )
        else {
            if ctx.control.is_cancelled() {
                cleanup_staging_dir(&ctx.control.part_dir);
                return ParallelHlsOutcome::Stopped(DownloadStopReason::Cancelled);
            }
            if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
                return ParallelHlsOutcome::Stopped(DownloadStopReason::Paused);
            }
            return ParallelHlsOutcome::Unsupported;
        };
        let Some(urls) = parse_simple_hls_segments(&a_resolved_url, &a_text) else {
            return ParallelHlsOutcome::Unsupported;
        };
        (Some((a_resolved_url, a_text, a_bw)), urls)
    } else {
        (None, Vec::new())
    };

    // Upfront stable total size calculation BEFORE starting segment downloads
    if !ctx.control.has_authoritative_total() {
        let upfront_est = std::thread::scope(|s| {
            let v_h = s.spawn(|| {
                estimate_hls_playlist_bytes_from_text(
                    probe_agent,
                    &v_resolved_url,
                    &v_text,
                    v_bw,
                    ctx.candidate,
                )
            });
            let a_h = a_resolved_pair.as_ref().map(|(a_url, a_txt, a_bw)| {
                s.spawn(|| {
                    estimate_hls_playlist_bytes_from_text(
                        probe_agent,
                        a_url,
                        a_txt,
                        *a_bw,
                        ctx.candidate,
                    )
                })
            });
            let v_est = v_h.join().ok().flatten()?;
            let a_est = a_h.and_then(|h| h.join().ok().flatten()).unwrap_or(0);
            Some(v_est + a_est)
        });
        if let Some(est) = upfront_est.filter(|&v| v > 0) {
            ctx.control.set_measured_total(est);
        }
    }

    let segs_dir = ctx.control.part_dir.join("hls_segs");
    if let Err(e) = std::fs::create_dir_all(&segs_dir) {
        return ParallelHlsOutcome::Failed(format!("Staging error: {e}"));
    }
    if let Err(e) = validate_or_init_hls_meta(&segs_dir, v_urls.len(), a_urls.len()) {
        return ParallelHlsOutcome::Failed(format!("Staging metadata error: {e}"));
    }

    let mut v_paths = Vec::with_capacity(v_urls.len());
    let mut a_paths = Vec::with_capacity(a_urls.len());
    let mut pending_jobs: Vec<(String, PathBuf, bool)> = Vec::new();
    let mut already_bytes: u64 = 0;
    let mut init_v_bytes: u64 = 0;
    let mut init_v_count: usize = 0;
    let mut init_a_bytes: u64 = 0;
    let mut init_a_count: usize = 0;

    for (idx, url) in v_urls.into_iter().enumerate() {
        let path = segs_dir.join(format!("v_{idx:05}.ts"));
        if let Ok(meta) = std::fs::metadata(&path)
            && meta.len() > 0
        {
            already_bytes += meta.len();
            init_v_bytes += meta.len();
            init_v_count += 1;
        } else {
            pending_jobs.push((url, path.clone(), true));
        }
        v_paths.push(path);
    }
    for (idx, url) in a_urls.into_iter().enumerate() {
        let path = segs_dir.join(format!("a_{idx:05}.ts"));
        if let Ok(meta) = std::fs::metadata(&path)
            && meta.len() > 0
        {
            already_bytes += meta.len();
            init_a_bytes += meta.len();
            init_a_count += 1;
        } else {
            pending_jobs.push((url, path.clone(), false));
        }
        a_paths.push(path);
    }

    let total_v_segs = v_paths.len();
    let total_a_segs = a_paths.len();
    let total_segs_all = total_v_segs + total_a_segs;
    let live_bytes = Arc::new(AtomicU64::new(already_bytes));
    let done_v_bytes = Arc::new(AtomicU64::new(init_v_bytes));
    let done_v_segs = Arc::new(AtomicUsize::new(init_v_count));
    let done_a_bytes = Arc::new(AtomicU64::new(init_a_bytes));
    let done_a_segs = Arc::new(AtomicUsize::new(init_a_count));
    let speed_state = Arc::new(Mutex::new((Instant::now(), already_bytes, 0.0_f64)));

    let compute_one_shot_hls_total = {
        let done_v_bytes = Arc::clone(&done_v_bytes);
        let done_v_segs = Arc::clone(&done_v_segs);
        let done_a_bytes = Arc::clone(&done_a_bytes);
        let done_a_segs = Arc::clone(&done_a_segs);
        move |cur_bytes: u64| -> Option<u64> {
            let dv = done_v_segs.load(Ordering::Relaxed);
            if dv < total_v_segs.min(6).max(1) {
                return None;
            }
            let vb = done_v_bytes.load(Ordering::Relaxed);
            let v_est = ((vb as f64 / dv as f64) * total_v_segs as f64).round() as u64;
            let a_est = if total_a_segs == 0 {
                0
            } else {
                let da = done_a_segs.load(Ordering::Relaxed);
                if da >= total_a_segs.min(4).max(1) {
                    let ab = done_a_bytes.load(Ordering::Relaxed);
                    ((ab as f64 / da as f64) * total_a_segs as f64).round() as u64
                } else {
                    0
                }
            };
            Some(v_est.saturating_add(a_est).max(cur_bytes))
        }
    };

    ctx.control
        .set_segment_progress(init_v_count + init_a_count, total_segs_all);
    if already_bytes > 0 {
        let est = if ctx.control.has_authoritative_total() {
            None
        } else {
            let e = compute_one_shot_hls_total(already_bytes);
            if let Some(val) = e {
                ctx.control.set_measured_total(val);
            }
            e
        };
        ctx.control.set_progress(already_bytes, est, 0.0);
    }

    let report_progress = Arc::new({
        let control = Arc::clone(ctx.control);
        let speed_state = Arc::clone(&speed_state);
        let done_v_segs = Arc::clone(&done_v_segs);
        let done_a_segs = Arc::clone(&done_a_segs);
        let compute_one_shot = compute_one_shot_hls_total.clone();
        move |cur_bytes: u64, force: bool| {
            let Ok(mut st) = speed_state.try_lock() else {
                return;
            };
            let dt = st.0.elapsed().as_secs_f64();
            if dt >= 0.22 || force {
                let inst = if dt > 0.0 {
                    cur_bytes.saturating_sub(st.1) as f64 / dt
                } else {
                    0.0
                };
                st.2 = if st.2 <= 1.0 {
                    inst
                } else {
                    st.2 * 0.65 + inst * 0.35
                };
                st.0 = Instant::now();
                st.1 = cur_bytes;
                let spd = st.2;
                drop(st);

                let done_segs = done_v_segs.load(Ordering::Relaxed) + done_a_segs.load(Ordering::Relaxed);
                control.set_segment_progress(done_segs, total_segs_all);

                // Keep upfront total locked; only compute once as fallback if probe failed, then lock.
                if !control.has_authoritative_total() {
                    if let Some(est) = compute_one_shot(cur_bytes) {
                        control.set_measured_total(est);
                    }
                }
                control.set_progress(cur_bytes, None, spd);
            }
        }
    });

    if !pending_jobs.is_empty() {
        let next_idx = Arc::new(AtomicUsize::new(0));
        let stop_flag = Arc::new(AtomicBool::new(false));
        let workers_done = Arc::new(AtomicBool::new(false));
        let fatal_stop: Arc<Mutex<Option<SegmentDownloadError>>> = Arc::new(Mutex::new(None));
        let jobs = Arc::new(pending_jobs);
        let workers = PARALLEL_WORKERS.min(jobs.len());
        let gen_id = ctx.gen_id;

        let heartbeat_handle = {
            let workers_done = Arc::clone(&workers_done);
            let control = Arc::clone(ctx.control);
            let live_bytes = Arc::clone(&live_bytes);
            let report = Arc::clone(&report_progress);
            std::thread::spawn(move || {
                while !workers_done.load(Ordering::Acquire) && !control.should_stop_for_generation(gen_id) {
                    std::thread::sleep(Duration::from_millis(250));
                    if workers_done.load(Ordering::Acquire) || control.should_stop_for_generation(gen_id) {
                        break;
                    }
                    report(live_bytes.load(Ordering::Relaxed), false);
                }
            })
        };

        let mut handles = Vec::with_capacity(workers);
        for _ in 0..workers {
            let jobs = Arc::clone(&jobs);
            let next_idx = Arc::clone(&next_idx);
            let stop_flag = Arc::clone(&stop_flag);
            let fatal_stop = Arc::clone(&fatal_stop);
            let cand = ctx.candidate.clone();
            let control = Arc::clone(ctx.control);
            let live_bytes = Arc::clone(&live_bytes);
            let done_v_bytes = Arc::clone(&done_v_bytes);
            let done_v_segs = Arc::clone(&done_v_segs);
            let done_a_bytes = Arc::clone(&done_a_bytes);
            let done_a_segs = Arc::clone(&done_a_segs);
            let report = Arc::clone(&report_progress);

            handles.push(std::thread::spawn(move || {
                loop {
                    if stop_flag.load(Ordering::Acquire) || control.should_stop_for_generation(gen_id) {
                        break;
                    }
                    let idx = next_idx.fetch_add(1, Ordering::Relaxed);
                    if idx >= jobs.len() {
                        break;
                    }
                    let (ref url, ref path, is_video) = jobs[idx];
                    let chunk_cb = |bytes_now: u64| report(bytes_now, false);
                    match download_hls_segment_to_file(
                        dl_agent,
                        url,
                        &cand,
                        path,
                        &control,
                        gen_id,
                        &live_bytes,
                        &chunk_cb,
                    ) {
                        Ok(seg_len) => {
                            if is_video {
                                done_v_bytes.fetch_add(seg_len, Ordering::Relaxed);
                                done_v_segs.fetch_add(1, Ordering::Relaxed);
                            } else {
                                done_a_bytes.fetch_add(seg_len, Ordering::Relaxed);
                                done_a_segs.fetch_add(1, Ordering::Relaxed);
                            }
                            let now_b = live_bytes.load(Ordering::Relaxed);
                            report(now_b, false);
                        }
                        Err(e) => {
                            stop_flag.store(true, Ordering::Release);
                            if let Ok(mut g) = fatal_stop.lock() {
                                if g.is_none() {
                                    *g = Some(e);
                                }
                            }
                            break;
                        }
                    }
                }
            }));
        }

        for h in handles {
            let _ = h.join();
        }
        workers_done.store(true, Ordering::Release);
        let _ = heartbeat_handle.join();

        if let Some(err) = fatal_stop.lock().ok().and_then(|mut g| g.take()) {
            return match err {
                SegmentDownloadError::Stopped(reason) => {
                    if reason == DownloadStopReason::Cancelled {
                        cleanup_staging_dir(&ctx.control.part_dir);
                    }
                    ParallelHlsOutcome::Stopped(reason)
                }
                SegmentDownloadError::Fatal(msg) | SegmentDownloadError::Retryable(msg) => {
                    ParallelHlsOutcome::Failed(msg)
                }
            };
        }
    }

    if ctx.control.is_cancelled() {
        cleanup_staging_dir(&ctx.control.part_dir);
        return ParallelHlsOutcome::Stopped(DownloadStopReason::Cancelled);
    }
    if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
        return ParallelHlsOutcome::Stopped(DownloadStopReason::Paused);
    }

    let final_dl = live_bytes.load(Ordering::Relaxed);
    ctx.control.set_segment_progress(total_segs_all, total_segs_all);
    ctx.control.set_progress(final_dl, Some(final_dl), 0.0);

    // Check segment format (MPEG-TS / ADTS) before fast streaming concatenation + local remux
    if !v_paths.first().is_some_and(|p| is_raw_streamable_segment(p))
        || (!a_paths.is_empty() && !a_paths.first().is_some_and(|p| is_raw_streamable_segment(p)))
    {
        return ParallelHlsOutcome::Unsupported;
    }

    let v_all = ctx.control.part_dir.join(format!("{}_v.ts", ctx.safe_stem));
    if let Err(e) = concat_segment_files_streaming(&v_paths, &v_all) {
        return ParallelHlsOutcome::Failed(format!("Concat video error: {e}"));
    }
    let a_all_opt = if !a_paths.is_empty() {
        let a_all = ctx.control.part_dir.join(format!("{}_a.ts", ctx.safe_stem));
        if let Err(e) = concat_segment_files_streaming(&a_paths, &a_all) {
            return ParallelHlsOutcome::Failed(format!("Concat audio error: {e}"));
        }
        Some(a_all)
    } else {
        None
    };

    let part_mp4 = ctx
        .control
        .part_dir
        .join(format!("{}.mp4.part", ctx.safe_stem));
    let mut cmd = Command::new(ffmpeg_path);
    hide_console_on_windows(&mut cmd);
    cmd.arg("-y").arg("-i").arg(&v_all);
    if let Some(ref a_all) = a_all_opt {
        cmd.arg("-i").arg(a_all);
    }
    cmd.args(["-c", "copy", "-f", "mp4"])
        .arg(&part_mp4)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::piped());

    let child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => return ParallelHlsOutcome::Failed(format!("Failed running ffmpeg mux: {e}")),
    };
    ctx.control.set_child(Some(child));
    let out_status = {
        let mut guard = ctx.control.child_process.lock().unwrap();
        guard.take().and_then(|ch| ch.wait_with_output().ok())
    };
    let _ = std::fs::remove_file(&v_all);
    if let Some(ref a_all) = a_all_opt {
        let _ = std::fs::remove_file(a_all);
    }

    if ctx.control.is_cancelled() {
        cleanup_staging_dir(&ctx.control.part_dir);
        return ParallelHlsOutcome::Stopped(DownloadStopReason::Cancelled);
    }
    if ctx.control.is_paused() || ctx.control.is_stale_generation(ctx.gen_id) {
        let _ = std::fs::remove_file(&part_mp4);
        return ParallelHlsOutcome::Stopped(DownloadStopReason::Paused);
    }

    if out_status.as_ref().is_some_and(|o| o.status.success()) && part_mp4.is_file() {
        let _ = std::fs::remove_dir_all(&segs_dir);
        match finish_staged_download_job(ctx, &part_mp4, None) {
            Ok(art) => ParallelHlsOutcome::Finished(art),
            Err(DownloadFailure::Stopped(reason)) => ParallelHlsOutcome::Stopped(reason),
            Err(DownloadFailure::Error(msg)) => ParallelHlsOutcome::Failed(msg),
        }
    } else {
        let err_s = out_status
            .map(|o| String::from_utf8_lossy(&o.stderr).trim().to_string())
            .unwrap_or_default();
        ParallelHlsOutcome::Failed(if err_s.is_empty() {
            "Local ffmpeg mux failed".to_string()
        } else {
            err_s.lines().last().unwrap_or("Local ffmpeg mux failed").to_string()
        })
    }
}

pub fn download_episode_with_progress(
    anime: &AnimeSearchResult,
    ep_no: &str,
    candidate: &StreamCandidate,
    resolved_sub: &ResolvedSubtitle,
    settings: &AppSettings,
    control: &Arc<DownloadControl>,
) -> std::result::Result<DownloadArtifact, DownloadFailure> {
    if control.is_cancelled() {
        cleanup_staging_dir(&control.part_dir);
        return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
    }
    if control.is_paused() {
        return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
    }

    let gen_id = control.current_generation();
    let dl_dir = Path::new(&settings.download_dir);
    let (_, season_name) = resolve_anime_folder_and_season_for_ep(anime, ep_no);
    let target_dir = episode_download_dir_for_ep(dl_dir, anime, ep_no);
    std::fs::create_dir_all(&target_dir)
        .map_err(|e| DownloadFailure::Error(format!("Failed creating download dir: {e}")))?;
    std::fs::create_dir_all(&control.part_dir)
        .map_err(|e| DownloadFailure::Error(format!("Failed creating staging dir: {e}")))?;

    let safe_stem = format_media_filename_stem(anime, ep_no);
    let staged_sub = stage_subtitle_in(&control.part_dir, &safe_stem, candidate, resolved_sub);
    let mal_id = extract_mal_id(&anime.anime_id);
    let mut errors: Vec<String> = Vec::new();

    let job_ctx = DownloadJobContext {
        anime,
        ep_no,
        candidate,
        staged_sub: staged_sub.as_deref(),
        target_dir: &target_dir,
        safe_stem: &safe_stem,
        season_name: &season_name,
        mal_id,
        control,
        gen_id,
    };

    // 1. Direct MP4 stream: pure-Rust chunked HTTP download with exact byte Range pause/resume + stall watchdog
    if !candidate.is_hls && candidate.audio_url.is_empty() {
        let part_mp4 = control.part_dir.join(format!("{safe_stem}.mp4.part"));
        match download_direct_mp4_resumable(candidate, &part_mp4, control, gen_id) {
            Ok(()) => {
                return finish_staged_download_job(&job_ctx, &part_mp4, None);
            }
            Err(DownloadFailure::Stopped(reason)) => return Err(DownloadFailure::Stopped(reason)),
            Err(DownloadFailure::Error(e)) => {
                // Fall through to ffmpeg / yt-dlp if CDN blocks ureq TLS fingerprint
                errors.push(e);
            }
        }
    }

    let ytdlp_bin = which_binary("yt-dlp");
    let ffmpeg_bin = which_binary("ffmpeg");

    // 2. For HLS streams: try 5-connection pooled parallel Rust downloader + fast local ffmpeg mux first
    //    (avoids CDN 429 stalls and supports exact Pause/Resume per segment), falling back cleanly to
    //    resumable yt-dlp / streaming ffmpeg for encrypted (#EXT-X-KEY), fMP4 (#EXT-X-MAP), or edge streams.
    if candidate.is_hls || !candidate.audio_url.is_empty() {
        if candidate.is_hls
            && let Some(ref ff_path) = ffmpeg_bin
        {
            match download_via_hls_parallel(&job_ctx, ff_path) {
                ParallelHlsOutcome::Finished(art) => return Ok(art),
                ParallelHlsOutcome::Stopped(reason) => {
                    return Err(DownloadFailure::Stopped(reason));
                }
                ParallelHlsOutcome::Failed(msg) => {
                    return Err(DownloadFailure::Error(msg));
                }
                ParallelHlsOutcome::Unsupported => {}
            }
        }
        if candidate.is_hls && !control.has_authoritative_total() {
            spawn_hls_size_probe(candidate, control, gen_id);
        }
        if candidate.audio_url.is_empty()
            && let Some(ref yt_path) = ytdlp_bin
        {
            match download_via_ytdlp(&job_ctx, yt_path, ffmpeg_bin.as_deref()) {
                Ok(art) => return Ok(art),
                Err(DownloadFailure::Stopped(reason)) => {
                    return Err(DownloadFailure::Stopped(reason));
                }
                Err(DownloadFailure::Error(e)) => errors.push(e),
            }
        }
        if let Some(ref ff_path) = ffmpeg_bin {
            match download_via_ffmpeg(&job_ctx, ff_path) {
                Ok(art) => return Ok(art),
                Err(DownloadFailure::Stopped(reason)) => {
                    return Err(DownloadFailure::Stopped(reason));
                }
                Err(DownloadFailure::Error(e)) => errors.push(e),
            }
        }
    } else {
        // Non-HLS fallback when ureq failed
        if let Some(ref yt_path) = ytdlp_bin {
            match download_via_ytdlp(&job_ctx, yt_path, ffmpeg_bin.as_deref()) {
                Ok(art) => return Ok(art),
                Err(DownloadFailure::Stopped(reason)) => {
                    return Err(DownloadFailure::Stopped(reason));
                }
                Err(DownloadFailure::Error(e)) => errors.push(e),
            }
        }
        if let Some(ref ff_path) = ffmpeg_bin {
            match download_via_ffmpeg(&job_ctx, ff_path) {
                Ok(art) => return Ok(art),
                Err(DownloadFailure::Stopped(reason)) => {
                    return Err(DownloadFailure::Stopped(reason));
                }
                Err(DownloadFailure::Error(e)) => errors.push(e),
            }
        }
    }

    if errors.is_empty() {
        Err(DownloadFailure::Error(
            "Neither ffmpeg nor yt-dlp found on PATH".to_string(),
        ))
    } else {
        Err(DownloadFailure::Error(errors.join(" | ")))
    }
}

/// Replicates `download()` from edited `ani-cli` (lines 500–515).
pub fn download_episode(
    anime: &AnimeSearchResult,
    ep_no: &str,
    candidate: &StreamCandidate,
    resolved_sub: &ResolvedSubtitle,
    settings: &AppSettings,
) -> Result<DownloadArtifact> {
    let dl_dir = Path::new(&settings.download_dir);
    let safe_name = sanitize_filename(&format!("{}_{}", anime.anilist_id, ep_no));
    let part_dir = active_staging_root(dl_dir).join(format!("cli_{safe_name}"));
    let control = DownloadControl::new(part_dir);
    match download_episode_with_progress(anime, ep_no, candidate, resolved_sub, settings, &control) {
        Ok(art) => Ok(art),
        Err(DownloadFailure::Error(msg)) => bail!("{msg}"),
        Err(DownloadFailure::Stopped(_)) => bail!("Download aborted"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::RawSubtitleRef;

    #[test]
    fn writes_mpv_session_file_with_skip_times_and_ep_list() {
        let tmp = std::env::temp_dir().join(format!("e_ma_sess_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let prev = std::env::var_os("XDG_CACHE_HOME");
        unsafe { std::env::set_var("XDG_CACHE_HOME", &tmp) };

        let anime = AnimeSearchResult {
            anime_id: "21:one-piece-100:21".to_string(),
            anilist_id: "21".to_string(),
            miruro_id: "one-piece-100".to_string(),
            mal_id: "21".to_string(),
            title: "One Piece".to_string(),
            english_title: None,
            romaji_title: None,
            format: None,
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "hd-1".to_string(),
            video_url: "https://example.com/v.m3u8".to_string(),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: "intro:85-175,outro:1320-1410".to_string(),
            user_agent: String::new(),
        };
        let eps = vec!["1".to_string(), "2".to_string(), "3".to_string()];
        let settings = AppSettings::default();
        let p = write_mpv_session_file(&anime, "2", &eps, &cand, &settings).unwrap();
        let content = std::fs::read_to_string(&p).unwrap();

        match prev {
            Some(v) => unsafe { std::env::set_var("XDG_CACHE_HOME", v) },
            None => unsafe { std::env::remove_var("XDG_CACHE_HOME") },
        }

        assert!(content.contains("anime_id=21:one-piece-100:21\n"));
        assert!(content.contains("al_id=21\n"));
        assert!(content.contains("mal_id=21\n"));
        assert!(content.contains("ep_no=2\n"));
        assert!(content.contains("ep_list=1,2,3\n"));
        assert!(content.contains("skip_times=intro:85-175,outro:1320-1410\n"));
        assert!(content.contains("ani_cli_bin="));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn builds_unified_mpv_args_with_managed_config_and_resume_dir() {
        let cfg_dir = PathBuf::from("/tmp/e_ma_mpv_cfg");
        let log_file = PathBuf::from("/tmp/e_ma_mpv.log");
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "hd-1".to_string(),
            video_url: "https://example.com/v.m3u8".to_string(),
            referer: "https://miruro.cx/".to_string(),
            origin: "https://miruro.cx".to_string(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let args = build_mpv_args(
            Some(&cfg_dir),
            &log_file,
            &cand,
            Some("/tmp/sub.ass"),
            0.0,
            "--script-opts-append=ani_resume_key=al_21_ep_1",
            "--script-opts-append=ani_resume_dir=/tmp/profile/mpv/resume",
            Some("--script-opts-append=ani_session_file=/tmp/session_21.conf"),
            Some("--input-ipc-server=/tmp/e_ma_mpv_21.sock"),
            &[],
            &[],
            "One Piece Episode 1",
        );
        assert!(args.iter().any(|a| a == "--config-dir=/tmp/e_ma_mpv_cfg"));
        assert!(args.iter().any(|a| a == "--sub-fonts-dir=/tmp/e_ma_mpv_cfg/fonts"));
        assert!(args.iter().any(|a| a == "--script-opts-append=ani_resume_dir=/tmp/profile/mpv/resume"));
        assert!(args.iter().any(|a| a == "--script-opts-append=ani_resume_key=al_21_ep_1"));
        assert!(args.iter().any(|a| a == "--sub-file=/tmp/sub.ass"));
        assert!(args.iter().any(|a| a == &format!("--user-agent={DEFAULT_USER_AGENT}")));
        assert!(args.iter().any(|a| a == "--referrer=https://miruro.cx/"));
        assert!(args.iter().any(|a| a == "--http-header-fields=Origin: https://miruro.cx"));
        assert!(!args.iter().any(|a| a == "--demuxer-lavf-format=hls"));

        let vix_cand = StreamCandidate {
            quality: "720p".to_string(),
            server: "VixSrc".to_string(),
            video_url: "https://vixsrc.to/playlist/781675?type=video".to_string(),
            referer: "https://vixsrc.to/embed/781675".to_string(),
            origin: "https://vixsrc.to".to_string(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        assert!(!should_force_hls_demuxer(&vix_cand, None));
    }

    #[test]
    fn direct_mp4_supports_pause_range_resume_and_cancel_cleanup() {
        use std::net::TcpListener;
        use std::sync::atomic::AtomicUsize;

        let payload: Vec<u8> = (0..180_000).map(|i| (i % 251) as u8).collect();
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let req_count = Arc::new(AtomicUsize::new(0));
        let req_count_srv = Arc::clone(&req_count);
        let payload_srv = payload.clone();

        std::thread::spawn(move || {
            for stream_res in listener.incoming().take(3) {
                let Ok(mut stream) = stream_res else { break };
                let idx = req_count_srv.fetch_add(1, Ordering::SeqCst);
                let mut buf = [0u8; 2048];
                let n = stream.read(&mut buf).unwrap_or(0);
                let req_str = String::from_utf8_lossy(&buf[..n]);
                let start = req_str
                    .lines()
                    .find_map(|l| l.strip_prefix("Range: bytes=").or_else(|| l.strip_prefix("range: bytes=")))
                    .and_then(|r| r.split('-').next())
                    .and_then(|s| s.trim().parse::<usize>().ok())
                    .unwrap_or(0);

                let total = payload_srv.len();
                let slice = &payload_srv[start.min(total)..];
                let hdr = if start > 0 {
                    format!(
                        "HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Length: {}\r\nContent-Range: bytes {}-{}/{total}\r\nConnection: close\r\n\r\n",
                        slice.len(),
                        start,
                        total - 1
                    )
                } else {
                    format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: {total}\r\nConnection: close\r\n\r\n"
                    )
                };
                let _ = stream.write_all(hdr.as_bytes());
                if idx == 0 {
                    // Send first chunk slowly, then wait slightly so pause triggers mid-stream
                    let half = 65_536.min(slice.len());
                    let _ = stream.write_all(&slice[..half]);
                    let _ = stream.flush();
                    std::thread::sleep(Duration::from_millis(120));
                    let _ = stream.write_all(&slice[half..]);
                } else {
                    let _ = stream.write_all(slice);
                }
                let _ = stream.flush();
            }
        });

        let tmp = std::env::temp_dir().join(format!("e_ma_dl_resume_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();

        let anime = AnimeSearchResult {
            anime_id: "55:test-show:55".to_string(),
            anilist_id: "55".to_string(),
            miruro_id: "test-show".to_string(),
            mal_id: "55".to_string(),
            title: "Test Show".to_string(),
            english_title: None,
            romaji_title: None,
            format: None,
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/video.mp4"),
            referer: String::new(),
            origin: String::new(),
            is_hls: false,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let mut settings = AppSettings::default();
        settings.download_dir = tmp.to_string_lossy().into_owned();

        let part_dir = active_staging_root(&tmp).join("job_test_1");
        let control = DownloadControl::new(part_dir.clone());
        let ctl_pause = Arc::clone(&control);
        std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(35));
            ctl_pause.request_pause();
        });

        let first = download_episode_with_progress(
            &anime,
            "1",
            &cand,
            &ResolvedSubtitle::None,
            &settings,
            &control,
        );
        assert!(matches!(first, Err(DownloadFailure::Stopped(DownloadStopReason::Paused))));
        let part_file = part_dir.join("Episode 01.mp4.part");
        assert!(part_file.is_file());
        assert!(!tmp.join("Test Show").join("Season 1").join("Episode 01.mp4").exists());

        // Resume to completion
        control.clear_pause();
        let art = download_episode_with_progress(
            &anime,
            "1",
            &cand,
            &ResolvedSubtitle::None,
            &settings,
            &control,
        )
        .expect("resume should finish cleanly");
        assert_eq!(art.video_path, tmp.join("Test Show s1").join("Episode 01.mp4"));
        assert_eq!(std::fs::read(&art.video_path).unwrap(), payload);
        assert!(!part_dir.exists());

        // Cancel cleans up staged partial file
        let cancel_dir = active_staging_root(&tmp).join("job_test_2");
        let cancel_ctl = DownloadControl::new(cancel_dir.clone());
        std::fs::create_dir_all(&cancel_dir).unwrap();
        std::fs::write(cancel_dir.join("Episode 02.mp4.part"), b"partial").unwrap();
        cancel_ctl.request_cancel();
        assert!(!cancel_dir.exists());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn direct_mp4_follows_redirects_auto_resumes_dropped_connections_and_estimates_hls_size() {
        use std::io::{Read as _, Write as _};
        use std::net::TcpListener;
        use std::sync::atomic::AtomicUsize;

        let payload: Vec<u8> = (0..180_000u32).map(|i| (i % 251) as u8).collect();
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let payload_srv = payload.clone();
        let video_hits = Arc::new(AtomicUsize::new(0));
        let hits_srv = Arc::clone(&video_hits);

        std::thread::spawn(move || {
            for stream in listener.incoming().flatten() {
                let data = payload_srv.clone();
                let hits = Arc::clone(&hits_srv);
                std::thread::spawn(move || {
                    let mut stream = stream;
                    let mut req_buf = [0u8; 4096];
                    let n = stream.read(&mut req_buf).unwrap_or(0);
                    let req_str = String::from_utf8_lossy(&req_buf[..n]);
                    let first_line = req_str.lines().next().unwrap_or("");

                    if first_line.starts_with("GET /redirect.mp4") {
                        let resp = "HTTP/1.1 302 Found\r\nLocation: /video.mp4\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                        let _ = stream.write_all(resp.as_bytes());
                        return;
                    }

                    if first_line.starts_with("GET /playlist.m3u8") {
                        let m3u8 = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg1.ts\n#EXTINF:6.0,\nseg2.ts\n#EXT-X-ENDLIST\n";
                        let hdr = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                            m3u8.len(),
                            m3u8
                        );
                        let _ = stream.write_all(hdr.as_bytes());
                        return;
                    }

                    if first_line.starts_with("HEAD /seg1.ts") {
                        let _ = stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\nConnection: close\r\n\r\n");
                        return;
                    }
                    if first_line.starts_with("HEAD /seg2.ts") {
                        let _ = stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 1500000\r\nConnection: close\r\n\r\n");
                        return;
                    }

                    // /video.mp4: intentionally drop connection mid-stream on first GET to test Range retry!
                    let start = req_str
                        .lines()
                        .find_map(|l| {
                            let low = l.to_ascii_lowercase();
                            low.strip_prefix("range: bytes=")
                                .and_then(|r| r.split('-').next())
                                .and_then(|v| v.trim().parse::<usize>().ok())
                        })
                        .unwrap_or(0);

                    let attempt = hits.fetch_add(1, Ordering::SeqCst);
                    if start == 0 {
                        let hdr = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\n\r\n",
                            data.len()
                        );
                        let _ = stream.write_all(hdr.as_bytes());
                        let cut = if attempt == 0 { 60_000 } else { data.len() };
                        let _ = stream.write_all(&data[..cut]);
                        // Drop socket early on attempt 0
                    } else {
                        let slice = &data[start..];
                        let hdr = format!(
                            "HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\n\r\n",
                            start,
                            data.len() - 1,
                            data.len(),
                            slice.len()
                        );
                        let _ = stream.write_all(hdr.as_bytes());
                        let _ = stream.write_all(slice);
                    }
                });
            }
        });

        let tmp = std::env::temp_dir().join(format!("e_ma_resilience_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();

        let anime = AnimeSearchResult {
            anime_id: "77:my-show:77".to_string(),
            anilist_id: "77".to_string(),
            miruro_id: "my-show".to_string(),
            mal_id: "77".to_string(),
            title: "My Show Season 2".to_string(),
            english_title: None,
            romaji_title: None,
            format: Some("TV".to_string()),
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/redirect.mp4"),
            referer: String::new(),
            origin: String::new(),
            is_hls: false,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: "op:10.0-90.0".to_string(),
            user_agent: String::new(),
        };
        let mut settings = AppSettings::default();
        settings.download_dir = tmp.to_string_lossy().into_owned();
        let control = DownloadControl::new(active_staging_root(&tmp).join("job_resil"));

        let art = download_episode_with_progress(
            &anime,
            "3",
            &cand,
            &ResolvedSubtitle::None,
            &settings,
            &control,
        )
        .expect("redirect + mid-stream drop should auto-resume and finish");

        assert!(video_hits.load(Ordering::SeqCst) >= 2, "expected Range retry after early drop");
        assert_eq!(control.snapshot().total_bytes, Some(payload.len() as u64));
        assert_eq!(art.video_path, tmp.join("My Show s2").join("Episode 03.mp4"));
        assert_eq!(std::fs::read(&art.video_path).unwrap(), payload);
        assert_eq!(art.season_name, "Season 2");
        assert_eq!(art.skip_times, "op:10.0-90.0");

        // Verify HLS total segment size estimation
        let hls_cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/playlist.m3u8"),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        assert_eq!(estimate_hls_total_bytes(&hls_cand), Some(2_500_000));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn parses_ytdlp_and_ffmpeg_total_size_estimates() {
        // Explicit total_bytes
        assert_eq!(
            parse_ytdlp_progress_line("ANI_PROG:1048576|10485760|NA|524288.0|1|10"),
            Some((1_048_576, Some(10_485_760), 524_288.0))
        );
        // Fragment fallback when both total_bytes and total_bytes_estimate are NA
        assert_eq!(
            parse_ytdlp_progress_line("ANI_PROG:5000000|NA|NA|1250000.0|2|10"),
            Some((5_000_000, Some(25_000_000), 1_250_000.0))
        );
        // ffmpeg Duration parsing and total size estimation
        let dur = parse_ffmpeg_duration_us("  Duration: 00:24:00.50, start: 0.000000, bitrate: 1500 kb/s")
            .expect("should parse ffmpeg duration");
        assert_eq!(dur, 1_440_500_000);
        assert_eq!(parse_ffmpeg_duration_us("  Duration: N/A, bitrate: N/A"), None);
        assert_eq!(estimate_ffmpeg_total_bytes(25_000_000, 144_050_000, dur).unwrap(), 250_000_000);
    }

    #[test]
    fn offline_playback_candidate_preserves_skip_times_and_companion_subtitle() {
        let tmp = std::env::temp_dir().join(format!("e_ma_off_cand_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let vid = tmp.join("Episode 01.mp4");
        let sub = tmp.join("Episode 01.ass");
        std::fs::write(&vid, b"mp4").unwrap();
        std::fs::write(&sub, b"[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi").unwrap();

        let saved = SavedDownload {
            anime_id: "1:show:1".to_string(),
            anilist_id: "1".to_string(),
            title: "Show".to_string(),
            episode: "1".to_string(),
            video_path: vid.clone(),
            subtitle_path: None,
            downloaded_at: 10,
            file_size_bytes: 3,
            season_name: "Season 1".to_string(),
            skip_times: "op:85.0-175.0,ed:1300.0-1390.0".to_string(),
            duration_secs: Some(1420.0),
            mal_id: "1".to_string(),
            has_embedded_subtitle: false,
            ..Default::default()
        };
        let (cand, resolved_sub) = build_local_playback_candidate_and_sub(&saved);
        assert_eq!(cand.skip_times, "op:85.0-175.0,ed:1300.0-1390.0");
        assert_eq!(cand.server, "Saved on Device");
        assert!(matches!(resolved_sub, ResolvedSubtitle::LocalExternalArabic { .. }));
        assert_eq!(resolved_sub.as_player_arg().as_deref(), Some(sub.to_string_lossy().as_ref()));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn ffmpeg_args_omit_reconnect_at_eof_and_follow_master_m3u8_variant() {
        use std::io::{Read, Write};
        use std::net::TcpListener;

        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "krussdomi".to_string(),
            video_url: "https://hls.example.com/playlist.m3u8".to_string(),
            referer: "https://krussdomi.com/".to_string(),
            origin: "https://krussdomi.com".to_string(),
            is_hls: true,
            audio_url: "https://hls.example.com/audio.m3u8".to_string(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let args = build_ffmpeg_download_args(&cand, Path::new("/tmp/out.mp4.part"), "", true);
        assert!(!args.iter().any(|a| a == "-reconnect_at_eof"), "must not pass -reconnect_at_eof for HLS");
        assert!(args.windows(2).any(|w| w == ["-extension_picky", "0"]));
        let args_compat = build_ffmpeg_download_args(&cand, Path::new("/tmp/out.mp4.part"), "", false);
        assert!(!args_compat.iter().any(|a| a == "-extension_picky"));
        assert!(args.windows(2).any(|w| w == ["-reconnect", "1"]));
        assert!(args.windows(2).any(|w| w == ["-reconnect_streamed", "1"]));

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let srv = std::thread::spawn(move || {
            for _ in 0..8 {
                let Ok((mut s, _)) = listener.accept() else {
                    break;
                };
                let mut buf = [0u8; 2048];
                let n = s.read(&mut buf).unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let first = req.lines().next().unwrap_or("");
                if first.starts_with("GET /master.m3u8") {
                    let body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n/720p/media.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2500000\n/1080p/media.m3u8\n";
                    let hdr = format!("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
                    let _ = s.write_all(hdr.as_bytes());
                    let _ = s.write_all(body.as_bytes());
                } else if first.starts_with("GET /1080p/media.m3u8") {
                    let body = "#EXTM3U\n#EXTINF:6.0,\n/seg0.jpg\n#EXTINF:6.0,\n/seg1.jpg\n";
                    let hdr = format!("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
                    let _ = s.write_all(hdr.as_bytes());
                    let _ = s.write_all(body.as_bytes());
                } else if first.starts_with("HEAD /seg") {
                    let hdr = "HTTP/1.1 200 OK\r\nContent-Length: 4000000\r\nConnection: close\r\n\r\n";
                    let _ = s.write_all(hdr.as_bytes());
                } else if first.starts_with("HEAD /direct.mp4") {
                    let _ = s.write_all(b"HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                } else if first.starts_with("GET /direct.mp4") {
                    let hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/157286400\r\nContent-Length: 1\r\nConnection: close\r\n\r\n\0";
                    let _ = s.write_all(hdr.as_bytes());
                } else {
                    let _ = s.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                }
            }
        });

        let master_cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/master.m3u8"),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        assert_eq!(estimate_hls_total_bytes(&master_cand), Some(8_000_000));

        let mp4_cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/direct.mp4"),
            referer: String::new(),
            origin: String::new(),
            is_hls: false,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        assert_eq!(estimate_candidate_total_bytes(&mp4_cand), Some(157_286_400));
        drop(srv);
    }

    #[test]
    fn hls_parallel_parses_segments_resumes_from_cached_ts_and_skips_encrypted() {
        use std::io::{Read, Write};
        use std::net::TcpListener;

        // 1. Encrypted / discontinuity / init-map playlists must delegate cleanly to ffmpeg fallback (None)
        let enc_m3u8 = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n#EXTINF:6.0,\n0.ts\n#EXT-X-ENDLIST\n";
        assert!(parse_simple_hls_segments("https://x.com/p.m3u8", enc_m3u8).is_none());
        let vod_m3u8 = "#EXTM3U\n#EXTINF:6.0,\n//cdn.example.com/a.jpg\n#EXTINF:6.0,\n/b.jpg\n#EXT-X-ENDLIST\n";
        assert_eq!(
            parse_simple_hls_segments("https://x.com/sub/p.m3u8", vod_m3u8),
            Some(vec![
                "https://cdn.example.com/a.jpg".to_string(),
                "https://x.com/b.jpg".to_string(),
            ])
        );

        // 2. Concurrent segment download + pause + resume skips already completed segments
        let tmp = std::env::temp_dir().join(format!("e_ma_hls_par_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let seg0 = [0x47u8; 188 * 4];
        let seg1 = [0x47u8; 188 * 4];
        let seg0_hits = Arc::new(AtomicUsize::new(0));
        let seg0_hits_srv = Arc::clone(&seg0_hits);

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let srv = std::thread::spawn(move || {
            for _ in 0..8 {
                let Ok((mut s, _)) = listener.accept() else {
                    break;
                };
                let mut buf = [0u8; 2048];
                let n = s.read(&mut buf).unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let first = req.lines().next().unwrap_or("");
                if first.starts_with("GET /0.jpg") {
                    seg0_hits_srv.fetch_add(1, Ordering::SeqCst);
                    let hdr = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", seg0.len());
                    let _ = s.write_all(hdr.as_bytes());
                    let _ = s.write_all(&seg0);
                } else if first.starts_with("GET /1.jpg") {
                    let hdr = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", seg1.len());
                    let _ = s.write_all(hdr.as_bytes());
                    let _ = s.write_all(&seg1);
                } else {
                    let _ = s.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n");
                }
            }
        });

        // Pre-seed completed segment 0 as if prior run paused after finishing seg 0
        let segs_dir = tmp.join("hls_segs");
        std::fs::create_dir_all(&segs_dir).unwrap();
        let p0 = segs_dir.join("v_00000.ts");
        let p1 = segs_dir.join("v_00001.ts");
        std::fs::write(&p0, &seg0).unwrap();
        assert!(is_raw_streamable_segment(&p0));

        // Download only pending segment 1 via segment downloader
        let control = DownloadControl::new(tmp.clone());
        let live = Arc::new(AtomicU64::new(seg0.len() as u64));
        let agent = ureq::AgentBuilder::new().build();
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: format!("http://{addr}/p.m3u8"),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let dl1 = download_hls_segment_to_file(
            &agent,
            &format!("http://{addr}/1.jpg"),
            &cand,
            &p1,
            &control,
            control.current_generation(),
            &live,
            &|_| {},
        );
        assert!(dl1.is_ok());
        assert_eq!(seg0_hits.load(Ordering::SeqCst), 0, "cached seg0 must not be re-fetched");

        let merged = tmp.join("merged.ts");
        concat_segment_files_streaming(&[p0.clone(), p1.clone()], &merged).unwrap();
        assert_eq!(std::fs::metadata(&merged).unwrap().len(), (seg0.len() + seg1.len()) as u64);
        assert!(p0.exists() && p1.exists(), "segments preserved until mux succeeds");

        drop(srv);
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn hls_sampling_avoids_edge_segments_and_extrapolates_by_duration() {
        let indices = select_hls_sample_indices(120);
        assert_eq!(indices.len(), 7);
        assert!(!indices.contains(&0), "must skip segment 0 intro");
        assert!(!indices.contains(&119), "must skip trailing partial segment");

        // 19 segments * 4s + 1 trailing segment * 0.5s = 76.5s total.
        // Interior segments each 4_000_000 bytes for 4s (1 MB/s) -> total ~76.5 MB.
        let est = extrapolate_hls_total_bytes(
            0,
            &[(4_000_000, 4.0), (4_000_000, 4.0), (4_000_000, 4.0)],
            20,
            76.5,
        )
        .unwrap();
        assert_eq!(est, 76_500_000);
    }

    #[test]
    fn hls_estimator_supports_byterange_and_bandwidth_fallback_and_segment_counts() {
        let agent = crate::http::shared_probe_agent();
        let cand = StreamCandidate {
            quality: "1080p".to_string(),
            server: "local".to_string(),
            video_url: "https://example.com/master.m3u8".to_string(),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };

        // 1. EXT-X-BYTERANGE exact sum + EXT-X-MAP BYTERANGE
        let byterange_m3u8 = "\
#EXTM3U
#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"700@0\"
#EXTINF:4.0,
#EXT-X-BYTERANGE:100000@700
media.mp4
#EXTINF:4.0,
#EXT-X-BYTERANGE:150000
media.mp4
#EXT-X-ENDLIST
";
        assert_eq!(
            estimate_hls_playlist_bytes_from_text(
                agent,
                "https://example.com/media.m3u8",
                byterange_m3u8,
                Some(2_000_000),
                &cand,
            ),
            Some(250_700)
        );

        // 2. AVERAGE-BANDWIDTH / BANDWIDTH * total duration fallback when HEAD fails
        let no_head_m3u8 = "\
#EXTM3U
#EXTINF:10.0,
http://127.0.0.1:9/seg0.ts
#EXTINF:10.0,
http://127.0.0.1:9/seg1.ts
#EXT-X-ENDLIST
";
        // 800_000 bps * 20s / 8 = 2_000_000 bytes
        assert_eq!(
            estimate_hls_playlist_bytes_from_text(
                agent,
                "https://example.com/media.m3u8",
                no_head_m3u8,
                Some(800_000),
                &cand,
            ),
            Some(2_000_000)
        );

        // 3. Segment count telemetry on DownloadControl
        let ctl = DownloadControl::new(PathBuf::from("/tmp/ani_seg_test"));
        ctl.set_segment_progress(42, 140);
        let snap = ctl.snapshot();
        assert_eq!(snap.completed_segments, 42);
        assert_eq!(snap.total_segments, 140);
    }

    #[test]
    fn download_control_generation_isolation_and_measured_total_win() {
        let ctl = DownloadControl::new(PathBuf::from("/tmp/ani_ctl_test"));
        let gen1 = ctl.begin_generation();
        assert_eq!(gen1, 1);
        assert!(!ctl.should_stop_for_generation(gen1));

        // Rough heuristic populates total_bytes first
        ctl.set_progress(12_000_000, Some(450_000_000), 1_000_000.0);
        // Authoritative HLS probe arrives later and must replace the rough 450MB estimate
        ctl.set_measured_total(185_000_000);
        assert!(ctl.has_authoritative_total());
        assert_eq!(ctl.snapshot().total_bytes, Some(185_000_000));

        // Pausing then immediately resuming advances generation so old worker stops
        ctl.request_pause();
        assert!(ctl.should_stop_for_generation(gen1));
        let gen2 = ctl.begin_generation();
        assert_eq!(gen2, 2);
        assert!(!ctl.should_stop_for_generation(gen2));
        assert!(ctl.should_stop_for_generation(gen1));
    }

    #[test]
    fn master_playlist_extracts_highest_variant_and_matching_audio_rendition() {
        let master = "\
#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aac\",NAME=\"Japanese\",DEFAULT=NO,AUTOSELECT=YES,URI=\"audio_alt.m3u8\"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aac\",NAME=\"Main\",DEFAULT=YES,AUTOSELECT=YES,URI=\"/audio/main.m3u8\"
#EXT-X-STREAM-INF:BANDWIDTH=900000,AVERAGE-BANDWIDTH=800000,AUDIO=\"aac\"
720p/media.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2400000,AVERAGE-BANDWIDTH=2000000,AUDIO=\"aac\"
1080p/media.m3u8
";
        let (video_url, eff_bw, audio_url) =
            parse_hls_master_variant(master, "https://cdn.example.com/hls/master.m3u8").unwrap();
        assert_eq!(video_url, "https://cdn.example.com/hls/1080p/media.m3u8");
        assert_eq!(eff_bw, Some(2_000_000));
        assert_eq!(
            audio_url.as_deref(),
            Some("https://cdn.example.com/audio/main.m3u8")
        );
    }

    #[test]
    fn hls_meta_validation_keeps_matching_segments_and_clears_mismatched_ones() {
        let tmp = std::env::temp_dir().join(format!("e_ma_hls_meta_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();

        let seg = tmp.join("v_00000.ts");
        std::fs::write(&seg, b"seg0").unwrap();
        // Missing hls_meta.json -> clears stale segments before writing new metadata
        validate_or_init_hls_meta(&tmp, 12, 0).unwrap();
        assert!(!seg.exists(), "untracked stale segment must be cleared");

        std::fs::write(&seg, b"seg0_new").unwrap();
        // Matching (12, 0) -> preserves existing segment
        validate_or_init_hls_meta(&tmp, 12, 0).unwrap();
        assert!(seg.exists(), "matching segment must be preserved");

        // Mismatched (15, 1) -> clears stale segments from old stream
        validate_or_init_hls_meta(&tmp, 15, 1).unwrap();
        assert!(!seg.exists(), "mismatched segment must be cleared");

        let _ = std::fs::remove_dir_all(&tmp);
    }
}
