use crate::models::VERSION_NUMBER;
use anyhow::{Context, Result, anyhow, bail};
use serde::Deserialize;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

pub const GITHUB_LATEST_RELEASE_URL: &str =
    "https://api.github.com/repos/keera249/anigui/releases/latest";

#[derive(Debug, Clone)]
pub struct UpdateInfo {
    pub version: String,
    pub tag_name: String,
    pub notes: String,
    pub asset_name: String,
    pub download_url: String,
    pub asset_size: u64,
    pub is_installer: bool,
    pub is_mandatory: bool,
}

#[derive(Debug, Default)]
pub struct UpdateProgress {
    pub downloaded: AtomicU64,
    pub total: AtomicU64,
}

impl UpdateProgress {
    pub fn snapshot(&self) -> (u64, u64) {
        (
            self.downloaded.load(Ordering::Relaxed),
            self.total.load(Ordering::Relaxed),
        )
    }

    pub fn fraction(&self) -> f32 {
        let (dl, tot) = self.snapshot();
        if tot == 0 {
            0.0
        } else {
            (dl as f64 / tot as f64).clamp(0.0, 1.0) as f32
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
struct GitHubRelease {
    tag_name: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    body: String,
    #[serde(default)]
    assets: Vec<GitHubAsset>,
}

pub fn parse_changelog_lines(body: &str) -> Vec<(bool, String)> {
    let mut out = Vec::new();
    for line in body.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Some(rest) = trimmed.strip_prefix('#') {
            let heading = rest.trim_start_matches(['#', ' ']).trim();
            if !heading.is_empty() {
                out.push((true, heading.to_string()));
            }
        } else if let Some(rest) = trimmed.strip_prefix("- ").or_else(|| trimmed.strip_prefix("* ")) {
            let item = rest.trim();
            if !item.is_empty() {
                out.push((false, format!("• {item}")));
            }
        } else {
            out.push((false, trimmed.to_string()));
        }
    }
    out
}

#[derive(Debug, Clone, Deserialize)]
struct GitHubAsset {
    name: String,
    browser_download_url: String,
    #[serde(default)]
    size: u64,
}

pub fn parse_semver(raw: &str) -> Option<(u32, u32, u32)> {
    let clean = raw.trim().trim_start_matches(['v', 'V']);
    let core = clean.split('-').next().unwrap_or(clean);
    let mut parts = core.split('.');
    let major: u32 = parts.next()?.parse().ok()?;
    let minor: u32 = parts.next().unwrap_or("0").parse().ok()?;
    let patch: u32 = parts.next().unwrap_or("0").parse().ok()?;
    Some((major, minor, patch))
}

pub fn is_newer_version(remote: &str, current: &str) -> bool {
    match (parse_semver(remote), parse_semver(current)) {
        (Some(r), Some(c)) => r > c,
        _ => false,
    }
}

fn is_dir_writable(dir: &Path) -> bool {
    let probe = dir.join(format!(".e_ma_write_probe_{}", std::process::id()));
    match std::fs::write(&probe, b"ok") {
        Ok(()) => {
            let _ = std::fs::remove_file(&probe);
            true
        }
        Err(_) => false,
    }
}

fn is_current_exe_user_writable() -> bool {
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(is_dir_writable))
        .unwrap_or(false)
}

fn select_asset_for_platform(
    assets: &[GitHubAsset],
    is_windows: bool,
    exe_user_writable: bool,
) -> Option<(GitHubAsset, bool)> {
    if is_windows {
        if let Some(bin) = assets.iter().find(|a| {
            let n = a.name.to_ascii_lowercase();
            n.contains("windows") && n.ends_with(".exe") && !n.contains("setup")
        }) {
            return Some((bin.clone(), false));
        }
        if let Some(setup) = assets.iter().find(|a| {
            let n = a.name.to_ascii_lowercase();
            n.ends_with(".exe") && n.contains("setup")
        }) {
            return Some((setup.clone(), true));
        }
        None
    } else {
        let find_bin = || {
            assets.iter().find(|a| {
                let n = a.name.to_ascii_lowercase();
                n.contains("linux") && !n.ends_with(".deb") && !n.ends_with(".sha256")
            })
        };
        let find_deb = || {
            assets
                .iter()
                .find(|a| a.name.to_ascii_lowercase().ends_with(".deb"))
        };
        if exe_user_writable {
            if let Some(bin) = find_bin() {
                return Some((bin.clone(), false));
            }
            if let Some(deb) = find_deb() {
                return Some((deb.clone(), true));
            }
        } else {
            if let Some(deb) = find_deb() {
                return Some((deb.clone(), true));
            }
            if let Some(bin) = find_bin() {
                return Some((bin.clone(), false));
            }
        }
        None
    }
}

pub fn check_for_update() -> Result<Option<UpdateInfo>> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(12))
        .user_agent(&format!("e-ma-updater/{VERSION_NUMBER}"))
        .build();

    let resp = agent
        .get(GITHUB_LATEST_RELEASE_URL)
        .set("Accept", "application/vnd.github+json")
        .call()
        .map_err(|e| anyhow!("Update check failed: {e}"))?;
    let body = resp.into_string()?;
    let rel: GitHubRelease =
        serde_json::from_str(&body).context("Malformed GitHub release JSON")?;

    if !is_newer_version(&rel.tag_name, VERSION_NUMBER) {
        return Ok(None);
    }

    let (asset, is_installer) = select_asset_for_platform(
        &rel.assets,
        cfg!(windows),
        is_current_exe_user_writable(),
    )
    .ok_or_else(|| anyhow!("Release {} has no matching asset for this platform", rel.tag_name))?;

    let clean_ver = rel.tag_name.trim().trim_start_matches(['v', 'V']).to_string();
    let full_notes = rel.body.trim().to_string();
    let lower_tag = rel.tag_name.to_ascii_lowercase();
    let lower_name = rel.name.to_ascii_lowercase();
    let lower_body = full_notes.to_ascii_lowercase();
    let is_mandatory = [&lower_tag, &lower_name, &lower_body].iter().any(|s| {
        s.contains("[mandatory]") || s.contains("[required]")
    });

    Ok(Some(UpdateInfo {
        version: clean_ver,
        tag_name: rel.tag_name,
        notes: full_notes,
        asset_name: asset.name,
        download_url: asset.browser_download_url,
        asset_size: asset.size,
        is_installer,
        is_mandatory,
    }))
}

