# Architecture

Denote for Android is a native Kotlin app. Everything that must behave the
same as the desktop app (sync, encryption, the database, safe file writes)
is the desktop's own Rust code, linked into the app as a native library.

## Layers

| Layer | Where | Job |
| --- | --- | --- |
| Screens | `app/.../ui/**/*Screen.kt` | Jetpack Compose UI, Material 3, Denote's graphite and moss palette |
| View models | `app/.../ui/**/*ViewModel.kt` | Screen state as `StateFlow`; no Android UI types, so they run in JVM tests |
| Bridge (Kotlin) | `app/.../bridge/` | `DenoteBridge` interface; `JsonDenoteBridge` speaks the JSON protocol; `NativeBridge` holds the JNI functions |
| Bridge (Rust) | `bridge/` | Dispatches method names to the core; owns the vault folder, the sealed secrets file and the sync scheduler |
| Core | [`denote-core`](https://github.com/denote-io/denote/tree/main/src-tauri/core) | Sync engine and backends, crypto, SQLite database, vault file primitives |

## The bridge protocol

`NativeBridge.attach(context)` runs once at start so that HTTPS certificates are
checked by Android's trust manager (through `rustls-platform-verifier`). After
that everything goes through one native function:

```kotlin
external fun call(method: String, args: String): String
```

`args` is a JSON object. The reply is `{"ok": value}` or
`{"error": {"kind": "...", "message": "..."}}`. Failures are data, never Java
exceptions thrown from native code, and a Rust panic is caught and reported
the same way. `kind` is stable (`conflict`, `not-found`, `io`, ...);
`message` is written for the user.

There are no callbacks from Rust into Kotlin. The core bumps two counters
(`status`, `applied`) and the UI polls `events` while a screen is visible.
That keeps the JNI surface to one function and avoids threading rules for
callbacks.

Methods are listed in `bridge/src/lib.rs`. `DenoteBridge.kt` is the Kotlin
view of the same list.

## Storage on the phone

Everything is in the app's private storage (`filesDir`):

| Path | Content |
| --- | --- |
| `vaults/<name>/` | Vault files, plain Markdown, same layout as on desktop |
| `data/` | The core's SQLite database and sync staging |
| `data/sync-secrets.bin` | Sync passphrase-derived key and backend credentials, sealed |
| `sync-key.bin` | The key that seals the file above, wrapped by Android Keystore |

Backups and device transfer are turned off in the manifest: vault content
should leave the phone only through sync.

## Pairing scanner

`ScanScreen.kt` shows the camera with CameraX and reads frames with ZXing
(`PairingQr.kt`), so it works without Google Play services and no image leaves
the process. The text of the code goes to `sync.pair`, and the core does the
rest: it checks the code, connects, pins the certificate and stores the key.

## Links

`ui/editor/Links.kt` decides where a tap in a rendered note goes. The preview
turns `[[wiki links]]` into `denote-note:` links, and the editor screen takes
every tap through its own `UriHandler`, so nothing leaves the app unchecked:

- `denote-note:` links and scheme-less paths resolve against the vault's notes
  and open in the editor. A missing note shows a message instead.
- Links with a scheme (`https:`, `mailto:` and so on) ask first. **Don't ask
  again** is stored in the `links` shared preferences.

## Updates

`update/` replaces the app store, because releases live only on GitHub:

- `Updater` asks GitHub's public API for the latest release when the app opens
  and twice a day. The request carries nothing about the user or the vaults.
- An update is offered only when its version is higher and GitHub reports a
  SHA-256 for its single APK. On an unmetered network it is downloaded ahead of
  time, and only a file whose size and SHA-256 match is installed. Android itself
  refuses an APK signed with another key.
- The user allows Denote once under Android's **Install unknown apps**. On
  Android 12 and newer, updates then install without asking, only while the app is
  not visible and never over a metered network. Withdrawing the permission turns
  that off. On Android 11, or when Android insists on a confirmation, a
  notification and the vault list offer the update and the user confirms it.
- Debug builds do not look for updates, because their signature differs.

## Secrets

The desktop app keeps sync secrets in the OS keychain. On Android the bridge
seals them in a file with XChaCha20-Poly1305. The 32-byte sealing key is
generated on first launch and stored wrapped by a non-exportable AES-GCM key
in Android Keystore, so a copy of the app's files is not enough to read the
secrets.

The sync passphrase is remembered (sealed) so background sync can run
without asking. Disconnecting sync removes it.

## Editing and conflicts

Every read returns a revision (a hash of the content). A write sends the
revision it started from; the core refuses the write with `conflict` when
the file changed in between, usually because sync applied a newer version.
The editor then asks whether to keep the phone's text or load the synced
one. A note with no unsaved edits simply reloads.

Renames never replace an existing file, and deletes go to the vault's trash
folder, the same as on desktop.
