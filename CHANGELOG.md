# Changelog

All notable changes to **Syncubus** are documented here.
For release downloads and SHA-256 checksums, see [GitHub Releases](https://github.com/DoctorLestrange/Syncubus/releases).

***

### 0.2.3
* **New (Biometric Unlock):** Added optional hardware-backed **biometric unlock** for the Password Vault (`androidx.biometric:biometric:1.1.0`, `BIOMETRIC_STRONG` Class 3 `CryptoObject` wrapping only the 32-byte vault master key with salt-bound AAD — never the password)
* **New (Security Settings):** Added the **Biometric unlock** toggle under **Settings → Security & Vault** with live hardware/enrollment feedback; automatically clears enrollment on vault setup/disable, password rotation, or biometric enrollment changes (API 24+)
* **New (Password Fallback):** Master password input and **Unlock** button always remain available on the unlock screen, handling cancellations, lockouts, removed biometrics, and invalidated keys gracefully
* **Docs:** Updated `README.md`, `USAGE.md`, and `SECURITY.md` to document optional biometric unlock, and updated the Syncubus banner

***

### 0.2.2
* **Fix (Release Startup Crash / R8):** Added explicit `<init>()` keep rules for `androidx.room.RoomDatabase`, `androidx.work.InputMerger`, `com.bumptech.glide.module.GlideModule`, and `com.fasterxml.jackson.core.type.TypeReference` so R8 full mode preserves `WorkDatabase_Impl()` and `InputMerger` constructors
* **Chore (Public Readiness):** Updated `SECURITY.md` to document the opt-in Password Vault and shipped SAF provider, updated `CONTRIBUTING.md`, issue templates, and `lint.yml` from `master` to `main` and current toolchain versions, hardened `.gitignore` for signing keys/secrets/`rclone.conf`, and removed unused legacy `app/src/rcx/CrashLogger.kt` and `BuildConfig.CLI`

***

### 0.2.1
* **Fix (Release Crash & R8):** Added `-dontoptimize` to `proguard-rules.pro` (restoring `v0.1.4`'s R8 safety profile under AGP 9) to stop aggressive cross-library class merging, and added explicit keep rules for `de.felixnuesse.**`, `io.github.x0b.safdav.**`, `com.fasterxml.jackson`, `androidx.startup`, `ProcessLifecycleInitializer`, `WorkManagerInitializer`, and `Fragment` constructors
* **Fix (Startup Lifecycle):** Guarded `MainActivity.onResume()` and `onPostCreate()` against uninitialized `lateinit` fields when redirecting to `OnboardingActivity` and finishing during `onCreate()`
* **Fix (Updates & Dependencies):** Replaced `com.github.Sharkaboi:AppUpdateChecker` (flagged as `NonFreeNet` by IzzyOnDroid's dependency scanner) with a direct `OkHttpClient` GitHub Releases API check and numeric semantic version comparison

***

### 0.2.0
* **Internal (Kotlin Migration):** Migrated the entire `app` and `safdav` modules (including tests) from Java to Kotlin — zero Java sources remain
* **New (Toolchain & rclone):** Upgraded to Gradle `9.9.4`, AGP `9.5.3`, Kotlin `2.5.0`, Go `1.27.5`, Android NDK `r30`, and **rclone** `v1.76.1`
* **Fix (Streaming):** Fixed invalid `--vfs-cache-mode reads` flag, switched to direct in-memory HTTP VFS streaming (`--vfs-cache-mode off` with chunked reads and buffering), removed the sticky `StreamingService.isDestroyed` flag that broke subsequent streams, and ensured active stream processes stop cleanly
* **Fix (OAuth & Auth):** Switched OAuth token renewal to non-interactive config updates with non-TTY prompt handling matching rclone `v1.76.1`
* **Fix (Vault & Security):** Batched recursive search updates to avoid abrupt auto-locking, switched `VaultSessionGuard` to `SystemClock.elapsedRealtime()`, added write-ahead rekey rollback recovery (`vault_rekey.journal`), decrypted all envelopes before writing plaintext, wiped VFS cache/sensitive prefs/SQLite on lock, and persisted backoff across restarts
* **Fix (Core Engine, RCD, VCP & safdav):** Drained stdout/stderr pipes across `Rclone`, hardened `RcloneRcd` for rclone `v1.76.1` JSON fields and thread safety, fixed `VirtualContentProvider` search projection crashes, FD leaks, and `CountDownLatch` waits, and fixed URI/path/WebDAV handling in `safdav`
* **Fix (Workers, Services & UI):** Migrated `SyncService` and `ThumbnailsLoadingService` off `IntentService`, fixed rclone notice stats parsing and Android 12+ background triggers, hardened manifest/R8 rules, and fixed explorer lifecycle/RecyclerView crashes, missing search button visibility, download deadlock, drawer back press, rotation state, and adapter bugs
* **Fix (CI Security):** Removed compromised `tj-actions/changed-files` usage, fixed shell injection in translations workflow, added least-privilege `permissions: contents: read`, and aligned OkHttp dependencies

***

### 0.1.4
* **Fix (Breadcrumbs & Theme):** Fixed `CrumbView` being inflated with `applicationContext` instead of the themed Activity context, built the breadcrumb pill `GradientDrawable` and resolved `?attr/colorPrimary` directly from the Activity theme with fallbacks, and switched remote icon loading in `RemotesRecyclerViewAdapter` / `ShareRemotesRecyclerViewAdapter` to `AppCompatResources.getDrawable()`
* **Fix (File Explorer & Import):** Guarded `FileExplorerFragment`, `MainActivity.onRemoteClick()`, and `AppShortcutsHelper` against null state / lifecycle races, stopped double-starting `ThumbnailsLoadingService`, moved `RemoteConfigHelper.enableSaf()` off the main thread after import, drained `stderr` in `Rclone.getDirectoryContent()` with safe `opt*` JSON parsing, hardened `FileItem` date/size/mime handling, and fixed the `DeleteRemote` drawer-pinned preference bug in `RemotesFragment`

***

### 0.1.3
* **Fix (Vault):** Added `.bak`/`.old` rollback for atomic writes and password changes, `OutOfMemoryError` handling, `@Synchronized` password verification, aborted plaintext wipe if sync fails on lock, and guarded external pickers/OAuth flows against immediate re-locking
* **Fix (Remote Config):** Stopped `configUpdate()` from double-obscuring passwords on remote edits, URL-encoded proxy credentials, drained subprocess stdout/stderr pipes to prevent deadlocks, added `.bak` rollback and temp-file cleanup on zip imports, fixed edit-mode fall-through and suffix selection, and synced config changes to the Password Vault
* **Fix (SAF & VCP):** Stopped closing returned `MatrixCursor`s in try-with-resources, fixed stream/copy leaks and null checks, escaped WebDAV XML output, fixed inverted `rcdService` waits, path boundary checks, sorting decode bounds, and pipe transfer cleanup
* **Fix (Services & Workers):** Registered `SyncRestartAction` (`exported="false"`), fixed notification tap targets and notification ID collisions (`190`/`191`, `143`/`144`), hardened `EphemeralWorker`/`SyncWorker`/`RcdService`/`StreamingService`/`ThumbnailsLoadingService`, fixed `StatusObject` error/progress parsing, and ensured `UpdateWorker` always queries GitHub for newer releases
* **Fix (UI & Fragments):** Fixed inverted date/size sorting, `SharedPreferencesBackup` crashes and partial-backup overwrites, duplicate alarm check in `PermissionFragment`, `ServeDialog` double-show, app shortcut matching by `remote.name`, off-UI-thread remote loading in `GlobalSearchActivity`, `UpdateUserchoiceReceiver` validation, and multiple RecyclerView/fragment/dialog crashes
* **Fix (Theme & Unlock):** Fixed double IME padding on `VaultUnlockActivity` (`setDecorFitsSystemWindows(false)`), fixed invisible icons across light and dark modes (preserving cutout logos and Glide thumbnails), updated breadcrumb pills and `dialog_number_picker` popup background, aligned remaining toolbars to neutral `colorSurfaceVariant`, and fixed a broken constraint in `fragment_share_remotes_item`

***

### 0.1.2
* **Fix:** Added `HOME`, `XDG_CONFIG_HOME`, `XDG_CACHE_HOME`, and `TMPDIR` to `rclone` subprocess environments, drained `stderr` in parallel to prevent pipe deadlocks, and restricted `isConfigEncrypted()` to encryption error markers — fixing missing remotes after config import
* **Fix:** Made config replacement atomic with `getFD().sync()` and fallback copy, synced imported/decrypted/edited `rclone.conf` immediately to the Password Vault, deferred imports if the vault auto-locked while the file picker was open, refreshed the drawer and remotes screen after decrypt/import, and added imported remote count feedback
* **Fix:** Enabled `adjustResize`, scrollable viewport, and IME/system-bar insets on **VaultUnlockActivity** so the password field and **Unlock** button stay above the keyboard
* **New:** Replaced the purple theme with a clean, neutral Material 3 UI (`#F8F9FA` light / `#0F1115` dark) with restrained slate-teal accents, flat outlined toolbars and remote cards, neutral splash screen and nav header, readable breadcrumbs, and adaptive monochrome toolbar icons

***

### 0.1.1
* **Fix:** Preserved explicit task and trigger IDs when unlocking the Password Vault so scheduled triggers and Tasker/ADB intents stay intact across lock/unlock cycles
* **Fix:** Made Password Vault password changes atomic using staged `.rekey` files, enforced brute-force backoff in `verifyPassword()`, deleted `rclone.conf.enc` when the last remote is removed, and flushed/wiped sensitive preferences synchronously (`commit()`)
* **Fix:** Enforced vault lock redirect across all activities on resume (`SyncubusApplication`), deferred `MainActivity` initialization until after unlock, added missing `return` after onboarding redirect, and added KDF upper bounds and POSIX-safe atomic file writes in `VaultCrypto`
* **Fix:** Prevented duplicate concurrent Argon2id dialogs and surfaced backoff wait messages in **Security & Vault** settings
* **Fix:** Made `RemoteSearchEngine` stderr buffering and total match capping thread-safe, normalized trailing slashes in result paths, and added `searchGeneration` counters in **Global Search** and **File Explorer** to ignore stale results
* **Fix:** Reported non-zero `rclone` sync exit codes and null processes accurately in `SyncWorker`, guarded cross-thread worker flags with `@Volatile`, prevented late cancelled notifications after success, and restricted `TriggerService` to `exported="false"`
* **Docs:** Overhauled `README.md`, replaced the old website link with a comprehensive `USAGE.md` guide, and updated the release badge

***

### 0.1.0
* **New:** Non-recoverable **Password Vault** powered by **Argon2id** (64 MiB, 64-byte random salt) + **AES-256-GCM** encrypting `rclone.conf`, tasks, triggers, and sensitive settings — no password, hash, or key is ever stored on disk
* **New:** **Global Search** across all remotes with streaming results, remote & type filters, concurrency limits, and direct jump to containing folder
* **New:** **Recursive folder search** inside the file explorer with instant local filtering, debounced `rclone lsjson --recursive` streaming, subfolder path display, and a Recursive toggle chip
* **New:** **Syncubus Violet & Cyan** Material 3 theme overhaul with optional **Material You Dynamic Colors** toggle on Android 12+
* **New:** Upgraded **rclone** to `v1.76.0` (Go `1.26`, Android NDK `27.2.12479018`) with **16 KB page-size** alignment
* **Fix:** Removed double `librclone.so` process spawn, fixed `ConcurrentModificationException` in `getRcloneEnv()`, fixed NPE in `getConfig()`, fixed background-thread `Toasty` crashes in `getRemotes()`, fixed `searchDirContent()` fall-through, fixed `ThemingPreferencesFragment` migration & listener leak, fixed dark-mode breadcrumb contrast, and disabled Android cloud backup (`allowBackup="false"`)

***

### 0.0.1
* **New:** Rebranded fork of Round Sync 2.5.6 as **Syncubus** by [DoctorLestrange](https://github.com/DoctorLestrange)
* **New:** Updated application ID (`com.doctorlestrange.syncubus`), launcher icons, navigation logo, and monochrome notification icon
* **New:** Updated GitHub links, update checker target, and attribution credits

***

## Upstream History (Round Sync / RCX)

### 1.12.0
* **New:** Support for accessing cloud files from other apps (SAF DocumentProvider)
* **New:** Support for all DocumentProviders
* **New:** Support for translations, with German as test language
* **Fix:** Crash after refreshing directory
* **Fix:** Crash when deleting remote
* **Fix:** Crash when lifecycle event occurs while creating link
* **Fix:** Crash when setting up local remote
* **Fix:** Crash when sharing file to RCX and cancelling immediately
* **Fix:** Crash when sharing file to RCX with missing permissions
* **Fix:** Crash when sharing file to RCX without name
* **Fix:** Crash when trying to access SAF content
* **Fix:** Crash when trying to authenticate an OAuth remote on devices with defective browser
* **Fix:** Crash when trying to stop failed Streaming
* **Fix:** Crash when updating local storage devices when discovering invalid or unknown devices
* **Fix:** FileNotFound being reported as SAF server error (SAFDAV)
* **Fix:** Local storage spaces not refreshing after changing storage permissions
* **Fix:** Notification for uploads/downloads showing garbage
* **Fix:** OAuth getting stuck ("Error creating remote")
* **Fix:** OneDrive configuration not working
* **Fix:** Password default length and generation algorithm
* **Fix:** Seafile DocumentsProvider access not working (SAFDAV)
* **Fix:** Slow deletions in large directories or containers
* **Fix:** Streaming getting stuck after failure
* **Fix:** Using technical name for remotes in some circumstances
* **Internal:** Appcenter error reporting has replaced Firebase
* **Internal:** Fix source build (rclone, GitHub actions)
* **Internal:** Support for rclone rcd
* **Internal:** Updated dependencies (gradle, java, rclone)

***

### 1.11.4
* **Fix:** Crash when sharing file to rcx contains garbage data, part II
* **Fix:** Crash when deleting remotes
* **Fix:** Crash when opening changelog or license on Android Lollipop. Note that Lollipop is no longer supported and will be removed in a future version. 
* **Fix:** Crash when generating link
* **Fix:** VLC not playing audio files
* **Fix:** Link, Sync and Download being displayed for local remotes
* **Fix:** RCX not working on some 64 Bit ARM devices. This might break again in a future version.

***

### 1.11.3
* **Fix:** Crash when selecting "Add Storage" on TVs and other devices
* **Fix:** Crash when sharing file to rcx contains garbage data
* **Fix:** Crash when using thumbnails
* **Fix:** Crash after granting storage permission, part II
* **Fix:** Crash when navigation gets confused
* **Fix:** Crash when creating config for meta-remotes

***

### 1.11.2
* **Fix:** Crash after granting storage permission
* **Fix:** Crash when canceling loading early
* **Fix:** Crash when importing config on device without ACTION_OPEN_DOCUMENT
* **Fix:** Crash when stream is detected as failed
* **Fix:** Crash when reading circular dependent config
* **Fix:** Crash reporting not working

***

### 1.11.1
* **Fix:** Local drives refreshing when nothing changed
* **Fix:** Local drives not cleaning up properly
* **Fix:** Renamed and generated remote names
* **Fix:** OAuth flag missing for Dropbox, Jottacloud and Mail.ru
* **Fix:** SD card SAF access errors being ignored
* **Fix:** Crash when streaming file fails
* **Fix:** Crash when having local drives enabled
* **Fix:** Crash when picking files for upload (Huawei only)

***

### 1.11.0
* **New:** Mega.nz config
* **New:** Google Photos config
* **New:** Renaming remotes
* **New:** DLNA serving
* **New:** Automatically manage alias remotes for local drives
* **New:** Show storage usage (rclone about)
* **New:** Reauthorize OAuth remotes
* **New:** Rclone 1.51.0
* **New:** Settings shortcut
* **New:** Android R support (preliminary)
* **Fix:** OneDrive configuration
* **Fix:** Streams now only start if available, otherwise fail loudly
* **Fix:** Crash when opening file
* **Internal**
   * Java 8 and Stream support
   * Rclone source build
   * Improved logging
   * InteractiveRunner Framework
   * Moved strings to external resource for translation
   
***

### 1.10.2
* **Fix:** Crash when opening file

***

### 1.10.1
* **Fix:** Thubnails not loading after device rotation
* **Fix:** Crash when importing rclone config
* **Fix:** Crash when dismissing invalid dialog
* **Fix:** Crash when streaming starting stream

***

### 1.10.0
* **New:** Proxy support (for https & http)
* **New:** Various internal refactorings
* **New:** The thumbnail size limit can now be set in the settings
* **New:** Update rclone to 1.50.2
* **Fix:** Logging settings not explaining data collection
* **Fix:** External locations listed multiple times
* **Fix:** OAuth not working on newer rclone versions
* **Fix:** Crash when streaming in background

***

### 1.9.2
* **New:** SAF DCA: faster directory lists & more
* **Fix:** Crash when upload from directory that is no longer accessible
* **Fix:** Creating a public link also toggles "wrap filenames"
* **Fix:** OAuth configurations not working

***

### 1.9.1
* **New:** Update to Rclone v1.49.5
* **Fix:** Crash in LoadingDialog
* **Fix:** Rclone serve not starting correctly
* **Fix:** Crash from robotest (#23)

***

### 1.9.0
* **New:** Update to Rclone v1.49.4
* **New:** Preview of Storage Access Layer for rclone (allows access to Storage Access Framework locations from rclone/rcloneExplorer)
* **New:** Support for creating union remotes
* **Fix:** Crash when no compatible streaming app is installed
* **Fix:** Crash on LoadingDialog
* **Fix:** Crash on Android 5.1.1 for remotes with time zones
* **Fix:** Crash in hide remotes dialog
* **Fix:** Security issue when using thumbnails (details see wiki)

***

### 1.8.2
* **New:** Update to Rclone v1.49.3
* **New:** Improved Android 10 support: Streaming now works with third party players
* **New:** Improved Android TV support: App no longer crashes on unsupported link types and will show up on your home screen if installed
* **New:** Support more external storage options when selecting files for upload
* **New:** Updated dependencies and migrated to AndroidX
* **Fix:** Crash when selecting inaccessible storage location

***

### 1.8.1 (previously released as 1.7.5-android10test)
* **Fix:** Rebuild with go1.13 for Android 10 testing

***

### 1.8.0 (previously released as v1.7.5)
* First Release with non-conflicting package name
* **New:** Update to Rclone v1.49.1
* **New:** Support for devices with x86_64 cpu and new Android W^X policy
* **New:** Import external config files automatically by placing them on external storage in ```Android/data/``````ca.pkay.rcloneexplorer.x0b``````/files/rclone.conf```
* **New:** Fix files with mime type application/octet-stream if they have a playable extension
* **Fix:** Crash when folder to large
* **Fix:** Onedrive config has been removed from ui because it is no longer compatible with rclone