pub fn download_and_install_update(
    info: &UpdateInfo,
    progress: Arc<UpdateProgress>,
) -> Result<()> {
    let update_dir = std::env::temp_dir().join("e-ma-self-update");
    std::fs::create_dir_all(&update_dir)?;
    let safe_name: String = info
        .asset_name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let dest_path = update_dir.join(&safe_name);
    let tmp_path = update_dir.join(format!("{safe_name}.part"));

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(60))
        .user_agent(&format!("e-ma-updater/{VERSION_NUMBER}"))
        .build();

    let resp = agent
        .get(&info.download_url)
        .call()
        .map_err(|e| anyhow!("Download failed: {e}"))?;

    let content_len = resp
        .header("Content-Length")
        .and_then(|s| s.parse::<u64>().ok())
        .unwrap_or(info.asset_size);
    progress.total.store(content_len, Ordering::Relaxed);
    progress.downloaded.store(0, Ordering::Relaxed);

    let mut reader = resp.into_reader();
    let mut file = std::fs::File::create(&tmp_path)?;
    let mut buf = [0u8; 64 * 1024];
    let mut total_written: u64 = 0;
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n])?;
        total_written += n as u64;
        progress.downloaded.store(total_written, Ordering::Relaxed);
    }
    file.flush()?;
    drop(file);

    if total_written < 1024 {
        let _ = std::fs::remove_file(&tmp_path);
        bail!("Downloaded update file is unexpectedly small ({total_written} bytes)");
    }
    std::fs::rename(&tmp_path, &dest_path)?;

    apply_downloaded_update(&dest_path, info.is_installer, &update_dir)
}

