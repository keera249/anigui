use crate::theme::AppTheme;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::SystemTime;

static ICON_SYNC_TX: OnceLock<crossbeam_channel::Sender<AppTheme>> = OnceLock::new();

/// Enqueues an asynchronous external app icon update (shortcut / desktop entry)
/// so theme switching in the UI never blocks or stalls.
/// Rapid consecutive changes coalesce to the latest selected theme.
pub fn sync_external_app_icon_async(theme: AppTheme) {
    let tx = ICON_SYNC_TX.get_or_init(|| {
        let (tx, rx) = crossbeam_channel::unbounded::<AppTheme>();
        std::thread::Builder::new()
            .name("e-ma-icon-sync".to_string())
            .spawn(move || {
                while let Ok(mut latest) = rx.recv() {
                    while let Ok(newer) = rx.try_recv() {
                        latest = newer;
                    }
                    let _ = std::panic::catch_unwind(|| {
                        sync_external_app_icon(latest);
                    });
                }
            })
            .ok();
        tx
    });
    let _ = tx.send(theme);
}

/// Synchronously updates external desktop/launcher icon artifacts for `theme`.
/// All errors (missing shortcuts, read-only permissions, missing desktop tools)
/// are handled gracefully without panicking.
pub fn sync_external_app_icon(theme: AppTheme) {
    #[cfg(target_os = "linux")]
    {
        sync_linux_icon(theme);
    }
    #[cfg(target_os = "windows")]
    {
        sync_windows_icon(theme);
    }
    #[cfg(not(any(target_os = "linux", target_os = "windows")))]
    {
        let _ = theme;
    }
}

/// Writes `e-ma-{theme.id()}.{ext}` inside `icons_dir` if missing or changed,
/// using an atomic temp-file + rename write, and returns its absolute path.
pub fn ensure_theme_icon_file(
    icons_dir: &Path,
    theme: AppTheme,
    ext: &str,
    bytes: &[u8],
) -> io::Result<PathBuf> {
    fs::create_dir_all(icons_dir)?;
    let ext_clean = ext.trim_start_matches('.');
    let file_name = format!("e-ma-{}.{}", theme.id(), ext_clean);
    let target = icons_dir.join(&file_name);

    let already_matches = match fs::read(&target) {
        Ok(existing) => existing == bytes,
        Err(_) => false,
    };

    if !already_matches {
        let tmp_name = format!(".{file_name}.tmp-{}", std::process::id());
        let tmp_path = icons_dir.join(tmp_name);
        fs::write(&tmp_path, bytes)?;
        if let Err(err) = fs::rename(&tmp_path, &target) {
            let _ = fs::remove_file(&tmp_path);
            return Err(err);
        }
    }

    Ok(fs::canonicalize(&target).unwrap_or(target))
}

/// Ensures `desktop_path` exists and updates its `Icon=` entry inside `[Desktop Entry]`
/// to `icon_path`, preserving existing fields and sections, then touches its mtime.
pub fn update_linux_desktop_entry(
    desktop_path: &Path,
    icon_path: &Path,
    exec_cmd: &str,
    system_template_path: Option<&Path>,
) -> io::Result<()> {
    if let Some(parent) = desktop_path.parent() {
        fs::create_dir_all(parent)?;
    }

    let source_text = match fs::read_to_string(desktop_path) {
        Ok(existing) if !existing.trim().is_empty() => existing,
        _ => {
            let template = system_template_path
                .and_then(|p| fs::read_to_string(p).ok())
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| include_str!("../assets/e-ma.desktop").to_string());
            replace_default_exec_line(&template, exec_cmd)
        }
    };

    let updated = set_desktop_entry_icon(&source_text, icon_path);
    fs::write(desktop_path, updated.as_bytes())?;

    // Explicitly refresh mtime ("touch") so desktop launchers invalidate icon caches.
    if let Ok(file) = fs::OpenOptions::new().write(true).open(desktop_path) {
        let _ = file.set_modified(SystemTime::now());
    }
    Ok(())
}

