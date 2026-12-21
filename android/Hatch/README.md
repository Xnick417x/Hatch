# Hatch for Android

Hatch is an independent, unofficial Android file manager that extracts archives in place. The app is our own work, in Kotlin and Jetpack Compose. The engine in `../../crates/core` comes from [HatchZip](https://github.com/xevrion/hatchzip) by Yash Bavadiya.

How the app is built is described in [docs/android-architecture.md](../docs/android-architecture.md).

## What is in this folder

| Folder | Holds |
|---|---|
| `app/` | The app itself: start, navigation and links from other apps |
| `core/` | Engine access, files and storage, settings, shared design |
| `feature/` | One module per area: home, browser, archive, tasks, settings, onboarding |
| `build-logic/` | Shared Gradle setup and the task that builds the engine |
| `store/` | Text for the store listing |
| `probe/` | HatchZip's storage measuring tool, not part of Hatch |

The Rust side of the app is in `../../crates/hatch-android` (bridge and compressing) and `../../crates/driver` (running extractions).

## Building

Needs:

- JDK 21 or later
- Android SDK platform 37
- NDK 29.0.14206865
- CMake 3.22 or later, for OpenRAR
- Rust from `rust-toolchain.toml`, with the Android targets and cargo-ndk:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
```

OpenRAR, which makes RAR archives in both flavors, is a submodule, so clone with `git clone --recurse-submodules` or run `git submodule update --init` once.

Then, in this folder:

```sh
# With RAR extraction (UnRAR)
./gradlew assembleFullDebug -Phatchzip.rar=true

# Free software only, without any UnRAR code (still makes RAR and extracts RAR 5)
./gradlew assembleFossDebug -Phatchzip.rar=false
```

The engine is built first, through cargo-ndk. Use the flavor and the `hatchzip.rar` value together as shown: the flavor alone does not decide whether RAR extraction is included.

| Property | Default | Does |
|---|---|---|
| `hatchzip.abis` | `arm64-v8a,armeabi-v7a,x86_64` | Processor types to build for; `x86_64` alone is enough for an emulator |
| `hatchzip.rar` | `auto` | RAR extraction (UnRAR). `auto` turns it on, except on Windows, where UnRAR can't be built for Android |
| `hatchzip.buildRust` | `true` | `false` skips the engine and builds only the Kotlin side |

## Tests

```sh
# In the repository's main folder: the bridge and the driver
cargo test -p hatchzip-driver -p hatch-android --features hatch-android/rar,hatch-android/openrar --locked

# In this folder: unit tests and lint
./gradlew testFullDebugUnitTest lintFullDebug -Phatchzip.rar=true

# With an emulator or phone connected
./gradlew connectedFullDebugAndroidTest -Phatchzip.abis=x86_64 -Phatchzip.rar=true
```

The connected tests extract real archives in place, on shared storage and in the app's own folder, and compare every byte. For a phone, use its own processor type, usually `arm64-v8a`.

## Release builds

```sh
./gradlew assembleFullRelease bundleFullRelease -Phatchzip.rar=true
./gradlew assembleFossRelease -Phatchzip.rar=false
```

Builds are unsigned unless signing details are given, either in `keystore.properties` in this folder, which stays out of git:

```properties
storeFile=/path/to/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

or in the environment variables `HATCHZIP_KEYSTORE_FILE`, `HATCHZIP_KEYSTORE_PASSWORD`, `HATCHZIP_KEY_ALIAS` and `HATCHZIP_KEY_PASSWORD`.

The version follows `../Cargo.toml`. A release of the app alone adds a letter, such as `0.1.14a`, through `androidVersionSuffix` in `app/build.gradle.kts`.
