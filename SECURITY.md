# Security Policy

Please report security issues privately via GitHub Security Advisories at https://github.com/DoctorLestrange/Syncubus/security/advisories or contact DoctorLestrange via https://github.com/DoctorLestrange. Please allow reasonable time for a response before public disclosure.

This is a community-maintained project without 24/7 operations or a formal third-party security audit. While we strive to follow strong security practices, we cannot offer formal guarantees — use judgment before storing highly sensitive credentials.

## Supported Versions

Only the **latest release** receives security fixes. Reports affecting older or pre-release builds are still welcome if they remain relevant.

## Security Model

Because Syncubus manages credentials and tokens for your cloud remotes as well as local storage, we consider anything a security issue that:

- allows unauthorized access to OAuth tokens, passwords, vault data, or other secrets,
- allows unintended read/write access to cloud or local content,
- allows unauthorized access to private app storage or compromises app integrity.

Syncubus relies on the Android sandbox and OS protections for its private directories and executables. Rooted devices, unlocked bootloaders, and unpatched OS vulnerabilities are explicitly out of scope, though practical mitigations are considered where feasible.

## Known Limitations & Design Trade-offs

_These behaviors are documented design choices or known limitations rather than undisclosed vulnerabilities:_

- **Password Vault is opt-in:** When enabled, `rclone.conf`, tasks/triggers, and sensitive preferences are encrypted at rest with **Argon2id** (64 MiB, 3 iterations, parallelism 2, 64-byte random salt) and **AES-256-GCM** (no password, hash, or key is persisted unless biometric unlock is explicitly enabled; forgetting the password makes vault data non-recoverable). When disabled, `rclone.conf` is stored unencrypted in Android app-private storage.
- **Biometric unlock is opt-in:** When explicitly enabled, the 32-byte vault master key (never the password) is encrypted with a non-exportable Android Keystore AES-256-GCM key requiring per-use `BIOMETRIC_STRONG` authentication (`CryptoObject`) and invalidated when new biometrics are enrolled (API 24+). Changing the vault password or disabling biometric unlock securely wipes the wrapped key blob and Keystore entry.
- **Unencrypted ZIP backups:** Exporting configuration as a ZIP archive currently produces an unencrypted file for backward compatibility. Protect exported backups appropriately (e.g., store them in an encrypted location) and avoid sharing unredacted configs in bug reports.
- **Temporary files during large transfers:** Some operations may spill temporary data to flash storage. Depending on your Android version and permissions, temporary files in shared/external cache directories may be readable by other apps holding broad storage permissions.
- **SAF / Virtual Content Provider:** When enabled, Android's Storage Access Framework provider exposes your configured remotes to other apps you explicitly grant access to. Only grant access to apps you trust.
- **Exported automation service:** `SyncService` is exported so automation apps (such as Tasker) and `adb` can trigger configured tasks via `START_TASK`. Execution is blocked while the Password Vault is locked.
