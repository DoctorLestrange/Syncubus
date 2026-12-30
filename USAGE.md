# Syncubus Usage Guide

Welcome to **Syncubus** — a cloud file manager for Android powered by **rclone v1.76.1**. This guide walks you through setup, everyday file management, search, automated sync tasks, the Password Vault, theming, and troubleshooting.

---

## Table of Contents

1. [Getting Started](#getting-started)
2. [Adding & Managing Remotes](#adding--managing-remotes)
3. [Browsing & Managing Files](#browsing--managing-files)
4. [Search (Recursive & Global)](#search-recursive--global)
5. [Serving & Streaming Files](#serving--streaming-files)
6. [Tasks & Automated Triggers](#tasks--automated-triggers)
7. [Password Vault & Security](#password-vault--security)
8. [Appearance & Theme](#appearance--theme)
9. [File Access (SAF & Virtual Content Provider)](#file-access-saf--virtual-content-provider)
10. [Network, Proxy & Background Settings](#network-proxy--background-settings)
11. [Backup, Import & Export](#backup-import--export)
12. [Logging & Notifications](#logging--notifications)
13. [Automation via Intents](#automation-via-intents)
14. [Troubleshooting](#troubleshooting)

---

## Getting Started

1. Download the appropriate APK from the [latest GitHub Release](https://github.com/DoctorLestrange/Syncubus/releases/latest) (`arm64-v8a` for most modern phones, or `universal` if unsure).
2. Install the APK on your device (**Android 6.0 / API 23+**). You may need to allow installation from unknown sources for your browser or file manager.
3. On first launch, grant storage/notification permissions as prompted if you want local storage access and transfer/sync notifications.
4. Add a cloud remote or import an existing `rclone.conf` file (see below).

> **Recommended:** Once your remotes are set up, enable the [Password Vault](#password-vault--security) under **Settings → Security & Vault** to encrypt your credentials and tasks at rest.

---

## Adding & Managing Remotes

A **remote** is any cloud service, server, local folder, or encrypted wrapper that rclone can talk to.

### Option A: Add a remote in the app
1. Open the **Remotes** screen.
2. Tap the **`+`** button to choose a storage provider (e.g., Google Drive, OneDrive, Dropbox, S3, SFTP, WebDAV, FTP, Crypt, Local, etc.).
3. Follow the on-screen configuration or OAuth sign-in flow.

### Option B: Import an existing `rclone.conf`
If you already use rclone on desktop or another device:
1. Export or copy your `rclone.conf` file to your Android device.
2. Open the top-right overflow menu (`⋮`) → **Import config** (or **Settings → Import**) and select your `rclone.conf` file.
3. All configured remotes will appear immediately — even providers that don't have a dedicated UI setup wizard.

### Encrypted (`crypt`) remotes
To keep files private even from your cloud provider, create an rclone **crypt** remote layered on top of another remote (for example, `mygdrive:EncryptedVault`). Syncubus handles encryption/decryption transparently as you browse, upload, and download.

### Hiding remotes
You can hide remotes you don't want cluttering the main list. Note that **hidden remotes are also excluded from Global Search**.

---

## Browsing & Managing Files

Tap any remote to open the file explorer:

- **Open / Preview:** Tap files to view supported images, text, documents, or media.
- **Create / Upload:** Use the floating **`+`** button to open the action sheet for creating a new folder or uploading files from your device.
- **Select & Batch Actions:** Long-press items to multi-select, then **download**, **copy**, **move**, **rename**, or **delete**.
- **Breadcrumbs:** Tap any folder segment in the path bar to jump back quickly.
- **Favorites:** Star files or folders from the explorer or Global Search to access them in the **Favorites** tab, with filters, sorting, direct file open/stream, folder jump, undo on removal, and **Go to location** for write actions (`Move` / `Rename` / `Delete`).
- **Share into Syncubus:** From any other Android app, use **Share → Syncubus** to upload files directly to a remote. *(If the Password Vault is locked, Syncubus prompts you to unlock first.)*
- **Pin & Wrap Filenames:** Toggle long filename wrapping in **Settings → Look and Feel** for easier reading of nested or descriptive filenames.

---

## Search (Recursive & Global)

Syncubus includes two ways to find files quickly — both powered by a streaming **`rclone lsjson --recursive`** engine that keeps memory usage low even on huge remotes.

### 1. Recursive Search (inside the current folder)
1. Open any remote and navigate to the folder you want to search.
2. Tap the **Search** icon in the toolbar and type your query.
3. Syncubus instantly filters items already visible in the current folder, then streams matching files and subfolders recursively (with a short debounce so typing stays responsive).
4. **Filter Chip:** The **`Recursive`** chip is **ON by default**.
   - **ON:** Searches the current folder and all nested subfolders, showing each match's relative parent path as a subtitle.
   - **OFF:** Searches only the currently open folder.
5. Tapping a nested search result opens it or jumps right into its folder path with updated breadcrumbs.

### 2. Global Search (across all remotes)
1. On the **Remotes** tab, tap the search bar at the top.
2. Type your search query to search across **all non-hidden remotes** simultaneously.
3. Refine results on the fly:
   - **Type filter chips:** `All`, `Files`, or `Folders`.
   - **Remote filter chips:** Limit results to a single remote or search across all remotes.
4. Watch live progress (`Searching X/Y remotes · Z matches`):
   - **Tap a file** to stream audio/video directly or download and open other files; **tap a folder** to open it in the explorer with full breadcrumbs.
   - **Tap the three-dot (`⋮`) menu** on any result for `Properties`, `Open as`, `Download`, `Move`, `Rename`, `Delete`, `Link`, `Serve`, `Sync`, and `Open containing folder` (for files).

#### Global Search limits & safety guards
To keep searches fast and prevent runaway API calls on massive drives, defaults are capped at:
- **200 matches** per remote
- **500 matches** total across all remotes
- **45-second timeout** per remote

---

## Serving & Streaming Files

Syncubus can turn any remote into a local network server so other apps (such as VLC, Kodi, or a web browser) can stream media or mount files without downloading everything first:

- Supported protocols: **HTTP**, **WebDAV**, **FTP**, and **DLNA**.
- When active, a foreground notification shows the local address (e.g., `http://127.0.0.1:<port>`).
- Stop the server anytime from the notification or inside the app.

---

## Tasks & Automated Triggers

Use **Tasks** to automate recurring backups and folder synchronizations between local storage and remotes (or between remotes).

### Supported sync directions
| Mode | Behavior |
| :--- | :--- |
| **Sync local to remote** | Mirrors local → remote. **May delete** files on the remote that no longer exist locally. |
| **Sync remote to local** | Mirrors remote → local. **May delete** local files that no longer exist on the remote. |
| **Copy local to remote** | Copies new/modified files local → remote. **Never deletes** files (existing remote files may be overwritten). |
| **Copy remote to local** | Copies new/modified files remote → local. **Never deletes** files (existing local files may be overwritten). |

> **Tip:** Always test destructive **Sync** tasks on a non-critical test folder before pointing them at irreplaceable data.

### Scheduling with Triggers
Attach a **Trigger** to any task to run it automatically:
- **Scheduled time:** Run at a specific time on selected weekdays.
- **Interval:** Repeat every **15**, **30**, **60**, or **120 minutes**.

For reliable background execution:
- Open **Settings → General → Background work** to configure:
  - **Allow sync triggers while idle** *(enabled by default)*
  - **Transfer only on Wi-Fi** *(disabled by default)*
- Disable aggressive battery optimization for Syncubus in Android system settings if scheduled runs are delayed by your device manufacturer.

---

## Password Vault & Security

Syncubus features a **non-recoverable password vault** that protects your sensitive data at rest.

### What gets encrypted
When the vault is enabled, Syncubus encrypts:
- Your rclone configuration (`rclone.conf` → `rclone.conf.enc`)
- Saved tasks and triggers (`vault_tasks.enc`)
- Sensitive app preferences (`vault_prefs.enc`)
- Vault verification secret (`vault_secrets.enc`)

### How the cryptography works
- **Key derivation:** **Argon2id** (RFC 9106) — `64 MiB` memory, `3` iterations, `2` parallel lanes.
- **Salt:** Unique **64-byte (512-bit)** cryptographically random salt (`SecureRandom`).
- **Encryption:** **AES-256-GCM** with a fresh **12-byte IV**, **128-bit authentication tag**, and domain-separated AAD.
- **Zero stored secrets:** Your master password, hash, and derived key are **never stored anywhere**. Only `vault_meta.json` (format version, KDF parameters, and the salt) is stored in plaintext.

> [!CAUTION]
> **There is no password reset or recovery.** If you forget your master password, your encrypted remotes, tasks, and vault data **cannot be recovered**. Keep your password safe and keep an offline backup of your `rclone.conf` in a secure location.

### Vault controls (**Settings → Security & Vault**)
- **Password Vault (Enable / Disable):**
  - Enabling requires a master password of at least **8 characters** (longer passphrases are strongly recommended).
  - Disabling decrypts your data and removes vault protection (requires your current password).
- **Change Vault Password:** Re-encrypts the vault with a new password and a **fresh 64-byte salt**. *(If biometric unlock is enabled, it is automatically turned off after a password change and can be re-enabled in Settings.)*
- **Biometric unlock (optional):** Unlock faster using **Class 3 (Strong)** biometrics (`BiometricPrompt` + Android Keystore AES-256-GCM key bound to your vault salt). Only the 32-byte vault key is wrapped — your password is never stored — and the key is invalidated automatically if new biometrics are enrolled on the device (Android 7+). **Your master password always remains available** as a fallback on the unlock screen.
- **Lock Vault Now:** Immediately wipes decrypted files and the in-memory key.
- **Auto-lock timeout:** Automatically locks when Syncubus goes to the background:
  - **Immediately**
  - **1 minute**
  - **5 minutes** *(default)*
  - **15 minutes**
  - **Manual only**
- **Block screenshots & recents preview (`FLAG_SECURE`):** Prevents screenshots and hides Syncubus contents in Android's app switcher.

### Security behaviors to know
- **Exponential backoff:** Repeated wrong passwords trigger an increasing wait timer (starting at 1 second and doubling up to **30 seconds**) to slow down brute-force guesses.
- **Orphaned plaintext cleanup:** On startup, if the vault is locked, any leftover plaintext config or task rows are wiped automatically.
- **Scheduled tasks while locked:** Syncubus skips background triggers while locked and posts a ***"Vault locked"*** notification so you know a run was deferred.
- **Android Auto Backup and device-to-device transfers are disabled** (`allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules`) so sensitive app data is never uploaded unencrypted by the OS.

---

## Appearance & Theme

Customize how Syncubus looks under **Settings → Look and Feel**:

- **Theme mode:**
  - **Follow System Theme** *(default)* — with an optional **AMOLED for dark system theme** toggle
  - **Light Mode**
  - **Dark theme**
  - **AMOLED** *(pure black background)*
- **Accent color (10 palettes):** Pick from `Slate Teal`, `Ocean Blue`, `Emerald`, `Indigo`, `Violet`, `Rose`, `Amber`, `Coral`, `Sky`, or `Graphite` using the visual swatch picker.
- **Material You (Dynamic Colors):** Optional toggle on **Android 12+** *(default: OFF)* to pull wallpaper colors instead of custom accent palettes, with its own **Light**, **Dark**, and **AMOLED** mode selector.
- **Wrap filenames:** Toggle multi-line wrapping for long file and folder names in the explorer *(default: ON)*.

---

## File Access (SAF & Virtual Content Provider)

Configure local and cross-app storage integration under **Settings → File Access**:

- **Storage Access Framework (SAF):** Enable access to SD cards, USB drives, and restricted Android folders.
- **Refresh local aliases:** Keep local storage aliases synchronized automatically.
- **Virtual Content Provider (VCP):** Expose your cloud remotes through Android's document picker so other apps can open/save files directly. Advanced toggles let you declare the provider as local or grant broad access if required by legacy apps.

---

## Network, Proxy & Background Settings

Under **Settings → General**:

- **App Shortcuts:** Pick remotes or actions to pin to your home screen.
- **Language:** Override the app locale independently of your phone's language.
- **Thumbnails:** Enable/disable image thumbnails and cap the maximum thumbnail download size (default `20 MiB`) to save mobile data.
- **Proxy:** Route supported transfers (`HTTP`, `HTTPS`, `SOCKS5`) through a custom proxy host, port, and optional username/password.

---

## Backup, Import & Export

You can back up and restore your configuration from **Settings**:

- **Export:** Saves your remotes, tasks, and triggers as a password-encrypted **`.sbk`** backup (recommended, Argon2id + AES-256-GCM) or an unencrypted `.zip` archive (not recommended).
- **Import:** Restores from a previously exported `.sbk` encrypted backup, plaintext `.zip` backup, or standalone `rclone.conf`.

> **Security note:** Unencrypted `.zip` backups store cloud credentials and tokens in plaintext. External plaintext `.zip` imports disable imported triggers and require explicit review of sensitive preferences; authenticated `.sbk` backups restore your full configuration.

---

## Logging & Notifications

- **Settings → Notifications:**
  - Toggle update notifications and task report notifications.
  - Shortcut to open Android's system notification channel settings for Syncubus.
- **Settings → Logging:**
  - Toggle diagnostic logging when troubleshooting bugs.
  - **Send SIGQUIT** button to dump rclone goroutine diagnostics if a process ever appears hung.

> **Privacy note:** Redacted logs are stored inside internal app storage (`files/logs`) and securely wiped whenever the Password Vault locks. Syncubus also redacts credentials, tokens, and URL userinfo in logs, and hides non-system overlays on sensitive screens on Android 12+, but always review logs before sharing them publicly.

---

## Automation via Intents

Trigger any saved Syncubus task from **Tasker**, **MacroDroid**, **Automate**, or **ADB**:

> **Prerequisite:** External triggers are **disabled by default**. Enable **Settings → Security & Vault → Allow external task triggers** first. (Pinned home-screen shortcuts created inside Syncubus work while unlocked even with this toggle off.)

1. Create your task in Syncubus.
2. Open the task's **three-dot menu** and copy its **Task ID**.
3. Configure an Intent with:
   - **Package:** `com.doctorlestrange.syncubus`
   - **Class:** `ca.pkay.rcloneexplorer.Services.SyncService`
   - **Action:** `START_TASK`
   - **Extra `task`:** `<taskId>` *(Integer or Long)*
   - **Extra `notification` *(optional, Boolean)*:** currently ignored/unused by `SyncService`

Example via `adb`:

```sh
adb shell am startservice \
  -n com.doctorlestrange.syncubus/ca.pkay.rcloneexplorer.Services.SyncService \
  -a START_TASK \
  --el task 1
```

---

## Troubleshooting

| Issue | What to try |
| :--- | :--- |
| **"App not installed" or "Package appears to be invalid"** | Confirm you downloaded a signed release APK matching your CPU ABI (or `universal`). If upgrading from an app signed with a different key (such as Round Sync), Android requires uninstalling the old app first *(back up your `rclone.conf` first!)*. |
| **Scheduled triggers don't run on time** | Check **Settings → General → Background work**, ensure Wi-Fi-only isn't blocking cellular runs, and disable battery optimization for Syncubus in Android Settings. |
| **Trigger skipped with "Vault locked" notification** | Unlock the Password Vault inside Syncubus (or increase the **Auto-lock timeout** in **Settings → Security & Vault**). |
| **Global Search stops early or skips a remote** | Searches are capped at 200 matches/remote, 500 total, and 45s/remote. Narrow your query, tap a single remote chip, and make sure the remote isn't hidden. |
| **Forgot Password Vault master password** | By design, the password is non-recoverable. Clear app data (or reinstall) to reset Syncubus, then re-import your `rclone.conf` backup. |
| **Transfers stall or hang** | Enable logging in **Settings → Logging**, reproduce the issue, or try sending **SIGQUIT** from the same screen to inspect diagnostics. |

---

Still stuck? Open an issue on [**GitHub Issues**](https://github.com/DoctorLestrange/Syncubus/issues/new/choose) with your Android version, Syncubus version, and redacted steps to reproduce.