#[cfg(not(windows))]
fn apply_downloaded_update(
    downloaded: &Path,
    is_installer: bool,
    work_dir: &Path,
) -> Result<()> {
    use std::os::unix::fs::PermissionsExt;

    let current_exe = std::env::current_exe().context("Could not determine current executable")?;
    let exe_parent = current_exe
        .parent()
        .ok_or_else(|| anyhow!("Invalid executable path"))?;

    if is_dir_writable(exe_parent) {
        let new_bin: PathBuf = if is_installer && downloaded.extension().and_then(|e| e.to_str()) == Some("deb") {
            let extract_dir = work_dir.join("deb_extract");
            let _ = std::fs::remove_dir_all(&extract_dir);
            std::fs::create_dir_all(&extract_dir)?;
            let status = Command::new("dpkg-deb")
                .arg("-x")
                .arg(downloaded)
                .arg(&extract_dir)
                .status()
                .context("Failed running dpkg-deb to extract update")?;
            if !status.success() {
                bail!("dpkg-deb failed extracting update package");
            }
            let extracted = if extract_dir.join("usr/bin/e-ma").is_file() {
                extract_dir.join("usr/bin/e-ma")
            } else {
                extract_dir.join("usr/bin/ani-gui")
            };
            if !extracted.is_file() {
                bail!("Extracted .deb did not contain usr/bin/e-ma");
            }
            extracted
        } else {
            downloaded.to_path_buf()
        };

        let staged = current_exe.with_extension("update.new");
        std::fs::copy(&new_bin, &staged)?;
        std::fs::set_permissions(&staged, std::fs::Permissions::from_mode(0o755))?;
        std::fs::rename(&staged, &current_exe)?;

        let _ = Command::new(&current_exe).spawn();
        return Ok(());
    }

    // System-wide install (e.g. /usr/bin/e-ma via .deb): elevate via pkexec
    if is_installer && downloaded.extension().and_then(|e| e.to_str()) == Some("deb") {
        let status = Command::new("pkexec")
            .args(["dpkg", "-i"])
            .arg(downloaded)
            .status()
            .context("Failed launching pkexec to install .deb update")?;
        if !status.success() {
            bail!("Package installation was cancelled or failed");
        }
        let _ = Command::new(&current_exe).spawn();
        return Ok(());
    }

    let status = Command::new("pkexec")
        .args(["install", "-Dm755"])
        .arg(downloaded)
        .arg(&current_exe)
        .status()
        .context("Failed launching pkexec to install binary update")?;
    if !status.success() {
        bail!("Binary update installation was cancelled or failed");
    }
    let _ = Command::new(&current_exe).spawn();
    Ok(())
}

