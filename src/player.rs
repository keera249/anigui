use crate::downloads::{
    SavedDownload, active_staging_root, cleanup_staging_dir, find_companion_subtitle,
    sanitize_filename,
};
use crate::history::{hist_dir, resume_dir, update_history};
use crate::http::{hide_console_on_windows, http_get_bytes, http_get_text, which_binary};
use crate::miruro::{extract_anilist_id, extract_mal_id};
use crate::models::{
    AnimeSearchResult, AppSettings, DEFAULT_USER_AGENT, PlayerKind, RawSubtitleRef,
    ResolvedSubtitle, StreamCandidate,
};
use crate::mpv_config::ensure_managed_mpv_config;
use anyhow::{Context, Result, bail};
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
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
    let body = format!(
        "anime_id={}\n\
         al_id={al_id}\n\
         mal_id={mal_id}\n\
         anime_title={clean_title}\n\
         ep_no={ep_no}\n\
         ep_list={ep_csv}\n\
         quality={}\n\
         mode={}\n\
         skip_times={}\n\
         ani_cli_bin={bin_path}\n",
        anime.anime_id,
        settings.quality,
        settings.mode.as_str(),
        candidate.skip_times,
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
        PathBuf::from(format!(r"\\.\pipe\ani_gui_mpv_{al_id}"))
    }
    #[cfg(not(windows))]
    {
        std::env::temp_dir().join(format!("ani_gui_mpv_{al_id}.sock"))
    }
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
    use std::io::Write;
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });

    let mut stream = None;
    for _ in 0..40 {
        if let Ok(s) = connect_mpv_ipc(&sock_path, 800) {
            stream = Some(s);
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(125));
    }
    let mut stream =
        stream.with_context(|| format!("Timed out waiting for mpv IPC at {}", sock_path.display()))?;

    let cmd = serde_json::json!({ "command": ["sub-add", subtitle_path_or_url, "select"] });
    writeln!(stream, "{}", cmd)?;
    let _ = stream.flush();
    Ok(())
}

pub fn is_mpv_ipc_alive(anilist_id: &str) -> bool {
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id });
    connect_mpv_ipc(&sock_path, 250).is_ok()
}

