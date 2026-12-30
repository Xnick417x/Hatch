# Google Play listing

Text for the Play Console, kept here so it changes with the app. Limits are Play's: title 30 characters, short description 80, full description 4000.

## Title

Hatch: Files & Unzip

## Short description

Unofficial Android file manager built on HatchZip — unzip without double space.

## Full description

Hatch for Android is an unofficial, free and open-source Material 3 file manager built on the HatchZip engine (https://github.com/xevrion/hatchzip). Archives shrink in place as your files come out, so you only need free space for the extracted files — not for both the archive and the files at the same time.

A 30 GB download that unpacks to 35 GB needs 65 GB free with other unzip apps. Hatch needs a little over 35 GB.

Extracting
- ZIP, 7z, RAR, TAR, .tar.gz, .tar.bz2, .tar.xz, .tar.zst, .tar.lz4, double-compressed streams, and split archives (.001, .part1.rar, .r00, .z01)
- Extract here, Extract to folder, or Extract to… any destination
- Checks that everything fits before changing anything and keeps a safety margin of free space throughout
- Pause at any time or resume automatically if Android stops the task — even after a restart
- Restore a paused in-place extraction back into a normal archive that any app can open
- Extract single files or folders directly from inside an archive, or install an APK inside an archive
- Password-protected ZIP, 7z, and RAR archives
- Prefer the usual way? Enable "Keep archives" to extract without modifying the original archive
- Test an archive without extracting it

Compressing
- Compress files and folders into ZIP, 7z, RAR, TAR, TAR.GZ, TAR.BZ2, TAR.XZ, TAR.ZST, TAR.LZ4, and single-stream formats
- Choose compression levels (Store through Maximum)
- Optional password encryption with AES-256, AES-128, or ZipCrypto, with hidden file names for 7z and RAR
- RAR archives come from OpenRAR, an open-source, clean-room RAR 5 implementation with no WinRAR code; not affiliated with RARLAB
- Run several compressions and extractions at the same time, each with its own Cancel, while copies and moves keep going

Built-in viewers & editor
- Swipeable image, video, and audio viewer with pinch-to-zoom, rotate, Fit/Fill, playback speed, loop, mute, frame-by-frame scrubbing, and media metadata details
- Edit button that opens the current photo or video in your editor app or gallery
- Built-in text editor (line-by-line mode, undo, find and replace, syntax highlighting, encodings) and offline HTML viewer

Managing files
- Internal storage, SD cards, USB drives, and App Storage (SAF) for apps like Termux and emulators
- Copy, cut, paste, move, rename, delete, and share with live progress and cancel
- Trash with undo, plus an option to delete permanently
- Search by name, sort, list or grid view, picture, video and song cover thumbnails, APK app icons, and hidden files
- Recents with the files you opened, new downloads, photos and screenshots, extracted folders, and archives you made
- Go to location from Recents, bookmarks, and search opens the folder and highlights the item
- Bookmarks for files and folders
- Dual-pane layout on tablets and foldables
- Optional Shizuku support to open and change Android/data and Android/obb without root, and a view of the phone's system folders to copy files from

Network & Wi-Fi transfer
- Connect to FTP, FTPS, and SFTP servers and copy or move files directly between local and remote storage
- Built-in local Wi-Fi FTP server with a QR code to connect, so you can transfer files to a PC or phone without cables

Made for every screen
- Phones, tablets, and foldables in portrait and landscape
- Light and dark themes following the system, dynamic Material You colors, green or yellow, pure black for OLED screens, and high contrast

Private by design
Hatch contains no ads, analytics, or telemetry. It collects nothing and shares nothing. All Files Access is required for core file management and to shrink archive files in place during extraction. Network permissions are used strictly when you connect to your own FTP/FTPS/SFTP servers or start the optional local Wi-Fi FTP server.

Unofficial community Android app — built on HatchZip: https://github.com/xevrion/hatchzip
Source code & releases (with SHA-256 checksums): https://github.com/Xnick417x/Hatch/releases

## Category and tags

Category: Tools. Tags: File manager, Utilities.

## Contact and policies

- Website: https://github.com/Xnick417x/Hatch
- Privacy policy: https://github.com/Xnick417x/Hatch/blob/android/PRIVACY.md
- Support / issues: https://github.com/Xnick417x/Hatch/issues

## Data safety form

- Does the app collect or share any of the required user data types? No.
- Is all of the user data collected by the app encrypted in transit? Not applicable: nothing is collected.
- Do you provide a way for users to request that their data is deleted? Not applicable.

## All files access declaration

- Core feature: full local file management, and extracting archives in place, which truncates the archive file directly on disk while it is extracted.
- Why scoped storage is not enough: the Storage Access Framework provides streams rather than direct file descriptors that can be truncated in place, and a full file manager must browse and manage files across local storage volumes.
- Video: open Hatch, browse internal storage, copy and delete a file, open an archive, extract it in place, and show the archive shrinking in the Tasks tab.

## Request install packages declaration

- Permitted category: File sharing, transfer, or management.
- Core feature: Hatch is a full local file manager and archive manager; when the user explicitly taps an `.apk` file or an `.xapk`, `.apks` or `.apkm` bundle in local storage, or an `.apk` inside an archive, Hatch hands it to Android's system Package Installer.
- Video: browse to an `.apk` file in Hatch, tap it, and show Android's system Package Installer prompt appearing (do not demonstrate self-updating the Play Store build).

## Foreground service declaration

- Type: `dataSync`, used only for user-initiated local file processing and user-configured FTP/SFTP transfers. No data is sent to the developer or any third party.
- Services:
  - `ExtractionService` runs in-place archive extraction, archive testing, or restore.
  - `FileOperationService` runs copy, move, delete, trash, compression, and FTP/SFTP file transfers.
- Both start only on explicit user action, display an ongoing notification with progress and Pause/Cancel controls, and stop automatically when finished or stopped by the user. If Android stops an extraction due to background time limits, progress is saved so it resumes cleanly from where it stopped.
- Video: start an extraction or file copy, turn the screen off and back on, and show the active notification with Pause/Cancel controls.

- Type: `connectedDevice`, used only by the optional local Wi-Fi FTP server, which lets the user's own computer or another phone on the same Wi-Fi or hotspot browse, copy and add files. No data is sent to the developer or any third party.
- Service: `LocalFtpService` starts only when the user taps Start, shows an ongoing notification with a Stop button, and stops by itself after the inactivity time the user chose (2 minutes by default).
- Video: start the server in the Network tab, connect to it from a second device, copy a file, then show the notification and stop the server.

- Type: `mediaPlayback`, used only to keep playing audio the user started in Hatch's audio player. No data is sent to the developer or any third party.
- Service: `HatchAudioService` starts only when the user plays an audio file and shows a media notification with playback controls.
- Video: play an audio file, leave Hatch, and pause it from the notification.

## Screenshots to take

Phone portrait (minimum 2 required for Play; recommended 4–6), plus optional 7-inch and 10-inch tablet screenshots:

1. Home screen showing storage cards and quick access
2. File browser with multi-selection and paste/action bar
3. Archive viewer showing contents and in-place space plan
4. Tasks tab showing an active in-place extraction shrinking an archive
5. Built-in image/video viewer or text editor
6. Network tab showing FTP/SFTP servers and local Wi-Fi FTP server
