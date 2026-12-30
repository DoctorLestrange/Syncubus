<div align="center">

<img src="assets/syncubus_banner.svg" alt="Syncubus" width="560" />

**A modern, encrypted cloud file manager for Android — powered by rclone.**

[![Release](https://img.shields.io/badge/Release-v0.4.3-6B3FA0?style=for-the-badge)](https://github.com/DoctorLestrange/Syncubus/releases/latest)
[![rclone](https://img.shields.io/badge/rclone-v1.76.1-008B90?style=for-the-badge)](https://rclone.org/)
[![Android](https://img.shields.io/badge/Android-6.0%2B%20(API%2023%2B)-1F2937?style=for-the-badge&logo=android&logoColor=3DDC84)](#installation)
[![License](https://img.shields.io/badge/License-GPLv3-6B3FA0?style=for-the-badge)](./LICENSE)

[Screenshots](#screenshots) · [Features](#features) · [Installation](#installation) · [Usage Guide](./USAGE.md) · [Changelog](./CHANGELOG.md) · [Security](#security) · [Intents](#automation--intents) · [Building](#building-from-source)

</div>

---

Syncubus brings full-featured **rclone** cloud management to Android in a **100% Kotlin** codebase with a clean, neutral **Material 3** interface, a **non-recoverable password vault**, **recursive and cross-remote search**, automated background sync tasks, verified in-app updates, and built-in media/file serving.

> Maintained by [**DoctorLestrange**](https://github.com/DoctorLestrange) · Forked from [Round Sync](https://github.com/newhinton/Round-Sync) (v2.5.6)

---

## Screenshots

<div align="center">

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/screenshot_welcome.png" alt="Welcome & Permissions" width="250" /><br />
      <sub><b>Welcome &amp; Permissions</b><br />Single-screen setup with clear explanations</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshot_remotes.png" alt="Remotes" width="250" /><br />
      <sub><b>Remotes</b><br />Pinned remotes, global search &amp; Material 3 tabs</sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshot_vault.png" alt="Password Vault" width="250" /><br />
      <sub><b>Password Vault</b><br />Non-recoverable Argon2id + AES-256-GCM unlock</sub>
    </td>
  </tr>
</table>

</div>

---

## Features

| Capability | Highlights |
| :--- | :--- |
| **🔐 Password Vault** | Non-recoverable encryption for `rclone.conf`, tasks, triggers, and sensitive settings using **Argon2id** (64 MiB, 64-byte salt) + **AES-256-GCM**. Optional hardware-backed **biometric unlock** (with password fallback), configurable auto-lock, exponential backoff, and screenshot blocking (`FLAG_SECURE`). |
| **🔎 Smart Search** | **Recursive folder search** inside any open directory (toggleable *Recursive* chip) plus **Global Search** across all non-hidden remotes with streaming results, type/remote filters, direct open/stream, and the full three-dot file action menu. |
| **☁️ Multi-Cloud Access** | Manage Google Drive, OneDrive, Dropbox, S3, SFTP, WebDAV, Nextcloud, FTP, crypt remotes, and any other provider supported by **rclone v1.76.1** via UI setup or config import. |
| **⭐ Favorites** | Star files and folders from any remote or Global Search result into a dedicated **Favorites** section with search, type/remote filters, sorting, direct open/stream, vault sync, and backup export/import. |
| **📁 Full File Manager** | Browse, preview, download, upload, copy, move, rename, and delete files and folders — including local storage, SD cards, and USB drives via **Storage Access Framework (SAF)**. |
| **🔄 Tasks & Triggers** | Run **Sync** or **Copy** tasks on a schedule or interval, with Wi-Fi-only transfers, idle-trigger options, notifications, and third-party automation intents. |
| **📡 Streaming & Serving** | Stream media directly or serve any remote locally over **HTTP**, **WebDAV**, **FTP**, or **DLNA**. |
| **🎨 Theme Engine & AMOLED** | Light, Dark, pure-black **AMOLED**, and System themes with **10 dual-tone accent palettes**, adaptive & monochrome icons, and separate **Material You** modes (**Light**, **Dark**, **AMOLED**) on Android 12+. |
| **🛡️ Verified Updates** | Optional GitHub Releases update check that validates HTTPS redirects, `SHA256SUMS.txt`, package ID, and signing certificate before offering an install. |
| **⚡ Modern Kotlin & Native Build** | **100% Kotlin** (`2.5.0`) on **AGP 9.5.3** / **Gradle 9.9.4**, shipping **rclone v1.76.1** built with **Go 1.27.5** and **NDK r30** (**16 KB ELF page-size alignment**). |

---

## Security

Syncubus is built with privacy and zero-knowledge storage in mind:

- **Non-recoverable Password Vault:** Your master password, hash, and derived encryption key are **never written to disk**. Only `vault_meta.json` (format version, KDF parameters, and a random 64-byte salt) is stored in plaintext.
- **Strong Cryptography:** Key derivation uses **Argon2id** (RFC 9106 — 64 MiB memory, 3 iterations, parallelism 2) with **AES-256-GCM** authenticated encryption (random 12-byte IV, 128-bit auth tag, domain-separated AAD) and journaled rollback during password rotation.
- **Optional Biometric Unlock:** Uses Android Keystore hardware-backed **Class 3 (`BIOMETRIC_STRONG`)** biometrics to wrap only the 32-byte vault master key with salt-bound AAD — never the password — with master password fallback always available.
- **Backup Protection:** Android Auto Backup and device-to-device transfers are disabled (`allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules`) so backups cannot exfiltrate sensitive app data.
- **End-to-End Cloud Encryption:** Pair Syncubus with rclone **crypt** remotes to encrypt file names and contents before they ever leave your device.

> See [USAGE.md — Password Vault & Security](./USAGE.md#password-vault--security) for setup and locking details, and [SECURITY.md](./SECURITY.md) for reporting vulnerabilities.

---

## Installation

Download the APK for your device from the [**latest GitHub Release**](https://github.com/DoctorLestrange/Syncubus/releases/latest) (SHA-256 checksums are included in `SHA256SUMS.txt`).

| Architecture | Typical Devices | APK Filename Pattern |
| :--- | :--- | :--- |
| **ARM 64-bit** *(recommended)* | Most modern phones & tablets | `syncubus_v<version>-oss-arm64-v8a-release.apk` |
| **ARM 32-bit** | Older ARM devices | `syncubus_v<version>-oss-armeabi-v7a-release.apk` |
| **x86 64-bit** | Emulators, Chromebooks, x64 PCs | `syncubus_v<version>-oss-x86_64-release.apk` |
| **x86 32-bit** | Older TV boxes & tablets | `syncubus_v<version>-oss-x86-release.apk` |
| **Universal** | Works on all ABIs (larger download) | `syncubus_v<version>-oss-universal-release.apk` |

- **Minimum requirement:** Android 6.0+ (API 23+) with touch or mouse input.
- If you aren't sure which ABI your device uses, pick **`universal`**.

---

## Usage

Read the full [**Usage Guide (`USAGE.md`)**](./USAGE.md) for step-by-step instructions on:

- Adding remotes and importing `rclone.conf`
- Browsing, managing, sharing, and serving files
- Using **Recursive Search** and **Global Search across all remotes**
- Setting up **Sync / Copy / Bidirectional tasks** and scheduled **Triggers**
- Enabling, unlocking, and configuring the **Password Vault**
- Customizing themes, **Dynamic Colors**, **SAF / Virtual Content Provider**, proxies, and backups
- Troubleshooting common issues

---

## Automation & Intents

You can trigger any configured Syncubus task from automation apps like Tasker, MacroDroid, or ADB. Create a task first, then copy its ID from the task's three-dot menu.

| Field | Value |
| :--- | :--- |
| **Package** | `com.doctorlestrange.syncubus` |
| **Class** | `ca.pkay.rcloneexplorer.Services.SyncService` |
| **Action** | `START_TASK` |
| **Extra (`Int` or `Long`)** | `task` = `<taskId>` |
| **Extra (`Boolean`, optional)** | `notification` = `true` / `false` *(ignored; not currently read by `SyncService`)* |

> **Security note:** External task triggers are **disabled by default**. Enable **Settings → Security & Vault → Allow external task triggers** to allow Tasker/ADB intents. If the Password Vault is locked when a scheduled trigger or `START_TASK` intent fires, Syncubus skips the run (scheduled triggers display a *"Vault locked"* notification) until you unlock the app. App windows also hide non-system overlays (`HIDE_OVERLAY_WINDOWS`) on Android 12+ on sensitive screens.

---

## Building from Source

### Prerequisites
Version pins are defined in [`gradle.properties`](./gradle.properties) and [`build.gradle`](./build.gradle):

- **JDK 17+** (uses Gradle wrapper `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`)
- **Go `1.27.5`** (in your `PATH`)
- **Android SDK** (`compileSdk 34`, `build-tools 35.0.0`) and **NDK `30.0.16248370`**
- **rclone `v1.76.1`** *(fetched automatically during the Gradle native build)*

### Build Commands

```sh
# Debug APK
./gradlew assembleOssDebug

# Release APK (splits per ABI + universal)
./gradlew assembleOssRelease

# Unit tests
./gradlew testOssDebugUnitTest
```

To sign release builds locally, set these environment variables before running `assembleOssRelease`:

- `SYNCUBUS_KEYSTORE` — path to your `.keystore` file
- `SYNCUBUS_KEY_ALIAS` — signing key alias
- `SYNCUBUS_STORE_PASSWORD` — keystore password
- `SYNCUBUS_KEY_PASSWORD` — key password

---

## Contributing

Contributions, bug reports, and ideas are welcome! Please read [CONTRIBUTING.md](./CONTRIBUTING.md) before opening a pull request. Be respectful — hate, discrimination, and harassment are not welcome here.

---

## Credits & Libraries

Syncubus builds on open-source software across Go, Kotlin, and the JVM:

- [rclone](https://github.com/rclone/rclone) — core engine powering every cloud operation ([donate to rclone](https://rclone.org/donate/))
- [Kotlin](https://kotlinlang.org/) & [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) — primary language (100% Kotlin app & `safdav` modules) and task/trigger JSON serialization
- [Jetpack AndroidX](https://developer.android.com/jetpack) (AppCompat, Biometric, Browser, CardView, ConstraintLayout, DataStore Preferences, DocumentFile, Lifecycle Process, Preference KTX, RecyclerView, SplashScreen, WorkManager) & [Material Components](https://github.com/material-components/material-components-android)
- [BouncyCastle](https://www.bouncycastle.org/) (`bcprov-jdk18on`) — pure-JVM Argon2id key derivation compatible back to API 23
- [OkHttp](https://square.github.io/okhttp/) — HTTP client for local RCD communication and verified GitHub Release checks
- [Jackson](https://github.com/FasterXML/jackson) — streaming JSON parsing for recursive/global search, RCD responses, and update metadata
- [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) — embedded local WebDAV server backing SAF remotes (`safdav`)
- [rfc3339parser](https://github.com/x0b/rfc3339parser) — RFC 3339 timestamp parsing
- [Glide](https://github.com/bumptech/glide) — image and thumbnail loading
- [MarkdownJ](https://github.com/myabc/markdownj) — renders the bundled [`CHANGELOG.md`](./CHANGELOG.md) inside the app
- [Material Design Icons](https://github.com/Templarian/MaterialDesign)
- [Toasty](https://github.com/GrenderG/Toasty)
- Icons in `docs/` courtesy of [Flaticon](https://www.flaticon.com) ([Smashicons](https://www.flaticon.com/authors/smashicons), [Freepik](https://www.flaticon.com/authors/freepik))

---

## License

Syncubus is released under the [**GPLv3 License**](./LICENSE). Community contributions are licensed under the MIT license (see also [`LICENSE_rcloneExplorer-1.7.4`](./LICENSE_rcloneExplorer-1.7.4)).

---

## About & Lineage

**Syncubus** is developed and maintained by [**DoctorLestrange**](https://github.com/DoctorLestrange).

It descends from a lineage of open-source Android rclone clients:

`rcloneExplorer` ([patrykcoding](https://github.com/patrykcoding)) → `RCX` ([x0b](https://github.com/x0b)) → `Round Sync` ([newhinton](https://github.com/newhinton)) → **Syncubus** ([DoctorLestrange](https://github.com/DoctorLestrange))

> If you distribute a modified fork of Syncubus, please use a distinct app name, icon, and package ID (`applicationId`), with clear attribution to avoid confusing users.
