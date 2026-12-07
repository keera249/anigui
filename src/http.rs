use crate::models::DEFAULT_USER_AGENT;
use anyhow::{Context, Result, anyhow, bail};
use std::io::Read;
use std::path::PathBuf;
use std::process::Command;
use std::sync::OnceLock;
use std::time::Duration;

static IMPERSONATE_CURL: OnceLock<Option<String>> = OnceLock::new();
static SHARED_DOWNLOAD_AGENT: OnceLock<ureq::Agent> = OnceLock::new();
static SHARED_PROBE_AGENT: OnceLock<ureq::Agent> = OnceLock::new();

pub fn shared_download_agent() -> &'static ureq::Agent {
    SHARED_DOWNLOAD_AGENT.get_or_init(|| {
        ureq::AgentBuilder::new()
            .redirects(8)
            .max_idle_connections(32)
            .max_idle_connections_per_host(12)
            .timeout_connect(Duration::from_secs(15))
            .timeout_read(Duration::from_secs(30))
            .user_agent(DEFAULT_USER_AGENT)
            .build()
    })
}

pub fn shared_probe_agent() -> &'static ureq::Agent {
    SHARED_PROBE_AGENT.get_or_init(|| {
        ureq::AgentBuilder::new()
            .redirects(8)
            .max_idle_connections(24)
            .max_idle_connections_per_host(12)
            .timeout_connect(Duration::from_secs(4))
            .timeout_read(Duration::from_secs(5))
            .user_agent(DEFAULT_USER_AGENT)
            .build()
    })
}

fn detect_impersonate_curl() -> Option<String> {
    let candidates = [
        "curl_firefox135",
        "curl_chrome136",
        "curl_chrome116",
        "curl_ff117",
    ];
    for bin in candidates {
        if which_binary(bin).is_some() {
            return Some(bin.to_string());
        }
    }
    None
}

pub fn which_binary(name: &str) -> Option<PathBuf> {
    if name.contains('/') || name.contains('\\') {
        let p = PathBuf::from(name);
        return p.is_file().then_some(p);
    }

    #[cfg(windows)]
    let candidate_names: Vec<String> = if name.ends_with(".exe")
        || name.ends_with(".cmd")
        || name.ends_with(".bat")
    {
        vec![name.to_string()]
    } else {
        vec![
            format!("{name}.exe"),
            format!("{name}.cmd"),
            format!("{name}.bat"),
            name.to_string(),
        ]
    };
    #[cfg(not(windows))]
    let candidate_names: Vec<String> = vec![name.to_string()];

    // Check bundled binaries next to ani-gui executable (and ../bin or ./bin) first
    if let Ok(exe) = std::env::current_exe() {
        if let Some(exe_dir) = exe.parent() {
            for dir in [exe_dir.to_path_buf(), exe_dir.join("bin")] {
                for cand in &candidate_names {
                    let full = dir.join(cand);
                    if full.is_file() {
                        return Some(full);
                    }
                }
            }
        }
    }

    let path_var = std::env::var_os("PATH")?;
    for dir in std::env::split_paths(&path_var) {
        for cand in &candidate_names {
            let full = dir.join(cand);
            if full.is_file() {
                return Some(full);
            }
        }
    }
    None
}

fn check_cloudflare(body: &str, used_impersonate: bool) -> Result<()> {
    let lower = body.to_ascii_lowercase();
    if lower.contains("<title>just a moment") {
        if !used_impersonate {
            bail!("Blocked by cloudflare. Try installing curl-impersonate");
        }
        bail!("Blocked by cloudflare.");
    }
    Ok(())
}

/// Performs an HTTP GET replicating `miruro_curl` from edited `ani-cli`:
/// uses `curl-impersonate` if installed (to avoid Cloudflare TLS blocks), otherwise `ureq`.
pub fn http_get_text(url: &str, headers: &[(&str, &str)], timeout_secs: u64) -> Result<String> {
    let bytes = http_get_bytes(url, headers, timeout_secs)?;
    let text = String::from_utf8_lossy(&bytes).into_owned();
    let used_impersonate = IMPERSONATE_CURL.get_or_init(detect_impersonate_curl).is_some();
    check_cloudflare(&text, used_impersonate)?;
    Ok(text)
}