fn replace_default_exec_line(template: &str, exec_cmd: &str) -> String {
    let mut out = Vec::new();
    let mut in_desktop_entry = false;
    for line in template.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with('[') && trimmed.ends_with(']') {
            in_desktop_entry = trimmed == "[Desktop Entry]";
            out.push(line.to_string());
            continue;
        }
        if in_desktop_entry && (trimmed == "Exec=e-ma" || trimmed == "Exec=ani-gui") {
            out.push(format!("Exec={exec_cmd}"));
        } else {
            out.push(line.to_string());
        }
    }
    let mut joined = out.join("\n");
    if template.ends_with('\n') || !joined.is_empty() {
        joined.push('\n');
    }
    joined
}

fn set_desktop_entry_icon(content: &str, icon_path: &Path) -> String {
    let icon_line = format!("Icon={}", icon_path.display());
    let mut out = Vec::new();
    let mut in_desktop_entry = false;
    let mut seen_desktop_entry = false;
    let mut replaced_icon = false;

    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with('[') && trimmed.ends_with(']') {
            if in_desktop_entry && !replaced_icon {
                out.push(icon_line.clone());
                replaced_icon = true;
            }
            in_desktop_entry = trimmed == "[Desktop Entry]";
            if in_desktop_entry {
                seen_desktop_entry = true;
            }
            out.push(line.to_string());
            continue;
        }

        if in_desktop_entry && trimmed.starts_with("Icon=") {
            if !replaced_icon {
                out.push(icon_line.clone());
                replaced_icon = true;
            }
        } else {
            out.push(line.to_string());
        }
    }

    if in_desktop_entry && !replaced_icon {
        out.push(icon_line);
    } else if !seen_desktop_entry {
        out.insert(0, icon_line);
        out.insert(0, "[Desktop Entry]".to_string());
    }

    let mut joined = out.join("\n");
    if !joined.ends_with('\n') {
        joined.push('\n');
    }
    joined
}

/// Scans `(dir, recursive)` roots for `.lnk` shortcut files, gracefully skipping
/// missing or unreadable directories.
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
pub fn collect_windows_lnk_candidates(roots: &[(PathBuf, bool)]) -> Vec<PathBuf> {
    let mut results = Vec::new();
    for (root, recursive) in roots {
        collect_lnk_in_dir(root, *recursive, 0, &mut results);
    }
    results
}

#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn collect_lnk_in_dir(dir: &Path, recursive: bool, depth: usize, out: &mut Vec<PathBuf>) {
    const MAX_DEPTH: usize = 4;
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let Ok(file_type) = entry.file_type() else {
            continue;
        };
        if file_type.is_dir() {
            if recursive && depth < MAX_DEPTH {
                collect_lnk_in_dir(&path, true, depth + 1, out);
            }
        } else if file_type.is_file()
            && path
                .extension()
                .and_then(|e| e.to_str())
                .is_some_and(|e| e.eq_ignore_ascii_case("lnk"))
        {
            out.push(path);
        }
    }
}

/// Checks whether a Windows shortcut target path refers to this app (`e-ma.exe`,
/// legacy `ani-gui.exe`, or `current_exe`), explicitly excluding `Uninstall.exe`.
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
pub fn shortcut_target_matches_app(target_path: &str, current_exe: Option<&Path>) -> bool {
    let trimmed = target_path.trim().trim_matches('"');
    if trimmed.is_empty() {
        return false;
    }

    let file_name = trimmed
        .rsplit(['\\', '/'])
        .next()
        .unwrap_or(trimmed)
        .to_ascii_lowercase();

    if file_name.is_empty() || file_name == "uninstall.exe" {
        return false;
    }

    if file_name == "e-ma.exe" || file_name == "ani-gui.exe" {
        return true;
    }

    if let Some(exe) = current_exe {
        let norm_target = trimmed.replace('/', "\\").to_ascii_lowercase();
        let norm_exe = exe
            .to_string_lossy()
            .trim_matches('"')
            .replace('/', "\\")
            .to_ascii_lowercase();
        if !norm_exe.is_empty() && norm_target == norm_exe {
            return true;
        }
    }

    false
}

