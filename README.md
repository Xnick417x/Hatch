<h1 align="center">Hatch 
    
Hatchzip for Android</h1>


<p align="center">
  <strong>Android file manager built on <a href="https://github.com/xevrion/hatchzip">HatchZip</a></strong> — extract huge archives in place, plus multi-format compression, built-in media &amp; text/HTML viewers, App Storage (SAF), and FTP/SFTP networking.
</p>

<p align="center">
  <a href="https://github.com/Xnick417x/Hatch/actions/workflows/hatch.yml"><img src="https://github.com/Xnick417x/Hatch/actions/workflows/hatch.yml/badge.svg" alt="Android CI" /></a>
  <a href="https://github.com/Xnick417x/Hatch/releases/latest"><img src="https://img.shields.io/github/v/release/Xnick417x/Hatch?display_name=tag" alt="Latest Release" /></a>
  <a href="#license-and-attribution"><img src="https://img.shields.io/badge/license-MIT%20OR%20Apache--2.0-blue.svg" alt="MIT or Apache-2.0 licensed" /></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(API%2030%2B)-3DDC84?logo=android&logoColor=white" alt="Android 11+" />
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=io.github.xnick417x.hatch"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" width="240" alt="Get it on Google Play" /></a>
</p>

<p align="center">
  <a href="https://ko-fi.com/xnick417x"><img src="https://storage.ko-fi.com/cdn/brandasset/v2/support_me_on_kofi_blue.png" width="200" alt="Support me on Ko-fi" /></a>
</p>

<p align="center">
  <a href="#downloads">Downloads</a> ·
  <a href="#features">Features</a> ·
  <a href="#flavors">Full vs FOSS</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#languages">Languages</a> ·
  <a href="#building-from-source">Build from Source</a> ·
  <a href="#license-and-attribution">Licenses &amp; Upstream</a> ·
  <a href="#support-hatch">Support</a>
</p>

<p align="center">
  <img src="docs/media/hatch-extraction.webp" width="720" alt="Hatch Mode: extract, verify, reclaim. The archive shrinks as each part is extracted and verified, so storage never holds both the full archive and all extracted files at once" />
</p>

