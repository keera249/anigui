use anyhow::{Context, Result};
use ring::digest::{SHA256, digest};
use std::path::{Path, PathBuf};

const EMBEDDED_FILES: &[(&str, &[u8])] = &[
    ("mpv.conf", include_bytes!("../mpv-config/mpv.conf")),
    ("input.conf", include_bytes!("../mpv-config/input.conf")),
    (
        "script-opts/osc.conf",
        include_bytes!("../mpv-config/script-opts/osc.conf"),
    ),
    (
        "scripts/ani_controls.lua",
        include_bytes!("../mpv-config/scripts/ani_controls.lua"),
    ),
    (
        "scripts/hold_space_2x.lua",
        include_bytes!("../mpv-config/scripts/hold_space_2x.lua"),
    ),
    (
        "scripts/resume_playback.lua",
        include_bytes!("../mpv-config/scripts/resume_playback.lua"),
    ),
    (
        "fonts/NotoNaskhArabic-Regular.ttf",
        include_bytes!("../assets/fonts/NotoNaskhArabic-Regular.ttf"),
    ),
    (
        "fonts/NotoNaskhArabic-Bold.ttf",
        include_bytes!("../assets/fonts/NotoNaskhArabic-Bold.ttf"),
    ),
];

/// Unified managed `mpv` config directory shared identically by Linux and Windows builds.
pub fn managed_mpv_config_dir() -> PathBuf {
    dirs::data_local_dir()
        .unwrap_or_else(crate::accounts::global_state_home_dir)
        .join("ani-gui")
        .join("mpv")
}

fn manifest_hash() -> String {
    let mut ctx = ring::digest::Context::new(&SHA256);
    for (rel_path, bytes) in EMBEDDED_FILES {
        ctx.update(rel_path.as_bytes());
        ctx.update(&[0]);
        ctx.update(&(bytes.len() as u64).to_le_bytes());
        ctx.update(bytes);
    }
    let d = ctx.finish();
    let mut s = String::with_capacity(64);
    for b in d.as_ref() {
        use std::fmt::Write;
        let _ = write!(&mut s, "{b:02x}");
    }
    let _ = digest; // keep ring::digest import obvious if refactored
    s
}

/// Materializes all embedded `mpv` configs, Lua UI/resume scripts, and Arabic fonts into
/// the managed config directory, rewriting only when the embedded manifest changes or files are missing.
pub fn ensure_managed_mpv_config() -> Result<PathBuf> {
    let dir = managed_mpv_config_dir();
    ensure_managed_mpv_config_in(&dir)?;
    Ok(dir)
}