fn send_mpv_sub_delay_command(
    anilist_id: &str,
    command: serde_json::Value,
    fallback: f64,
) -> Result<f64> {
    use std::io::{BufRead, BufReader, Write};
    let al_id = extract_anilist_id(anilist_id);
    let sock_path = mpv_ipc_socket_path(al_id);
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

    let chap_file = std::env::temp_dir().join(format!("ani_gui_chapters_{mal_id}_{ep_no}.ffmeta"));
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
    let media_title = format!("{} Episode {}", anime.title, ep_no);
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
    let ipc_opt = format!(
        "--input-ipc-server={}",
        mpv_ipc_socket_path(if al_id.is_empty() { "local" } else { al_id }).display()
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
    let extra_flags: Vec<String> = settings
        .player_extra_flags
        .split_whitespace()
        .map(String::from)
        .collect();

    let rdir = resume_dir();
    let _ = std::fs::create_dir_all(&rdir);
    let resume_dir_opt = format!("--script-opts-append=ani_resume_dir={}", rdir.display());
    let managed_mpv_dir = ensure_managed_mpv_config().ok();

    let sub_delay_secs = if settings.auto_sub_sync {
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
            if !candidate.referer.is_empty() {
                c.arg(format!("--referrer={}", candidate.referer));
            }
            if !candidate.origin.is_empty() {
                c.arg(format!("--http-header-fields=Origin: {}", candidate.origin));
            }
            if candidate.is_hls && sub_arg.is_none() {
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
        "--hr-seek-framedrop=no".to_string(),
        "--framedrop=vo".to_string(),
        "--demuxer-lavf-o=http_persistent=1".to_string(),
        "--stream-lavf-o=reconnect=1,reconnect_streamed=1,reconnect_delay_max=4,reconnect_on_http_error=429".to_string(),
        format!("--log-file={}", log_file.display()),
    ]);
    if !candidate.referer.is_empty() {
        args.push(format!("--referrer={}", candidate.referer));
    }
    if !candidate.origin.is_empty() {
        args.push(format!("--http-header-fields=Origin: {}", candidate.origin));
    }
    if candidate.is_hls && sub_arg.is_none() {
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
        skip_times: String::new(),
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
    pub progress: Mutex<DownloadProgressSnapshot>,
    child_process: Mutex<Option<Child>>,
}

impl DownloadControl {
    pub fn new(part_dir: PathBuf) -> Arc<Self> {
        Arc::new(Self {
            part_dir,
            pause_requested: AtomicBool::new(false),
            cancel_requested: AtomicBool::new(false),
            progress: Mutex::new(DownloadProgressSnapshot::default()),
            child_process: Mutex::new(None),
        })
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
            if total.is_some() {
                g.total_bytes = total;
            }
            g.speed_bytes_per_sec = speed;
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

    pub fn request_cancel(&self) {
        self.cancel_requested.store(true, Ordering::SeqCst);
        self.kill_active_child();
        cleanup_staging_dir(&self.part_dir);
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
            None
        }
        ResolvedSubtitle::None => None,
    }
}

fn finalize_staged_download(
    part_dir: &Path,
    staged_video: &Path,
    staged_sub: Option<&Path>,
    dl_dir: &Path,
    safe_name: &str,
) -> Result<DownloadArtifact> {
    let meta = std::fs::metadata(staged_video)
        .with_context(|| format!("Staged download missing at {}", staged_video.display()))?;
    if meta.len() == 0 {
        bail!("Downloaded video file is empty (0 bytes)");
    }
    let out_mp4 = dl_dir.join(format!("{safe_name}.mp4"));
    move_file_verified(staged_video, &out_mp4)?;

    let mut final_sub = None;
    if let Some(sub_src) = staged_sub.filter(|p| p.is_file()) {
        let ext = sub_src.extension().and_then(|e| e.to_str()).unwrap_or("vtt");
        let dest_sub = dl_dir.join(format!("{safe_name}.{ext}"));
        if move_file_verified(sub_src, &dest_sub).is_ok() {
            final_sub = Some(dest_sub);
        }
    }
    cleanup_staging_dir(part_dir);

    Ok(DownloadArtifact {
        subtitle_path: final_sub.or_else(|| find_companion_subtitle(&out_mp4)),
        video_path: out_mp4,
    })
}

fn parse_content_range_total(header_val: &str) -> Option<u64> {
    let (_, total_str) = header_val.rsplit_once('/')?;
    total_str.trim().parse::<u64>().ok()
}

fn download_direct_mp4_resumable(
    candidate: &StreamCandidate,
    part_mp4: &Path,
    control: &DownloadControl,
) -> std::result::Result<(), DownloadFailure> {
    let mut existing_bytes = std::fs::metadata(part_mp4).map(|m| m.len()).unwrap_or(0);
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(12))
        .timeout_read(Duration::from_secs(20))
        .user_agent(DEFAULT_USER_AGENT)
        .build();

    let mut req = agent.get(&candidate.video_url);
    if !candidate.referer.is_empty() {
        req = req.set("Referer", &candidate.referer);
    }
    if !candidate.origin.is_empty() {
        req = req.set("Origin", &candidate.origin);
    }
    if existing_bytes > 0 {
        req = req.set("Range", &format!("bytes={existing_bytes}-"));
    }

    let resp = match req.call() {
        Ok(r) => r,
        Err(ureq::Error::Status(416, _)) if existing_bytes > 0 => {
            // Range unsatisfied (either complete or file changed) -> restart from 0
            existing_bytes = 0;
            let _ = std::fs::remove_file(part_mp4);
            let mut retry_req = agent.get(&candidate.video_url);
            if !candidate.referer.is_empty() {
                retry_req = retry_req.set("Referer", &candidate.referer);
            }
            if !candidate.origin.is_empty() {
                retry_req = retry_req.set("Origin", &candidate.origin);
            }
            retry_req
                .call()
                .map_err(|e| DownloadFailure::Error(format!("Direct HTTP failed: {e}")))?
        }
        Err(e) => return Err(DownloadFailure::Error(format!("Direct HTTP failed: {e}"))),
    };

    let status = resp.status();
    if status == 200 && existing_bytes > 0 {
        // Server ignored Range and sent from byte 0
        existing_bytes = 0;
    }

    let content_type = resp.header("Content-Type").unwrap_or("").to_ascii_lowercase();
    if content_type.contains("text/html") || content_type.contains("mpegurl") {
        return Err(DownloadFailure::Error("Stream is not direct video".to_string()));
    }

    let total_bytes = if status == 206 {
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

    if existing_bytes > 0 && total_bytes == Some(existing_bytes) {
        control.set_progress(existing_bytes, total_bytes, 0.0);
        return Ok(());
    }

    let mut file = if existing_bytes > 0 && status == 206 {
        std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(part_mp4)
            .map_err(|e| DownloadFailure::Error(format!("Failed opening part file: {e}")))?
    } else {
        std::fs::File::create(part_mp4)
            .map_err(|e| DownloadFailure::Error(format!("Failed creating part file: {e}")))?
    };

    let mut downloaded = existing_bytes;
    control.set_progress(downloaded, total_bytes, 0.0);

    let mut reader = resp.into_reader();
    let mut buf = [0u8; 65_536];
    let mut win_start = Instant::now();
    let mut win_bytes = 0u64;
    let mut smoothed_speed = 0.0_f64;

    loop {
        if control.is_cancelled() {
            drop(file);
            cleanup_staging_dir(&control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if control.is_paused() {
            let _ = file.flush();
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }

        match reader.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                file.write_all(&buf[..n])
                    .map_err(|e| DownloadFailure::Error(format!("Disk write error: {e}")))?;
                downloaded += n as u64;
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
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(e) => {
                if control.is_cancelled() {
                    drop(file);
                    cleanup_staging_dir(&control.part_dir);
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                }
                if control.is_paused() {
                    let _ = file.flush();
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
                }
                return Err(DownloadFailure::Error(format!("Stream read error: {e}")));
            }
        }
    }

    file.flush()
        .map_err(|e| DownloadFailure::Error(format!("Flush failed: {e}")))?;
    control.set_progress(downloaded, total_bytes.or(Some(downloaded)), 0.0);
    Ok(())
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

    let dl_dir = Path::new(&settings.download_dir);
    std::fs::create_dir_all(dl_dir)
        .map_err(|e| DownloadFailure::Error(format!("Failed creating download dir: {e}")))?;
    std::fs::create_dir_all(&control.part_dir)
        .map_err(|e| DownloadFailure::Error(format!("Failed creating staging dir: {e}")))?;

    let safe_name = sanitize_filename(&format!("{} Episode {}", anime.title, ep_no));
    let staged_sub = stage_subtitle_in(&control.part_dir, &safe_name, candidate, resolved_sub);

    // 1. Direct MP4 stream: pure-Rust chunked HTTP download with exact byte Range pause/resume
    if !candidate.is_hls && candidate.audio_url.is_empty() {
        let part_mp4 = control.part_dir.join(format!("{safe_name}.mp4.part"));
        match download_direct_mp4_resumable(candidate, &part_mp4, control) {
            Ok(()) => {
                return finalize_staged_download(
                    &control.part_dir,
                    &part_mp4,
                    staged_sub.as_deref(),
                    dl_dir,
                    &safe_name,
                )
                .map_err(|e| DownloadFailure::Error(e.to_string()));
            }
            Err(DownloadFailure::Stopped(reason)) => return Err(DownloadFailure::Stopped(reason)),
            Err(DownloadFailure::Error(_)) => {
                // Fall through to yt-dlp / ffmpeg if CDN blocks ureq TLS fingerprint
            }
        }
    }

    let ytdlp_bin = which_binary("yt-dlp");
    let ffmpeg_bin = which_binary("ffmpeg");

    // 2. HLS / single-stream via yt-dlp staged inside part_dir with live progress + `-c` resume
    if (candidate.audio_url.is_empty() || ffmpeg_bin.is_none())
        && let Some(ref ytdlp_path) = ytdlp_bin
    {
        let staged_mp4 = control.part_dir.join(format!("{safe_name}.mp4"));
        let tmp_sub_dir = control.part_dir.join("tmp");
        let _ = std::fs::create_dir_all(&tmp_sub_dir);

        let mut cmd = Command::new(ytdlp_path);
        hide_console_on_windows(&mut cmd);
        if let Some(ref ff) = ffmpeg_bin {
            if let Some(ff_dir) = ff.parent() {
                cmd.arg("--ffmpeg-location").arg(ff_dir);
            }
        }
        if !candidate.referer.is_empty() {
            cmd.arg("--referer").arg(&candidate.referer);
        }
        if !candidate.origin.is_empty() {
            cmd.arg("--add-header")
                .arg(format!("Origin: {}", candidate.origin));
        }
        cmd.arg(&candidate.video_url)
            .args([
                "--continue",
                "--part",
                "--newline",
                "--progress",
                "--progress-template",
                "download:ANI_PROG:%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.fragment_index)s|%(progress.fragment_count)s",
                "--no-skip-unavailable-fragments",
                "--fragment-retries",
                "infinite",
                "-N",
                "16",
                "-P",
            ])
            .arg(&control.part_dir)
            .arg("-P")
            .arg(format!("temp:{}", tmp_sub_dir.display()))
            .arg("-o")
            .arg(format!("{safe_name}.mp4"));
        for ef in settings.player_extra_flags.split_whitespace() {
            cmd.arg(ef);
        }
        cmd.stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::null());

        let mut child = cmd
            .spawn()
            .map_err(|e| DownloadFailure::Error(format!("Failed running yt-dlp: {e}")))?;
        let stdout = child.stdout.take();
        control.set_child(Some(child));

        if let Some(out) = stdout {
            let reader = BufReader::new(out);
            for line in reader.lines().map_while(Result::ok) {
                if control.is_cancelled() || control.is_paused() {
                    break;
                }
                if let Some((dl, tot, spd)) = parse_ytdlp_progress_line(&line) {
                    control.set_progress(dl, tot, spd);
                }
            }
        }

        let status = {
            let mut guard = control.child_process.lock().unwrap();
            if let Some(mut ch) = guard.take() {
                ch.wait().ok()
            } else {
                None
            }
        };

        if control.is_cancelled() {
            cleanup_staging_dir(&control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if control.is_paused() {
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if status.is_some_and(|s| s.success()) && staged_mp4.is_file() {
            if let Ok(meta) = std::fs::metadata(&staged_mp4) {
                control.set_progress(meta.len(), Some(meta.len()), 0.0);
            }
            return finalize_staged_download(
                &control.part_dir,
                &staged_mp4,
                staged_sub.as_deref(),
                dl_dir,
                &safe_name,
            )
            .map_err(|e| DownloadFailure::Error(e.to_string()));
        }
    }

    // 3. Separate audio/video or ffmpeg fallback staged to .mp4.part inside part_dir
    if let Some(ref ffmpeg_path) = ffmpeg_bin {
        let part_mp4 = control.part_dir.join(format!("{safe_name}.mp4.part"));
        let _ = std::fs::remove_file(&part_mp4);

        let mut cmd = Command::new(ffmpeg_path);
        hide_console_on_windows(&mut cmd);
        cmd.arg("-y");
        if candidate.is_hls {
            cmd.args(["-extension_picky", "0"]);
        }
        let origin_hdr = if candidate.origin.is_empty() {
            String::new()
        } else {
            format!("Origin: {}\r\n", candidate.origin)
        };
        if !candidate.referer.is_empty() {
            cmd.args(["-referer", &candidate.referer]);
        }
        if !origin_hdr.is_empty() {
            cmd.args(["-headers", &origin_hdr]);
        }
        cmd.args([
            "-loglevel",
            "info",
            "-nostats",
            "-progress",
            "pipe:1",
            "-i",
            &candidate.video_url,
        ]);
        if !candidate.audio_url.is_empty() {
            cmd.args(["-extension_picky", "0"]);
            if !candidate.referer.is_empty() {
                cmd.args(["-referer", &candidate.referer]);
            }
            if !origin_hdr.is_empty() {
                cmd.args(["-headers", &origin_hdr]);
            }
            cmd.args(["-i", &candidate.audio_url]);
        }
        cmd.args(["-c", "copy", "-f", "mp4"]).arg(&part_mp4);
        for ef in settings.player_extra_flags.split_whitespace() {
            cmd.arg(ef);
        }
        cmd.stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        let mut child = cmd
            .spawn()
            .map_err(|e| DownloadFailure::Error(format!("Failed running ffmpeg: {e}")))?;
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();
        control.set_child(Some(child));

        let duration_us = Arc::new(AtomicU64::new(0));
        let duration_us_err = Arc::clone(&duration_us);
        let err_handle = stderr.map(|err_pipe| {
            std::thread::spawn(move || {
                let reader = BufReader::new(err_pipe);
                for line in reader.lines().map_while(Result::ok) {
                    if let Some(dur) = parse_ffmpeg_duration_us(&line) {
                        duration_us_err.fetch_max(dur, Ordering::Relaxed);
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
                if control.is_cancelled() || control.is_paused() {
                    break;
                }
                let trimmed = line.trim();
                if let Some(val) = trimmed.strip_prefix("total_size=") {
                    if let Ok(sz) = val.trim().parse::<u64>() {
                        last_sz = Some(sz);
                    }
                } else if let Some(val) = trimmed.strip_prefix("out_time_us=") {
                    if let Ok(us) = val.trim().parse::<u64>() {
                        last_out_time_us = us;
                    }
                } else if trimmed.starts_with("progress=") {
                    let sz = last_sz.or_else(|| std::fs::metadata(&part_mp4).ok().map(|m| m.len()));
                    if let Some(sz) = sz {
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
                            let est_total = estimate_ffmpeg_total_bytes(sz, last_out_time_us, dur);
                            control.set_progress(sz, est_total, smoothed_speed);
                        }
                    }
                }
            }
        }

        if let Some(h) = err_handle {
            let _ = h.join();
        }

        let status = {
            let mut guard = control.child_process.lock().unwrap();
            if let Some(mut ch) = guard.take() {
                ch.wait().ok()
            } else {
                None
            }
        };

        if control.is_cancelled() {
            cleanup_staging_dir(&control.part_dir);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
        }
        if control.is_paused() {
            let _ = std::fs::remove_file(&part_mp4);
            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
        }
        if status.is_some_and(|s| s.success()) && part_mp4.is_file() {
            if let Ok(meta) = std::fs::metadata(&part_mp4) {
                control.set_progress(meta.len(), Some(meta.len()), 0.0);
            }
            return finalize_staged_download(
                &control.part_dir,
                &part_mp4,
                staged_sub.as_deref(),
                dl_dir,
                &safe_name,
            )
            .map_err(|e| DownloadFailure::Error(e.to_string()));
        }
        return Err(DownloadFailure::Error(format!(
            "ffmpeg download exited with status {:?}",
            status.and_then(|s| s.code())
        )));
    }

    Err(DownloadFailure::Error(
        "Neither yt-dlp nor ffmpeg found on PATH".to_string(),
    ))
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
        let tmp = std::env::temp_dir().join(format!("ani_gui_sess_test_{}", std::process::id()));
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
        let cfg_dir = PathBuf::from("/tmp/ani_gui_mpv_cfg");
        let log_file = PathBuf::from("/tmp/ani_gui_mpv.log");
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
            Some("--input-ipc-server=/tmp/ani_gui_mpv_21.sock"),
            &[],
            &[],
            "One Piece Episode 1",
        );
        assert!(args.iter().any(|a| a == "--config-dir=/tmp/ani_gui_mpv_cfg"));
        assert!(args.iter().any(|a| a == "--sub-fonts-dir=/tmp/ani_gui_mpv_cfg/fonts"));
        assert!(args.iter().any(|a| a == "--script-opts-append=ani_resume_dir=/tmp/profile/mpv/resume"));
        assert!(args.iter().any(|a| a == "--script-opts-append=ani_resume_key=al_21_ep_1"));
        assert!(args.iter().any(|a| a == "--sub-file=/tmp/sub.ass"));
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

        let tmp = std::env::temp_dir().join(format!("ani_gui_dl_resume_{}", std::process::id()));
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
        let part_file = part_dir.join("Test Show Episode 1.mp4.part");
        assert!(part_file.is_file());
        assert!(!tmp.join("Test Show Episode 1.mp4").exists());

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
        assert_eq!(std::fs::read(&art.video_path).unwrap(), payload);
        assert!(!part_dir.exists());

        // Cancel cleans up staged partial file
        let cancel_dir = active_staging_root(&tmp).join("job_test_2");
        let cancel_ctl = DownloadControl::new(cancel_dir.clone());
        std::fs::create_dir_all(&cancel_dir).unwrap();
        std::fs::write(cancel_dir.join("Test Show Episode 2.mp4.part"), b"partial").unwrap();
        cancel_ctl.request_cancel();
        assert!(!cancel_dir.exists());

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
        let est = estimate_ffmpeg_total_bytes(25_000_000, 144_050_000, dur).unwrap();
        assert_eq!(est, 250_000_000);
    }
}