#[cfg(target_os = "linux")]
fn linux_data_local_dir() -> Option<PathBuf> {
    dirs::data_local_dir().or_else(|| dirs::home_dir().map(|h| h.join(".local/share")))
}

#[cfg(target_os = "linux")]
fn resolve_linux_exec_cmd() -> String {
    match std::env::current_exe() {
        Ok(exe) => {
            let s = exe.to_string_lossy();
            if s.chars().any(char::is_whitespace) {
                format!("\"{}\"", s.replace('"', "\\\""))
            } else {
                s.into_owned()
            }
        }
        Err(_) => "e-ma".to_string(),
    }
}

#[cfg(target_os = "linux")]
fn sync_linux_icon(theme: AppTheme) {
    let Some(data_dir) = linux_data_local_dir() else {
        return;
    };
    let icons_dir = data_dir.join("e-ma").join("icons");
    let Ok(icon_path) = ensure_theme_icon_file(&icons_dir, theme, "png", theme.logo_png_bytes())
    else {
        return;
    };

    let apps_dir = data_dir.join("applications");
    let desktop_path = apps_dir.join("e-ma.desktop");
    let exec_cmd = resolve_linux_exec_cmd();

    if update_linux_desktop_entry(
        &desktop_path,
        &icon_path,
        &exec_cmd,
        Some(Path::new("/usr/share/applications/e-ma.desktop")),
    )
    .is_err()
    {
        return;
    }
    let _ = fs::remove_file(apps_dir.join("ani-gui.desktop"));

    let _ = std::process::Command::new("update-desktop-database")
        .arg(&apps_dir)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status();
}

#[cfg(target_os = "windows")]
mod win_shell {
    use super::{collect_windows_lnk_candidates, ensure_theme_icon_file, shortcut_target_matches_app};
    use crate::theme::AppTheme;
    use std::ffi::c_void;
    use std::os::windows::ffi::OsStrExt;
    use std::path::{Path, PathBuf};
    use std::ptr;

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct Guid {
        data1: u32,
        data2: u16,
        data3: u16,
        data4: [u8; 8],
    }

    const CLSID_SHELL_LINK: Guid = Guid {
        data1: 0x00021401,
        data2: 0x0000,
        data3: 0x0000,
        data4: [0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46],
    };

    const IID_ISHELL_LINK_W: Guid = Guid {
        data1: 0x000214F9,
        data2: 0x0000,
        data3: 0x0000,
        data4: [0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46],
    };

    const IID_IPERSIST_FILE: Guid = Guid {
        data1: 0x0000010B,
        data2: 0x0000,
        data3: 0x0000,
        data4: [0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46],
    };

    const COINIT_APARTMENTTHREADED: u32 = 0x2;
    const CLSCTX_INPROC_SERVER: u32 = 0x1;
    const STGM_READWRITE: u32 = 0x0000_0002;
    const SLGP_RAWPATH: u32 = 0x4;
    const SHCNE_ASSOCCHANGED: i32 = 0x0800_0000;
    const SHCNF_IDLIST: u32 = 0x0000;
    const S_OK: i32 = 0;
    const S_FALSE: i32 = 1;

    #[repr(C)]
    struct IShellLinkWVtbl {
        // IUnknown (0..2)
        query_interface: unsafe extern "system" fn(
            this: *mut IShellLinkW,
            riid: *const Guid,
            ppv_object: *mut *mut c_void,
        ) -> i32,
        add_ref: unsafe extern "system" fn(this: *mut IShellLinkW) -> u32,
        release: unsafe extern "system" fn(this: *mut IShellLinkW) -> u32,
        // IShellLinkW (3..20)
        get_path: unsafe extern "system" fn(
            this: *mut IShellLinkW,
            psz_file: *mut u16,
            cch: i32,
            pfd: *mut c_void,
            f_flags: u32,
        ) -> i32,
        get_id_list: *const c_void,
        set_id_list: *const c_void,
        get_description: *const c_void,
        set_description: *const c_void,
        get_working_directory: *const c_void,
        set_working_directory: *const c_void,
        get_arguments: *const c_void,
        set_arguments: *const c_void,
        get_hotkey: *const c_void,
        set_hotkey: *const c_void,
        get_show_cmd: *const c_void,
        set_show_cmd: *const c_void,
        get_icon_location: unsafe extern "system" fn(
            this: *mut IShellLinkW,
            psz_icon_path: *mut u16,
            cch: i32,
            pi_icon: *mut i32,
        ) -> i32,
        set_icon_location: unsafe extern "system" fn(
            this: *mut IShellLinkW,
            psz_icon_path: *const u16,
            i_icon: i32,
        ) -> i32,
        set_relative_path: *const c_void,
        resolve: *const c_void,
        set_path: *const c_void,
    }