pub fn ensure_managed_mpv_config_in(dir: &Path) -> Result<()> {
    let expected_hash = manifest_hash();
    let hash_path = dir.join(".manifest_sha256");

    let hash_matches = std::fs::read_to_string(&hash_path)
        .map(|s| s.trim() == expected_hash)
        .unwrap_or(false);
    let all_present = hash_matches
        && EMBEDDED_FILES.iter().all(|(rel, bytes)| {
            let p = dir.join(rel);
            p.metadata()
                .map(|m| m.is_file() && m.len() == bytes.len() as u64)
                .unwrap_or(false)
        });
    if all_present {
        return Ok(());
    }

    std::fs::create_dir_all(dir)
        .with_context(|| format!("Failed creating managed mpv dir {}", dir.display()))?;
    for (rel, bytes) in EMBEDDED_FILES {
        let dest = dir.join(rel);
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = dest.with_extension("part");
        std::fs::write(&tmp, bytes)
            .with_context(|| format!("Failed writing {}", dest.display()))?;
        std::fs::rename(&tmp, &dest)
            .with_context(|| format!("Failed moving {}", dest.display()))?;
    }
    let tmp_hash = hash_path.with_extension("part");
    std::fs::write(&tmp_hash, format!("{expected_hash}\n"))?;
    std::fs::rename(&tmp_hash, &hash_path)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn materializes_all_mpv_config_files_and_fonts_idempotently() {
        let tmp = std::env::temp_dir().join(format!(
            "ani_gui_mpv_cfg_test_{}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&tmp);

        ensure_managed_mpv_config_in(&tmp).expect("materialize mpv config");
        for (rel, bytes) in EMBEDDED_FILES {
            let p = tmp.join(rel);
            assert!(p.is_file(), "missing {}", p.display());
            assert_eq!(std::fs::read(&p).unwrap().len(), bytes.len());
        }

        // Removing a single file triggers clean self-healing on next call
        let controls = tmp.join("scripts/ani_controls.lua");
        std::fs::remove_file(&controls).unwrap();
        ensure_managed_mpv_config_in(&tmp).expect("repair missing mpv config file");
        assert!(controls.is_file());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn mpv_conf_disables_builtin_osc_and_osd_bar() {
        let mpv_conf = EMBEDDED_FILES
            .iter()
            .find(|(rel, _)| *rel == "mpv.conf")
            .map(|(_, bytes)| std::str::from_utf8(bytes).expect("mpv.conf utf8"))
            .expect("embedded mpv.conf");
        assert!(
            mpv_conf.lines().any(|l| l.trim() == "osc=no"),
            "mpv.conf must disable built-in OSC (osc=no)"
        );
        assert!(
            mpv_conf.lines().any(|l| l.trim() == "osd-bar=no"),
            "mpv.conf must disable native white OSD seek bar (osd-bar=no)"
        );
    }

    #[test]
    fn ani_controls_declares_show_bar_temporarily_before_use_and_has_valid_lua() {
        let lua_src = EMBEDDED_FILES
            .iter()
            .find(|(rel, _)| *rel == "scripts/ani_controls.lua")
            .map(|(_, bytes)| std::str::from_utf8(bytes).expect("ani_controls.lua utf8"))
            .expect("embedded ani_controls.lua");

        let fwd_idx = lua_src
            .find("local show_bar_temporarily")
            .expect("forward declaration for show_bar_temporarily");
        let seek_idx = lua_src
            .find("local function seek_relative")
            .expect("seek_relative definition");
        assert!(
            fwd_idx < seek_idx,
            "show_bar_temporarily must be lexically declared before seek_relative"
        );

        let manifest_dir = Path::new(env!("CARGO_MANIFEST_DIR"));
        let script_path = manifest_dir.join("mpv-config/scripts/ani_controls.lua");
        if let Ok(out) = std::process::Command::new("luac")
            .args(["-l", "-p"])
            .arg(&script_path)
            .output()
        {
            assert!(
                out.status.success(),
                "luac syntax check failed: {}",
                String::from_utf8_lossy(&out.stderr)
            );
            let listing = String::from_utf8_lossy(&out.stdout);
            for line in listing.lines() {
                if line.contains("GETTABUP") || line.contains("SETTABUP") {
                    assert!(
                        !line.contains("show_bar_temporarily"),
                        "show_bar_temporarily must not be accessed as a global: {line}"
                    );
                }
            }
        }
    }

    #[test]
    fn ani_controls_does_not_show_bar_on_pause() {
        let lua_src = EMBEDDED_FILES
            .iter()
            .find(|(rel, _)| *rel == "scripts/ani_controls.lua")
            .map(|(_, bytes)| std::str::from_utf8(bytes).expect("ani_controls.lua utf8"))
            .expect("embedded ani_controls.lua");

        let pause_obs_start = lua_src
            .find("mp.observe_property(\"pause\", \"bool\"")
            .expect("pause property observer");
        let pause_obs_end = lua_src[pause_obs_start..]
            .find("end)")
            .map(|offset| pause_obs_start + offset)
            .expect("end of pause property observer");
        let pause_obs_block = &lua_src[pause_obs_start..pause_obs_end];
        assert!(
            !pause_obs_block.contains("show_bar_temporarily"),
            "pause observer must not show the control bar: {pause_obs_block}"
        );

        let show_vlc_bar_line = lua_src
            .lines()
            .find(|line| line.trim_start().starts_with("local show_vlc_bar ="))
            .expect("show_vlc_bar definition");
        assert!(
            !show_vlc_bar_line.contains("is_paused"),
            "show_vlc_bar must not pin the bar on is_paused: {show_vlc_bar_line}"
        );

        let bar_timer_start = lua_src
            .find("local bar_timer = mp.add_timeout")
            .expect("bar_timer definition");
        let bar_timer_end = lua_src[bar_timer_start..]
            .find("end, true)")
            .map(|offset| bar_timer_start + offset)
            .expect("end of bar_timer callback");
        let bar_timer_block = &lua_src[bar_timer_start..bar_timer_end];
        assert!(
            !bar_timer_block.contains("is_paused"),
            "bar_timer must not keep the bar open while paused: {bar_timer_block}"
        );
    }
}