pub fn http_get_bytes(url: &str, headers: &[(&str, &str)], timeout_secs: u64) -> Result<Vec<u8>> {
    if let Some(curl_bin) = IMPERSONATE_CURL.get_or_init(detect_impersonate_curl) {
        if let Ok(bytes) = curl_get_bytes(curl_bin, url, headers, timeout_secs) {
            return Ok(bytes);
        }
    }

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(timeout_secs))
        .timeout_read(Duration::from_secs(timeout_secs))
        .user_agent(DEFAULT_USER_AGENT)
        .build();

    let mut req = agent.get(url);
    for &(k, v) in headers {
        if !v.is_empty() {
            req = req.set(k, v);
        }
    }

    match req.call() {
        Ok(resp) => {
            let status = resp.status();
            if !(200..300).contains(&status) {
                bail!("Request failed: HTTP {status} from {url}");
            }
            let mut buf = Vec::new();
            resp.into_reader()
                .take(32 * 1024 * 1024)
                .read_to_end(&mut buf)
                .with_context(|| format!("Failed reading response body from {url}"))?;
            Ok(buf)
        }
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            check_cloudflare(&body, false)?;
            bail!("Request failed: HTTP {code} from {url}");
        }
        Err(err) => {
            // Fallback to system `curl` if available (e.g., custom system CA / proxy setup)
            if which_binary("curl").is_some() {
                if let Ok(bytes) = curl_get_bytes("curl", url, headers, timeout_secs) {
                    return Ok(bytes);
                }
            }
            Err(anyhow!("Connection error: could not fetch {url} ({err})"))
        }
    }
}

pub fn hide_console_on_windows(cmd: &mut Command) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x08000000);
    }
    #[cfg(not(windows))]
    let _ = cmd;
}

fn curl_get_bytes(
    curl_bin: &str,
    url: &str,
    headers: &[(&str, &str)],
    timeout_secs: u64,
) -> Result<Vec<u8>> {
    let mut cmd = Command::new(curl_bin);
    hide_console_on_windows(&mut cmd);
    cmd.arg("-fsSL")
        .arg("-A")
        .arg(DEFAULT_USER_AGENT)
        .arg("--max-time")
        .arg(timeout_secs.to_string());
    for &(k, v) in headers {
        if !v.is_empty() {
            cmd.arg("-H").arg(format!("{k}: {v}"));
        }
    }
    cmd.arg(url);
    let out = cmd.output().with_context(|| format!("Failed running {curl_bin}"))?;
    if !out.status.success() {
        bail!(
            "{curl_bin} failed fetching {url} (exit {:?})",
            out.status.code()
        );
    }
    Ok(out.stdout)
}

pub fn http_post_form(url: &str, form_body: &str, timeout_secs: u64) -> Result<String> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(timeout_secs))
        .timeout_read(Duration::from_secs(timeout_secs))
        .user_agent(DEFAULT_USER_AGENT)
        .build();

    let resp = agent
        .post(url)
        .set(
            "Content-Type",
            "application/x-www-form-urlencoded; charset=utf-8",
        )
        .send_string(form_body)
        .map_err(|e| match e {
            ureq::Error::Status(code, _) => anyhow!("POST {url} failed: HTTP {code}"),
            other => anyhow!("POST {url} failed: {other}"),
        })?;

    let status = resp.status();
    if !(200..300).contains(&status) {
        bail!("POST {url} failed: HTTP {status}");
    }

    resp.into_string()
        .with_context(|| format!("Failed decoding response from {url}"))
}

pub fn http_post_json(
    url: &str,
    payload: &serde_json::Value,
    headers: &[(&str, &str)],
    timeout_secs: u64,
) -> Result<serde_json::Value> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(timeout_secs))
        .timeout_read(Duration::from_secs(timeout_secs))
        .user_agent(DEFAULT_USER_AGENT)
        .build();

    let mut req = agent
        .post(url)
        .set("Content-Type", "application/json")
        .set("Accept", "application/json");
    for &(k, v) in headers {
        if !v.is_empty() {
            req = req.set(k, v);
        }
    }

    let resp = req
        .send_string(&payload.to_string())
        .map_err(|e| anyhow!("POST JSON {url} failed: {e}"))?;
    let text = resp.into_string()?;
    serde_json::from_str(&text).with_context(|| format!("Invalid JSON from {url}"))
}
