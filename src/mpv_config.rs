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
}