    #[repr(C)]
    struct IShellLinkW {
        lp_vtbl: *const IShellLinkWVtbl,
    }

    #[repr(C)]
    struct IPersistFileVtbl {
        // IUnknown (0..2)
        query_interface: unsafe extern "system" fn(
            this: *mut IPersistFile,
            riid: *const Guid,
            ppv_object: *mut *mut c_void,
        ) -> i32,
        add_ref: unsafe extern "system" fn(this: *mut IPersistFile) -> u32,
        release: unsafe extern "system" fn(this: *mut IPersistFile) -> u32,
        // IPersist (3)
        get_class_id: *const c_void,
        // IPersistFile (4..8)
        is_dirty: *const c_void,
        load: unsafe extern "system" fn(
            this: *mut IPersistFile,
            psz_file_name: *const u16,
            dw_mode: u32,
        ) -> i32,
        save: unsafe extern "system" fn(
            this: *mut IPersistFile,
            psz_file_name: *const u16,
            f_remember: i32,
        ) -> i32,
        save_completed: *const c_void,
        get_cur_file: *const c_void,
    }

    #[repr(C)]
    struct IPersistFile {
        lp_vtbl: *const IPersistFileVtbl,
    }

    #[link(name = "ole32")]
    unsafe extern "system" {
        fn CoInitializeEx(pv_reserved: *mut c_void, dw_co_init: u32) -> i32;
        fn CoUninitialize();
        fn CoCreateInstance(
            rclsid: *const Guid,
            p_unk_outer: *mut c_void,
            dw_cls_context: u32,
            riid: *const Guid,
            ppv: *mut *mut c_void,
        ) -> i32;
    }

    #[link(name = "shell32")]
    unsafe extern "system" {
        fn SHChangeNotify(w_event_id: i32, u_flags: u32, dw_item1: *const c_void, dw_item2: *const c_void);
    }

    struct CoInitGuard {
        should_uninit: bool,
    }

    impl CoInitGuard {
        fn init() -> Option<Self> {
            let hr = unsafe { CoInitializeEx(ptr::null_mut(), COINIT_APARTMENTTHREADED) };
            if hr == S_OK || hr == S_FALSE {
                Some(Self { should_uninit: true })
            } else if hr == -2147417850_i32 {
                // RPC_E_CHANGED_MODE (0x80010106): COM is already initialized on this thread (e.g. MTA).
                Some(Self { should_uninit: false })
            } else {
                None
            }
        }
    }

    impl Drop for CoInitGuard {
        fn drop(&mut self) {
            if self.should_uninit {
                unsafe { CoUninitialize() };
            }
        }
    }

