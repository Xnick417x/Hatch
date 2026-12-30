# Privacy Policy for Hatch (Unofficial, Built on HatchZip)

**Effective date:** December 30, 2026
**Package ID:** `io.github.xnick417x.hatch`
**Source code:** https://github.com/Xnick417x/Hatch
**Upstream engine:** https://github.com/xevrion/hatchzip

## Summary

Hatch (an unofficial Android file manager built on the HatchZip engine) does **not** collect, store on external servers, sell, or share any personal data. There are no ads, no analytics SDKs, no crash-reporting trackers, and no third-party telemetry.

## Data Handled on Your Device

- **Local files, media, and archives:** Hatch reads, views, edits, extracts, compresses, copies, moves, renames, and deletes files only when you explicitly request those actions. All file processing happens locally on your device.
- **App preferences & saved connections:** Settings, bookmarks, and any FTP/FTPS/SFTP server profiles you choose to save are stored solely in your device's private app storage. They are never transmitted to the developer or any third party.

## Permissions Used

- **All Files Access (`MANAGE_EXTERNAL_STORAGE`):** Required for core file manager functionality and in-place archive extraction, which shrinks the archive file directly on disk as entries are extracted.
- **Request Install Packages (`REQUEST_INSTALL_PACKAGES`):** Used strictly when you explicitly tap an `.apk`, `.xapk`, `.apks` or `.apkm` file in the file manager or inside an archive to hand it to Android's system Package Installer. Hatch never installs apps automatically or silently.
- **Network (`INTERNET`, `ACCESS_NETWORK_STATE`):** Used strictly when you explicitly connect to a user-configured FTP, FTPS, or SFTP server, open an `ftp://` link or the QR code of a Hatch FTP server, or when you manually start the optional local Wi-Fi FTP server. Hatch never initiates background connections to developer or third-party servers.
- **Foreground Services & Notifications (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `WAKE_LOCK`):** Used only while something you started is running (`ExtractionService`, `FileOperationService`, `LocalFtpService`, or audio playback) so it can show its progress and continue reliably when the screen is off.
- **Run at Startup (`RECEIVE_BOOT_COMPLETED`):** Used only to show a reminder after a restart when an extraction was left unfinished. Nothing is started by itself.
- **Change Network State (`CHANGE_NETWORK_STATE`):** Android requires it for the local Wi-Fi FTP server's service type. Hatch does not change any network settings with it.
- **Shizuku (`moe.shizuku.manager.permission.API_V23`):** Optional and off until you turn it on in Settings. It lets Hatch open and change files in `Android/data` and `Android/obb` through the separate Shizuku app, only when you ask for it.

## Third-Party Services

Hatch includes no third-party analytics, advertising, or account services. When you connect to an FTP/FTPS/SFTP server you configure, your device communicates directly with that server.

The local FTP server's QR code holds a link to `https://hatchapp.pages.dev/scan`. A phone with Hatch opens it in Hatch and connects directly to the sharing phone; a phone without Hatch opens that page in its browser. The server's address and login come after the `#` in the link, which browsers never send to the website.

The Full version includes Google's in-app update library. When Hatch opens, the library asks the Google Play Store app on your phone whether a newer version of Hatch is available. Google says the library collects device metadata, the app version and the list of installed modules for this, encrypts it, and doesn't pass it to third parties. Hatch itself sends nothing and never receives that data; it only learns whether an update exists. The FOSS version doesn't include this library.

## Children's Privacy

Hatch does not knowingly collect personal information from anyone, including children under 13.

## Changes to This Policy

Updates to this policy will be published at this URL in the public repository with an updated effective date.

## Contact

If you have questions about this privacy policy, please open an issue at:
https://github.com/Xnick417x/Hatch/issues