> [!NOTE]
> **Unofficial Android port — Built on [HatchZip](https://github.com/xevrion/hatchzip)** ([hatchzip.dev](https://hatchzip.dev)).
> Hatch is an independent, community-maintained Android app embedding the upstream Rust extraction engine (`hatchzip-core`) via JNI so large archives shrink as they unpack — letting you extract massive downloads when your phone does not have room for both the archive and the extracted files at the same time. Please report Android app issues here rather than on the upstream HatchZip repository.

## Features

- **In-place archive extraction** — Checks free space up front, extracts from the end, truncates or deletes finished archive bytes as files land safely on disk (using per-file and per-directory `fsync` for Android FUSE safety), and supports crash-safe **pause, resume, and restore** (ZIP, 7z, RAR 4/5 in Full builds, TAR, `.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.tar.lz4`, double-compressed streams, `.ar` / `.deb` packages, `.iso` disc images (ISO 9660 and UDF), and split `.001` / `.z01` / `.partN.rar` volumes). `.rpm` packages extract with the archive kept.
- **Separate extract modes** — **Extract here**, **Extract to folder**, and **Extract to…** folder picker, plus inspecting archives and extracting single files or folders directly.
- **Multi-format archive creation** — Create `ZIP`, `7Z`, `RAR`, `TAR`, `TAR.GZ`, `TAR.BZ2`, `TAR.XZ`, `TAR.ZST`, `TAR.LZ4`, and single-stream compressed files with configurable compression levels and password encryption (`AES-256`, `AES-128`, `ZipCrypto`, and 7z/RAR encrypted filenames). RAR archives (RAR 5, optionally solid and split into parts) are made in **both** flavors with [OpenRAR](#about-rar-support).
- **Simultaneous tasks** — Run several compressions and extractions at once; each one can be paused or cancelled on its own, and tasks touching the same files wait their turn. Copies and moves keep running alongside them.
- **Built-in viewers & editor** — Swipeable Material 3 **image, video, and audio viewer** (pinch-zoom, rotate, Fit/Fill, frame-by-frame scrubbing, speed, loop, mute, metadata sheet), **text editor** (line-by-line mode, undo, find and replace, syntax highlighting, encodings, safe saving), and **offline sandboxed HTML viewer**. An **Edit** button hands the current photo or video to your editor app, or a video to the phone's gallery.
- **Material 3 file manager** — Adaptive single/dual-pane layout, real APK icons, picture, video and song cover thumbnails, pull-to-refresh, bookmarks, Recents (files you opened, new downloads, photos and screenshots, extracted folders and new archives, with previews), **Go to location** from Recents, bookmarks and search, recursive search, Trash with a permanent-delete toggle, Properties with SHA-256 hashing, and OLED pure-black, Dynamic Color, green and yellow themes.
- **Android/data & system folders** — Optional [Shizuku](https://shizuku.rikka.app/) support opens and changes files in `Android/data` and `Android/obb` without root. **Show system folders** lets you look around from `/` down and copy files out.
- **App Storage (SAF)** — Optional **Local storage** mode to discover and browse SAF-exposed app directories (Termux, emulators, etc.) with Home storage bars and full cross-storage Copy/Cut/Paste.
- **Network (FTP / FTPS / SFTP & Wi-Fi FTP Server)** — Optional **Network** tab with FTP, FTPS (explicit/implicit TLS), and SFTP (password & SSH key auth + remote disk space bars), a built-in **Access from network** local Wi-Fi FTP server with a QR code to connect, and persistent Home server shortcuts even when the tab is hidden.
- **24 languages** — English plus 23 translations, switchable per app in Android's language settings without changing the phone's language.
- **Private & offline-first** — Zero ads, zero analytics, and zero telemetry. Network permissions are used strictly for FTP/SFTP servers you configure or the local Wi-Fi FTP server you start.

<p align="center">
  <img src="docs/media/hatch-info.webp" width="720" alt="Two ways to extract. Standard Mode keeps the original archive and needs extra storage for the extracted files. Hatch Mode shrinks the archive from its tail as files are extracted and verified" />
</p>

## Website & Official Downloads

The official website for **Hatch for Android** is **[hatchapp.pages.dev](https://hatchapp.pages.dev)** — static, ad-free, and zero telemetry, with direct links to releases, [download verification](https://hatchapp.pages.dev/verify), and the [privacy policy](https://hatchapp.pages.dev/privacy).

> [!IMPORTANT]
> **Official sources only:** Hatch is distributed **only** through **[Google Play](https://play.google.com/store/apps/details?id=io.github.xnick417x.hatch)**, **[github.com/Xnick417x/Hatch/releases](https://github.com/Xnick417x/Hatch/releases)** and **[hatchapp.pages.dev](https://hatchapp.pages.dev)**. Any other website claiming to be Hatch or offering Hatch APKs is **not affiliated with this project** and should not be trusted. Always verify APKs downloaded outside Google Play against `SHA256SUMS.txt`.
>
> *(Upstream HatchZip's official website is [hatchzip.dev](https://hatchzip.dev). Hatch is an independent, unofficial Android app built on HatchZip.)*

<!-- Optional: add this line to the top navigation row next to Downloads -->
<!-- <a href="https://hatchapp.pages.dev">Website</a> · -->

## Downloads

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=io.github.xnick417x.hatch"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" width="320" alt="Get it on Google Play" /></a>
</p>

- **[Google Play](https://play.google.com/store/apps/details?id=io.github.xnick417x.hatch)**: the Full version, free, with automatic updates.
- **[GitHub Releases](https://github.com/Xnick417x/Hatch/releases)**: signed Full and FOSS APKs with `SHA256SUMS.txt` checksums.

> [!NOTE]
> Google Play and GitHub installs are signed with different keys, so one can't update the other. To switch, uninstall Hatch first, which also removes its settings and saved servers.

### Flavors

| Flavor | File | RAR Support | Intended Distribution |
|---|---|---|---|
| **Full** | `Hatch-android-vX.Y.Z-full.apk` | Extract (UnRAR) and create (OpenRAR) | GitHub Releases & Google Play |
| **FOSS** | `Hatch-android-vX.Y.Z-foss.apk` | Extract RAR 5 and create (OpenRAR, 100% FOSS); RAR 4 needs Full | F-Droid & GitHub Releases |

Every GitHub release includes `SHA256SUMS.txt` so you can verify downloads before installing.

## Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpg" width="160" alt="Hatch home screen" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpg" width="160" alt="File browser listing folders and files with type icons" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpg" width="160" alt="About section of Settings with version, RAR support and privacy" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.jpg" width="160" alt="Appearance and extraction settings" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.jpg" width="160" alt="Network tab with the Wi-Fi FTP server and remote servers" />
</p>

## Languages

Hatch is available in English and 23 other languages, covering the most widely spoken languages in the world:

| Language | | Language | | Language | |
|---|---|---|---|---|---|
| Arabic | `ar` | Hindi | `hi` | Spanish | `es` |
| Bengali | `bn` | Indonesian | `in` | Swahili | `sw` |
| Chinese (Simplified) | `zh-rCN` | Japanese | `ja` | Tamil | `ta` |
| Chinese (Traditional) | `zh-rTW` | Korean | `ko` | Telugu | `te` |
| Filipino | `tl` | Marathi | `mr` | Thai | `th` |
| French | `fr` | Persian | `fa` | Turkish | `tr` |
| German | `de` | Portuguese (Brazil) | `pt-rBR` | Urdu | `ur` |
| | | Russian | `ru` | Vietnamese | `vi` |

Hatch follows your phone's language. To use a different language for Hatch only, open **Settings › System › Languages › App languages › Hatch** (Android 13 and newer). Right-to-left languages (Arabic, Persian, Urdu) mirror the whole layout.

The translations were written with AI assistance and checked automatically for missing strings, placeholders and plural forms, but not yet by native speakers, so some wording may feel off. Corrections are very welcome: each screen's text lives in `android/<module>/src/main/res/values-<code>/strings.xml`, next to the English original in `values/strings.xml`. Open an issue or a pull request with the improved text.

## About RAR support

> [!NOTE]
> Hatch makes RAR archives with **[OpenRAR](https://github.com/geometric-dev/openrar)** (MIT), an independent, open-source, **clean-room** implementation of the published RAR 5.0 format. It contains no UnRAR or WinRAR code, so it is in both flavors, including the 100% FOSS build. The FOSS build also uses it to open and extract RAR 5 archives, with the archive always kept; older RAR 4 archives need the Full build, which extracts with UnRAR. Hatch's own changes to it (in the [Xnick417x/openrar](https://github.com/Xnick417x/openrar) fork Hatch builds from, and offered upstream) were written only from OpenRAR's own code and documentation, and tested with 7-Zip, unrar and bsdtar as outside tools; no other RAR implementation's source was read.
>
> Neither Hatch nor OpenRAR is affiliated with or endorsed by RARLAB or win.rar GmbH. "RAR" and "WinRAR" are trademarks of their respective owners and are named here only to describe the file format. RAR creation is new in Hatch: archives are checked against 7-Zip, unrar and bsdtar, but keep a copy of anything important until you have checked the archive opens.

## Building from Source

With JDK 21+, the Android SDK and NDK, Rust and `cargo-ndk` installed, run this in the `android/Hatch/` folder:

```sh
./gradlew assembleFullDebug -Phatchzip.rar=true
```

Clone with `git clone --recurse-submodules` (or run `git submodule update --init` in an existing clone): OpenRAR is a submodule. [android/Hatch/README.md](android/Hatch/README.md) has the exact versions, the build without UnRAR, tests and signed releases.

## Contributing

Issues and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) and [docs/android-architecture.md](docs/android-architecture.md) for architecture details and project conventions.

## License and Attribution

Hatch for Android is dual-licensed under either:

- **[MIT License](LICENSE-MIT)**
- **[Apache License, Version 2.0](LICENSE-APACHE)**

at your option. See [NOTICE](NOTICE) for full upstream attribution.

- **Upstream Engine:** Built on **[HatchZip](https://github.com/xevrion/hatchzip)** by [Yash Bavadiya](https://github.com/xevrion) ([hatchzip.dev](https://hatchzip.dev)), dual-licensed under `MIT OR Apache-2.0`.
- **OpenRAR (both flavors):** RAR creation, and RAR 5 extraction in the `foss` flavor, uses [OpenRAR](https://github.com/geometric-dev/openrar) by geometric-dev under the `MIT` License, built from the `third_party/openrar` submodule. See [About RAR support](#about-rar-support).
- **UnRAR (`full` flavor only):** Builds compiled with `-Phatchzip.rar=true` include UnRAR source code under the **[UnRAR License](LICENSE-UNRAR)**. Builds compiled with `-Phatchzip.rar=false` (`foss` flavor) exclude UnRAR completely and contain only open-source software.
- **Networking (`core:filesystem`):** Uses [Apache Commons Net](https://commons.apache.org/proper/commons-net/) (`Apache-2.0`), [mwiede/jsch](https://github.com/mwiede/jsch) (`BSD-3-Clause`) and [Bouncy Castle](https://www.bouncycastle.org) (`MIT`).
- **QR code (`feature:browser`):** The FTP server's code is drawn with [ZXing](https://github.com/zxing/zxing) (`Apache-2.0`).
- **Hatch Mode graphics (`hatch-extraction.webp`, `hatch-info.webp`):** By [biplov13b](https://github.com/biplov13b) / [KaiHatch](https://github.com/biplov13b/KaiHatch).
- **Helped start this journey** - [Biosprite](https://github.com/biosprite) Helped with the ui and design flow during initial development. 

## Support Hatch

<p align="center">
  <a href="https://ko-fi.com/xnick417x"><img src="https://storage.ko-fi.com/cdn/brandasset/v2/support_me_on_kofi_blue.png" width="260" alt="Support me on Ko-fi" /></a>
</p>

Thank you to everyone who uses Hatch, reports bugs, shares ideas, and helps improve it. It means a lot.

Hatch is free and has no ads. If it has been useful to you and you feel like supporting its development, you can leave a tip on Ko-fi. It's completely optional and always appreciated.

<br>

---

Hatch, an Unofficial Android version of HatchZip, is publicly maintained by Xnick417x.

Google Play and the Google Play logo are trademarks of Google LLC.
