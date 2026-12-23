# Changelog

All notable changes to **Syncubus** are documented here.
For release downloads and SHA-256 checksums, see [GitHub Releases](https://github.com/DoctorLestrange/Syncubus/releases).

***

### 0.2.5
* **New (Global Search File Actions):** Tapping a **file** in **Search All Remotes** now directly **streams** audio/video or **downloads and opens** other files instead of only jumping to the containing folder; tapping a **folder** opens it directly in the explorer with full breadcrumbs
* **New (Global Search Overflow Menu):** Added the **three-dot (`⋮`) action menu** to every Global Search result with `Properties`, `Open as`, `Download`, `Move` (opens the containing folder in move mode), `Rename` (updates the match and any descendant results in place), `Delete`, `Link`, `Serve`, `Sync`, and `Open containing folder` for files
* **Improvement (Shared File Actions):** Extracted `RemoteFileActions` so `FileExplorerFragment` and `GlobalSearchActivity` share identical streaming, download/open, link, serve, sync, delete, and popup-menu visibility logic, with locale-aware dialogs, `StreamingService` cleanup on player exit, and pending rename/download/sync state preserved across rotation
* **Fix (MIME, Dialogs & Breadcrumbs):** Added extension-based MIME fallback for blank/`application/octet-stream` entries on non-crypt remotes in `RemoteSearchEngine` and `FileItem` (avoiding folder dots in filenames); fixed `OpenAsDialog` listener attachment when launched from an `Activity`; fixed `FileExplorerFragment` breadcrumb generation when opening a deep folder from Global Search (`savedInstanceState == null`); applied `RemoteItem.prepareDisplay()` in Global Search chips/badges; and added unit tests in `RemoteFileActionsTest`

***

### 0.2.4
* **Fix (UI, Explorer & RemoteConfig):** Fixed `DynamicRemoteConfigFragment` form container wiping the save FAB and stacking cards on top of each other; preserved form/filter/rotation state across `DynamicRemoteConfigFragment`, `TaskActivity`, `TriggerActivity`, `GlobalSearchActivity`, `RemoteFolderPickerFragment`, `ServeDialog`, `NumberPickerDialog`, `RemotePropertiesDialog`, and `OnboardingActivity`; handled `MAIN_ACTIVITY_START_*` intents in `MainActivity.onNewIntent()`; validated ZIP backup JSON before overwriting `rclone.conf`; fixed recursive-search rename paths, breadcrumb resets, move-mode toolbar restore, popup menu visibility order, and vault-lock checks before opening files/streams/links; fixed `SettingsActivity` rotation destroying active sub-fragments; stopped `FilePropertiesDialog` cancelling hash checks on rotation; closed leaked `DatabaseHandler`s and cancelled orphaned triggers when deleting tasks; prevented `FileAccessSettingsFragment` rapid-toggle races; and fixed `SharingActivity` config checks and partial-failure cleanup
* **Fix (Vault, Biometrics & Updates):** Hardened `BiometricVaultHelper.isUsable()` against Keystore glitches and cleaned up aborted enrollment keys; added `VaultManager.unlockWithResult()` (`OUT_OF_MEMORY` feedback), clock-jump clamping on backoff, 5-minute safety cap on `isExternalFlowActive`, `RcdService.stopActiveProcess()` on lock, leftover `rclone.conf` temp wipes, `Throwable`-safe setup/rekey rollback, and background lock timer in `VaultSessionGuard`; initialized `BiometricPrompt` unconditionally in `onCreate()` for rotation survival; moved biometric key/cipher work off the main thread in `SecurityPreferencesFragment`; capped crash logs and respected logging preferences in `SyncubusApplication`; and upgraded app updates with Jackson-based asset parsing, SemVer pre-release ordering, HTTP 403 rate-limit retries, and a new `UpdateDownloadWorker` verifying HTTPS GitHub release redirects, `SHA256SUMS.txt` checksums, package name, and signing certificate before posting a safe ready-to-install notification
* **Fix (Core Engine, VCP & `safdav`):** Fixed `safdav` `PROPFIND Depth: 0` / file `href` duplication, percent-encoding, non-destructive WebDAV `MOVE` backups, chunked `PUT`/`GET`, MIME parameter stripping, locale-safe RFC 3339 timestamps, path-traversal checks, deterministic third-party provider IDs, `DocumentsContractAccess` subfolder/third-party grants, premature EOF checks, and `SafAccessProvider` liveness/socket timeout; ensured `Rclone` starts the SAF server for all operations, tracks `cat`/`rcat` pipe handles cleanly, restores interrupt flags, uses temp files with `secureDelete`, and handles inline remotes; hardened `RcloneRcd` (`Looper` check, non-JSON error handling, preemptive auth, clean shutdown, caller-thread VCP job callbacks, loopback-only port probe); fixed `VirtualContentProvider` binding/refresh, `openDocument` full paths, lock checks, `EXTRA_LOADING` notification URI, upload sticky cleanup, and 30s latch timeouts; fixed `InteractiveRunner` EOF/interleaving/buffer echo bugs, `RemoteSearchEngine` cancellation races, `Importer` `SerializationException` wrapping, and `DatabaseHandler` WAL checkpointing / cascading trigger deletes
* **Fix (Services, Workers & CI):** Ensured `RcdService` satisfies `startForegroundService()` on early exits, exposes `stopActiveProcess()`, guards `onRcdJobsUpdate()`, and synchronizes `getLocalRcd()`; guarded `StreamingService`/`ThumbnailsLoadingService` session acceptance under locks; hardened `SyncService` extras/threading; awaited `setForegroundAsync()` and used deterministic completion notification IDs and pre/post-spawn cancel checks in `SyncWorker`/`EphemeralWorker`; made `ReportNotifications` atomic and bounded; synchronized `StatusObject` and `ClearReportBroadcastReciever`; fixed `TriggerService` idle default and DB closing, `BootReciever` `goAsync()`, `WifiConnectivitiyUtil` internet capability check, and `SyncLog` byte-budget trimming; improved `.github/workflows/dependencies.yml` diff base handling and `.github/workflows/android.yml` unsigned filename notes; and removed dead `externalNativeBuild` block from `app/build.gradle`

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
* **New:** Rebranded fork of Round Sync 2.5.6 as **Syncubus**
* **New:** Updated application ID (`com.doctorlestrange.syncubus`), launcher icons, navigation logo, and monochrome notification icon
* **New:** Updated GitHub links, update checker target, and attribution credits