    struct ShellLinkGuard(*mut IShellLinkW);
    impl Drop for ShellLinkGuard {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe { ((*(*self.0).lp_vtbl).release)(self.0) };
            }
        }
    }

    struct PersistFileGuard(*mut IPersistFile);
    impl Drop for PersistFileGuard {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe { ((*(*self.0).lp_vtbl).release)(self.0) };
            }
        }
    }

    fn to_wide_z(s: &std::ffi::OsStr) -> Vec<u16> {
        s.encode_wide().chain(std::iter::once(0)).collect()
    }

    fn wide_buf_to_string(buf: &[u16]) -> String {
        let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
        String::from_utf16_lossy(&buf[..len])
    }

    fn update_single_lnk(
        lnk_path: &Path,
        ico_path: &Path,
        ico_wide: &[u16],
        current_exe: Option<&Path>,
    ) -> bool {
        let mut raw_link: *mut c_void = ptr::null_mut();
        let hr = unsafe {
            CoCreateInstance(
                &CLSID_SHELL_LINK,
                ptr::null_mut(),
                CLSCTX_INPROC_SERVER,
                &IID_ISHELL_LINK_W,
                &mut raw_link,
            )
        };
        if hr < 0 || raw_link.is_null() {
            return false;
        }
        let link = ShellLinkGuard(raw_link as *mut IShellLinkW);

        let mut raw_pf: *mut c_void = ptr::null_mut();
        let hr = unsafe {
            ((*(*link.0).lp_vtbl).query_interface)(link.0, &IID_IPERSIST_FILE, &mut raw_pf)
        };
        if hr < 0 || raw_pf.is_null() {
            return false;
        }
        let pf = PersistFileGuard(raw_pf as *mut IPersistFile);

        let lnk_wide = to_wide_z(lnk_path.as_os_str());
        let hr = unsafe { ((*(*pf.0).lp_vtbl).load)(pf.0, lnk_wide.as_ptr(), STGM_READWRITE) };
        if hr < 0 {
            return false;
        }

        let mut target_buf = [0u16; 1024];
        let mut hr = unsafe {
            ((*(*link.0).lp_vtbl).get_path)(
                link.0,
                target_buf.as_mut_ptr(),
                target_buf.len() as i32,
                ptr::null_mut(),
                0,
            )
        };
        if hr < 0 || target_buf[0] == 0 {
            hr = unsafe {
                ((*(*link.0).lp_vtbl).get_path)(
                    link.0,
                    target_buf.as_mut_ptr(),
                    target_buf.len() as i32,
                    ptr::null_mut(),
                    SLGP_RAWPATH,
                )
            };
        }
        if hr < 0 {
            return false;
        }
        let target_str = wide_buf_to_string(&target_buf);
        if !shortcut_target_matches_app(&target_str, current_exe) {
            return false;
        }

        let mut icon_buf = [0u16; 1024];
        let mut icon_idx: i32 = -1;
        let hr_icon = unsafe {
            ((*(*link.0).lp_vtbl).get_icon_location)(
                link.0,
                icon_buf.as_mut_ptr(),
                icon_buf.len() as i32,
                &mut icon_idx,
            )
        };
        if hr_icon >= 0 {
            let current_icon = wide_buf_to_string(&icon_buf);
            if icon_idx == 0
                && current_icon.eq_ignore_ascii_case(&ico_path.to_string_lossy())
            {
                return false;
            }
        }

        let hr = unsafe {
            ((*(*link.0).lp_vtbl).set_icon_location)(link.0, ico_wide.as_ptr(), 0)
        };
        if hr < 0 {
            return false;
        }

        let hr = unsafe { ((*(*pf.0).lp_vtbl).save)(pf.0, lnk_wide.as_ptr(), 1) };
        hr >= 0
    }

    pub fn sync_windows_icon(theme: AppTheme) {
        let current_exe = std::env::current_exe().ok();
        let icons_dir = dirs::data_local_dir()
            .map(|d| d.join("e-ma").join("icons"))
            .or_else(|| {
                current_exe
                    .as_deref()
                    .and_then(|p| p.parent())
                    .map(|p| p.join("icons"))
            });
        let Some(icons_dir) = icons_dir else {
            return;
        };

        let Ok(ico_path) = ensure_theme_icon_file(&icons_dir, theme, "ico", theme.icon_ico_bytes())
        else {
            return;
        };
        let ico_wide = to_wide_z(ico_path.as_os_str());

        let mut roots: Vec<(PathBuf, bool)> = Vec::new();
        if let Ok(user_profile) = std::env::var("USERPROFILE") {
            if !user_profile.trim().is_empty() {
                roots.push((PathBuf::from(user_profile).join("Desktop"), false));
            }
        } else if let Some(desktop) = dirs::desktop_dir() {
            roots.push((desktop, false));
        }

        if let Ok(appdata) = std::env::var("APPDATA") {
            if !appdata.trim().is_empty() {
                roots.push((
                    PathBuf::from(appdata)
                        .join("Microsoft")
                        .join("Windows")
                        .join("Start Menu")
                        .join("Programs"),
                    true,
                ));
            }
        }

        // Best-effort check of public/common shortcuts (ignored if read-only/admin-protected).
        if let Ok(public_dir) = std::env::var("PUBLIC") {
            if !public_dir.trim().is_empty() {
                roots.push((PathBuf::from(public_dir).join("Desktop"), false));
            }
        }
        if let Ok(prog_data) = std::env::var("ProgramData") {
            if !prog_data.trim().is_empty() {
                roots.push((
                    PathBuf::from(prog_data)
                        .join("Microsoft")
                        .join("Windows")
                        .join("Start Menu")
                        .join("Programs"),
                    true,
                ));
            }
        }

        let candidates = collect_windows_lnk_candidates(&roots);
        if candidates.is_empty() {
            return;
        }

        let Some(_com_guard) = CoInitGuard::init() else {
            return;
        };

        let mut updated_any = false;
        for lnk in &candidates {
            if update_single_lnk(lnk, &ico_path, &ico_wide, current_exe.as_deref()) {
                updated_any = true;
            }
        }

        if updated_any {
            unsafe {
                SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, ptr::null(), ptr::null());
            }
        }
    }
}

