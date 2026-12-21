// C++ runtime linked statically; an empty libpthread.a satisfies UnRAR.

use std::path::{Path, PathBuf};

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-env-changed=ANDROID_NDK_HOME");
    let os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    let rar = std::env::var_os("CARGO_FEATURE_RAR").is_some();
    let openrar = std::env::var_os("CARGO_FEATURE_OPENRAR").is_some();
    let ndk_home = std::env::var_os("ANDROID_NDK_HOME").or_else(|| std::env::var_os("ANDROID_NDK_ROOT")).map(PathBuf::from);
    if openrar {
        build_openrar(ndk_home.as_deref().filter(|_| os == "android"));
    }
    if os != "android" {
        if openrar {
            println!("cargo:rustc-link-lib={}", if os == "macos" { "c++" } else { "stdc++" });
        }
        return;
    }
    if !rar && !openrar {
        return;
    }
    // Termux builds for itself with no NDK, so it uses its shared C++ runtime.
    if ndk_home.is_none() && !rar {
        println!("cargo:rustc-link-lib=c++_shared");
        return;
    }
    let out = PathBuf::from(std::env::var_os("OUT_DIR").expect("cargo sets OUT_DIR"));
    // An ar archive with no members is just its magic line.
    std::fs::write(out.join("libpthread.a"), b"!<arch>\n").expect("writing libpthread.a");
    println!("cargo:rustc-link-search=native={}", out.display());

    let ndk = ndk_home.expect("ANDROID_NDK_HOME names the NDK; cargo-ndk sets it");
    let prebuilt = ndk.join("toolchains/llvm/prebuilt");
    let host = std::fs::read_dir(&prebuilt)
        .ok()
        .and_then(|mut d| d.next())
        .and_then(|e| e.ok())
        .map(|e| e.path())
        .unwrap_or_else(|| panic!("no prebuilt toolchain in {}", prebuilt.display()));
    let target = std::env::var("TARGET").expect("cargo sets TARGET");
    // The sysroot names 32-bit ARM by its ABI rather than Rust's triple.
    let triple = target.replace("armv7-linux-androideabi", "arm-linux-androideabi");
    let lib = host.join("sysroot/usr/lib").join(&triple);
    // Only the runtime is copied, so the linker keeps libc.so.
    for name in ["libc++_static.a", "libc++abi.a"] {
        std::fs::copy(lib.join(name), out.join(name))
            .unwrap_or_else(|e| panic!("copying {} from {}: {e}", name, lib.display()));
    }
    println!("cargo:rustc-link-lib=static=c++_static");
    println!("cargo:rustc-link-lib=static=c++abi");
}

// openrar's own CMake build, plus the wrapper in openrar/ that adds its C API.
#[cfg(feature = "openrar")]
fn build_openrar(ndk: Option<&Path>) {
    let crate_dir = PathBuf::from(std::env::var_os("CARGO_MANIFEST_DIR").expect("cargo sets CARGO_MANIFEST_DIR"));
    let source = crate_dir.join("../../third_party/openrar");
    assert!(source.join("CMakeLists.txt").is_file(), "third_party/openrar is empty: run git submodule update --init");
    for dir in ["CMakeLists.txt", "cmake", "include", "src"] {
        println!("cargo:rerun-if-changed={}", source.join(dir).display());
    }
    println!("cargo:rerun-if-changed={}", crate_dir.join("openrar").display());
    let mut config = cmake::Config::new(crate_dir.join("openrar"));
    config.define("OPENRAR_DIR", &source).profile("Release").build_target("hatch_openrar");
    if let Some(ndk) = ndk {
        let abi = match std::env::var("CARGO_CFG_TARGET_ARCH").unwrap_or_default().as_str() {
            "aarch64" => "arm64-v8a",
            "arm" => "armeabi-v7a",
            "x86_64" => "x86_64",
            "x86" => "x86",
            other => panic!("no Android ABI for {other}"),
        };
        // android-30 is the app's minSdk.
        config
            .define("CMAKE_TOOLCHAIN_FILE", ndk.join("build/cmake/android.toolchain.cmake"))
            .define("ANDROID_ABI", abi)
            .define("ANDROID_PLATFORM", "android-30")
            .define("ANDROID_STL", "c++_static");
    }
    let build = config.build().join("build");
    println!("cargo:rustc-link-search=native={}", build.display());
    println!("cargo:rustc-link-search=native={}", build.join("openrar").display());
    println!("cargo:rustc-link-lib=static=hatch_openrar");
    println!("cargo:rustc-link-lib=static=openrar_core");
}

#[cfg(not(feature = "openrar"))]
fn build_openrar(_: Option<&Path>) {}
