use std::env;
use std::path::PathBuf;
use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=assets/ani-gui.rc");
    println!("cargo:rerun-if-changed=assets/ani-gui.ico");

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