#[cfg(target_os = "windows")]
fn sync_windows_icon(theme: AppTheme) {
    win_shell::sync_windows_icon(theme);
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    fn temp_test_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "e_ma_app_icon_test_{}_{}_{}",
            label,
            std::process::id(),
            SystemTime::now()
                .duration_since(SystemTime::UNIX_EPOCH)
                .map(|d| d.as_nanos())
                .unwrap_or(0)
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).expect("create temp test dir");
        dir
    }

    #[test]
    fn generates_distinct_png_and_ico_files_per_theme() {
        let dir = temp_test_dir("assets");
        let mut png_paths = std::collections::HashSet::new();
        let mut ico_paths = std::collections::HashSet::new();

        for theme in AppTheme::ALL {
            let png_path = ensure_theme_icon_file(&dir, theme, "png", theme.logo_png_bytes())
                .expect("write png icon");
            assert!(png_path.is_file());
            let png_data = fs::read(&png_path).expect("read png");
            assert!(png_data.starts_with(b"\x89PNG\r\n\x1a\n"));
            assert!(png_paths.insert(png_path));

            let ico_path = ensure_theme_icon_file(&dir, theme, "ico", theme.icon_ico_bytes())
                .expect("write ico icon");
            assert!(ico_path.is_file());
            let ico_data = fs::read(&ico_path).expect("read ico");
            assert!(ico_data.starts_with(&[0x00, 0x00, 0x01, 0x00]));
            assert!(ico_paths.insert(ico_path));
        }

        assert_eq!(png_paths.len(), AppTheme::ALL.len());
        assert_eq!(ico_paths.len(), AppTheme::ALL.len());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn creates_and_updates_linux_desktop_entry_with_mtime_refresh() {
        let dir = temp_test_dir("desktop");
        let desktop_path = dir.join("applications").join("e-ma.desktop");
        let crimson_icon = dir.join("icons").join("e-ma-crimson.png");
        let cyan_icon = dir.join("icons").join("e-ma-cyan.png");

        update_linux_desktop_entry(&desktop_path, &crimson_icon, "/usr/bin/e-ma", None)
            .expect("create desktop file");
        let created = fs::read_to_string(&desktop_path).expect("read created desktop file");
        assert!(created.contains("Exec=/usr/bin/e-ma"));
        assert!(created.contains(&format!("Icon={}", crimson_icon.display())));
        assert!(created.contains("StartupWMClass=e-ma"));

        // Backdate mtime so touch is observable on coarse filesystems too.
        let past = SystemTime::now() - Duration::from_secs(120);
        fs::OpenOptions::new()
            .write(true)
            .open(&desktop_path)
            .unwrap()
            .set_modified(past)
            .unwrap();
        let before_mtime = fs::metadata(&desktop_path).unwrap().modified().unwrap();

        update_linux_desktop_entry(&desktop_path, &cyan_icon, "/usr/bin/e-ma", None)
            .expect("update desktop file");
        let updated = fs::read_to_string(&desktop_path).expect("read updated desktop file");
        assert!(updated.contains(&format!("Icon={}", cyan_icon.display())));
        assert!(!updated.contains(&format!("Icon={}", crimson_icon.display())));
        let after_mtime = fs::metadata(&desktop_path).unwrap().modified().unwrap();
        assert!(after_mtime > before_mtime);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn inserts_missing_icon_key_and_preserves_extra_sections() {
        let dir = temp_test_dir("desktop_insert");
        let desktop_path = dir.join("e-ma.desktop");
        let icon = dir.join("e-ma-purple.png");

        fs::write(
            &desktop_path,
            "[Desktop Entry]\nType=Application\nName=E-MA\nExec=e-ma\n\n[Desktop Action Watch]\nName=Watch\nIcon=keep-action-icon\n",
        )
        .unwrap();

        update_linux_desktop_entry(&desktop_path, &icon, "e-ma", None).unwrap();
        let out = fs::read_to_string(&desktop_path).unwrap();
        assert!(out.contains(&format!("Icon={}", icon.display())));
        assert!(out.contains("Icon=keep-action-icon"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[cfg(unix)]
    #[test]
    fn handles_readonly_desktop_entry_without_panicking() {
        use std::os::unix::fs::PermissionsExt;

        let dir = temp_test_dir("readonly");
        let desktop_path = dir.join("e-ma.desktop");
        let icon = dir.join("e-ma-gold.png");
        fs::write(&desktop_path, "[Desktop Entry]\nName=E-MA\nIcon=old\n").unwrap();
        fs::set_permissions(&desktop_path, fs::Permissions::from_mode(0o444)).unwrap();

        let res = update_linux_desktop_entry(&desktop_path, &icon, "e-ma", None);
        // Either returns Err cleanly (normal user) or succeeds (root); must never panic.
        if res.is_err() {
            let content = fs::read_to_string(&desktop_path).unwrap();
            assert!(content.contains("Icon=old"));
        }

        let _ = fs::set_permissions(&desktop_path, fs::Permissions::from_mode(0o644));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn collects_windows_lnk_candidates_and_skips_missing_roots() {
        let dir = temp_test_dir("lnk_scan");
        let desktop = dir.join("Desktop");
        let start_menu = dir.join("Programs");
        let nested = start_menu.join("E-MA");
        let missing = dir.join("DoesNotExist");
        fs::create_dir_all(&desktop).unwrap();
        fs::create_dir_all(&nested).unwrap();

        let lnk1 = desktop.join("E-MA.lnk");
        let lnk2 = nested.join("E-MA.LNK");
        let ignored = desktop.join("notes.txt");
        fs::write(&lnk1, b"dummy").unwrap();
        fs::write(&lnk2, b"dummy").unwrap();
        fs::write(&ignored, b"dummy").unwrap();

        let found = collect_windows_lnk_candidates(&[
            (missing, false),
            (desktop, false),
            (start_menu, true),
        ]);
        assert_eq!(found.len(), 2);
        assert!(found.contains(&lnk1));
        assert!(found.contains(&lnk2));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn matches_app_shortcut_targets_safely() {
        let current = PathBuf::from(r"C:\Program Files\E-MA\e-ma.exe");
        assert!(shortcut_target_matches_app(
            r"C:\Program Files\E-MA\E-MA.EXE",
            Some(&current)
        ));
        assert!(shortcut_target_matches_app(
            r"D:\Portable\e-ma.exe",
            None
        ));
        assert!(shortcut_target_matches_app(
            r"D:\Portable\ani-gui.exe",
            None
        ));
        assert!(!shortcut_target_matches_app(
            r"C:\Program Files\E-MA\Uninstall.exe",
            Some(&current)
        ));
        assert!(!shortcut_target_matches_app(
            r"C:\Windows\System32\notepad.exe",
            Some(&current)
        ));
        assert!(!shortcut_target_matches_app("", Some(&current)));
    }
}