#[cfg(windows)]
fn apply_downloaded_update(
    downloaded: &Path,
    is_installer: bool,
    work_dir: &Path,
) -> Result<()> {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x08000000;

    let current_exe = std::env::current_exe().context("Could not determine current executable")?;
    let exe_parent = current_exe
        .parent()
        .ok_or_else(|| anyhow!("Invalid executable path"))?;
    let pid = std::process::id();
    let script_path = work_dir.join("apply-update.ps1");

    let esc = |p: &Path| p.to_string_lossy().replace('\'', "''");
    let dl_s = esc(downloaded);
    let exe_s = esc(&current_exe);

    if is_installer {
        // Run NSIS installer silently (/S) after current process exits, then relaunch e-ma.exe
        let ps = format!(
            "Start-Sleep -Milliseconds 1200\n\
             try {{ Wait-Process -Id {pid} -Timeout 15 -ErrorAction SilentlyContinue }} catch {{}}\n\
             $p = Start-Process -FilePath '{dl_s}' -ArgumentList '/S' -PassThru -Wait\n\
             if ($p.ExitCode -eq 0 -and (Test-Path '{exe_s}')) {{ Start-Process -FilePath '{exe_s}' }}\n"
        );
        std::fs::write(&script_path, ps)?;
        Command::new("powershell")
            .args([
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-WindowStyle",
                "Hidden",
                "-File",
            ])
            .arg(&script_path)
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .context("Failed launching Windows update installer")?;
        return Ok(());
    }

    // Standalone e-ma.exe self-replacement
    let ps = format!(
        "Start-Sleep -Milliseconds 1000\n\
         try {{ Wait-Process -Id {pid} -Timeout 15 -ErrorAction SilentlyContinue }} catch {{}}\n\
         Copy-Item -LiteralPath '{dl_s}' -Destination '{exe_s}' -Force\n\
         Start-Process -FilePath '{exe_s}'\n"
    );
    std::fs::write(&script_path, ps)?;

    if is_dir_writable(exe_parent) {
        Command::new("powershell")
            .args([
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-WindowStyle",
                "Hidden",
                "-File",
            ])
            .arg(&script_path)
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .context("Failed launching Windows self-updater")?;
    } else {
        // Install dir (e.g. C:\Program Files\E-MA) requires a single UAC prompt
        let sp_s = esc(&script_path);
        let elevate = format!(
            "Start-Process -FilePath 'powershell.exe' -Verb RunAs -WindowStyle Hidden -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File','{sp_s}'"
        );
        Command::new("powershell")
            .args(["-NoProfile", "-WindowStyle", "Hidden", "-Command", &elevate])
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .context("Failed launching elevated Windows self-updater")?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compares_semver_versions_cleanly() {
        assert_eq!(parse_semver("v5.3.0"), Some((5, 3, 0)));
        assert_eq!(parse_semver("5.2.1-beta"), Some((5, 2, 1)));
        assert!(is_newer_version("v5.3.0", "5.2.0"));
        assert!(is_newer_version("v5.2.1", "5.2.0"));
        assert!(is_newer_version("6.0.0", "5.9.9"));
        assert!(!is_newer_version("v5.3.0", "5.3.0"));
        assert!(!is_newer_version("v5.2.0", "5.3.0"));
    }

    #[test]
    fn selects_best_asset_per_platform() {
        let assets = vec![
            GitHubAsset {
                name: "e-ma_5.3.0_amd64.deb".to_string(),
                browser_download_url: "https://example.com/app.deb".to_string(),
                size: 8_000_000,
            },
            GitHubAsset {
                name: "e-ma-linux-x86_64".to_string(),
                browser_download_url: "https://example.com/linux".to_string(),
                size: 12_000_000,
            },
            GitHubAsset {
                name: "E-MA-Setup-5.3.0.exe".to_string(),
                browser_download_url: "https://example.com/setup.exe".to_string(),
                size: 97_000_000,
            },
            GitHubAsset {
                name: "e-ma-windows-x86_64.exe".to_string(),
                browser_download_url: "https://example.com/win.exe".to_string(),
                size: 12_000_000,
            },
        ];

        // Linux user-writable prefers standalone binary
        let (a, is_inst) = select_asset_for_platform(&assets, false, true).unwrap();
        assert_eq!(a.name, "e-ma-linux-x86_64");
        assert!(!is_inst);

        // Linux system-installed prefers .deb
        let (a, is_inst) = select_asset_for_platform(&assets, false, false).unwrap();
        assert_eq!(a.name, "e-ma_5.3.0_amd64.deb");
        assert!(is_inst);

        // Windows prefers fast standalone exe over 97MB setup
        let (a, is_inst) = select_asset_for_platform(&assets, true, false).unwrap();
        assert_eq!(a.name, "e-ma-windows-x86_64.exe");
        assert!(!is_inst);
    }
}
