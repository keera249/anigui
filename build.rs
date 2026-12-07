use std::collections::HashMap;
use std::env;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

const SUBTITLE_SECRET_KEYS: [&str; 5] = [
    "SUBDL_API_KEY",
    "SUBSOURCE_API_KEY",
    "OPENSUBTITLES_API_KEY",
    "OPENSUBTITLES_USERNAME",
    "OPENSUBTITLES_PASSWORD",
];

fn parse_key_value_file(path: &Path) -> HashMap<String, String> {
    let mut map = HashMap::new();
    let Ok(contents) = fs::read_to_string(path) else {
        return map;
    };
    for raw_line in contents.lines() {
        let mut line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') || line.starts_with(';') {
            continue;
        }
        if let Some(rest) = line.strip_prefix("export ") {
            line = rest.trim_start();
        }
        let Some((raw_key, raw_val)) = line.split_once('=') else {
            continue;
        };
        let key = raw_key.trim();
        if key.is_empty() {
            continue;
        }
        let mut val = raw_val.trim();
        if (val.starts_with('"') && val.ends_with('"') && val.len() >= 2)
            || (val.starts_with('\'') && val.ends_with('\'') && val.len() >= 2)
        {
            val = val[1..val.len() - 1].trim();
        }
        if !val.is_empty() {
            map.insert(key.to_string(), val.to_string());
        }
    }
    map
}

fn emit_subtitle_secret_env() {
    for key in SUBTITLE_SECRET_KEYS {
        println!("cargo:rerun-if-env-changed={key}");
    }

    let manifest_dir = PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR"));
    let secret_files = [".env", "local.properties", "android/local.properties"];
    let mut file_maps = Vec::new();
    for rel_path in secret_files {
        let full_path = manifest_dir.join(rel_path);
        if full_path.is_file() {
            println!("cargo:rerun-if-changed={rel_path}");
            file_maps.push(parse_key_value_file(&full_path));
        }
    }

    for key in SUBTITLE_SECRET_KEYS {
        let env_val = env::var(key)
            .ok()
            .map(|v| v.trim().to_string())
            .filter(|v| !v.is_empty());
        let resolved = env_val.or_else(|| {
            file_maps
                .iter()
                .find_map(|m| m.get(key).cloned())
                .map(|v| v.trim().to_string())
                .filter(|v| !v.is_empty())
        });
        if let Some(val) = resolved {
            if !val.contains('\n') && !val.contains('\r') {
                println!("cargo:rustc-env={key}={val}");
            }
        }
    }
}

fn main() {
    println!("cargo:rerun-if-changed=assets/ani-gui.rc");
    println!("cargo:rerun-if-changed=assets/ani-gui.ico");
    emit_subtitle_secret_env();

    if env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let out_dir = PathBuf::from(env::var("OUT_DIR").expect("OUT_DIR"));
        let res_obj = out_dir.join("ani-gui-res.o");
        let status = Command::new("x86_64-w64-mingw32-windres")
            .args(["assets/ani-gui.rc", "-O", "coff", "-o"])
            .arg(&res_obj)
            .status()
            .expect("Failed to run x86_64-w64-mingw32-windres");
        assert!(status.success(), "windres failed");
        println!("cargo:rustc-link-arg={}", res_obj.display());
    }
}
