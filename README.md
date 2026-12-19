# Denote for Android

[Denote](https://github.com/denote-io/denote) on the phone: read, write and
search your Markdown vaults, and keep them in step with your computer through
Denote's end-to-end encrypted sync.

> **Android only for now.** There is no iOS app yet. The sync core is shared
> Rust, so an iOS app can reuse it later.

This is early work for [denote-io/denote#194](https://github.com/denote-io/denote/issues/194).

## Install

1. On your phone (Android 11 or newer), open the
   [latest release](https://github.com/denote-io/denote-android/releases/latest)
   and download the `.apk` file.
2. Open it. Android asks once to allow installs from your browser.

Updates install over the old version and keep your vaults. The app is not on
Google Play.

## What it does

- **Vaults on the phone.** Create a vault here, or download the ones your
  other devices sync.
- **Notes.** Browse folders, create, rename and trash notes, edit Markdown
  with autosave, preview it, search a vault, and add a line to today's daily
  note in two taps.
- **Sync without Git.** The phone joins the same sync store as Denote on your
  computer, over WebDAV or S3-compatible storage that you control. Everything
  is encrypted on the device before upload.
- **Offline first.** Notes live on the phone. Edits made offline are sent the
  next time Android reports a connection, even if the app is closed.

## What it does not do yet

- No plugins. The desktop plugin runtime is not on mobile.
- No Git or folder sync backends: those stay on the desktop. Google Drive is
  not offered on Android yet either.
- Encrypted vaults (vault-level encryption, separate from sync encryption)
  are listed but cannot be opened.
- No Tailscale Serve pairing to a desktop vault. That is the second mode in
  the issue and needs a desktop bridge that does not exist yet.
- Images and other non-text files sync, but there is no viewer for them.

## How it is built

A native Kotlin and Jetpack Compose app over a small Rust library:

```text
Compose screens -> view models -> DenoteBridge (Kotlin)
                                      |  one JNI call, JSON in and out
                                  bridge/ (Rust)
                                      |
                                  denote-core (shared with the desktop app)
```

`denote-core` is the same sync engine, database and vault file code the
desktop app runs, so both sides agree on the sync format by construction.
See [docs/architecture.md](docs/architecture.md) and [docs/sync.md](docs/sync.md).

## Build

You need:

- JDK 17 or newer
- Android SDK with platform 37.2 and NDK 28.2.13676358 (set `ANDROID_HOME`)
- Rust (via rustup) with the Android targets, and `cargo-ndk`

```bash
rustup target add aarch64-linux-android x86_64-linux-android
```

```bash
cargo install cargo-ndk --version 4.1.2 --locked
```

```bash
./gradlew assembleDebug
```

Gradle builds the Rust bridge for you. The APK lands in
`app/build/outputs/apk/debug/`. Install it on a phone running Android 11 or
newer:

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

More in [docs/development.md](docs/development.md).

## Test

```bash
cargo test --manifest-path bridge/Cargo.toml
```

```bash
./gradlew testDebugUnitTest lintDebug
```

## License

[MIT](LICENSE)
