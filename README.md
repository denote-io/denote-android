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

The app is not on Google Play, so it updates itself. When a new version is out,
the vault list offers it. Tap **Update** and allow Denote to install apps once;
on Android 12 and newer, later updates then install by themselves while you are
not using the app, or a notification offers them. Your vaults stay. Version 0.1.0 has no updater yet: install
0.1.1 or newer by hand, over the old one.

## What it does

- **Vaults on the phone.** Create a vault here, or download the ones your
  other devices sync.
- **Notes.** Browse folders, create, rename and trash notes, search a vault,
  and add a line to today's daily note in two taps. Notes open rendered
  (front matter hidden, `[[wiki links]]` shown by name); tap Edit to change
  the Markdown, which keeps headings, emphasis, code and links styled while
  you type, with autosave. New and empty notes open ready for typing.
- **Links.** Tap a `[[wiki link]]` or a relative link such as `[plan](../Plan.md)`
  to open that note. A wiki link finds a note by path or by name in any folder,
  preferring the current one. Links to websites and other apps ask first; tick
  **Don't ask again** to open them directly from then on.
- **Sync by scanning a QR code.** Show the code in Denote's Sync panel on your
  computer, scan it, and the phone syncs with the computer over your local
  network. No account, server, storage or passphrase to set up. WebDAV and
  S3-compatible storage that you control work too. Everything is encrypted on
  the device before it is sent.
- **Offline first.** Notes live on the phone. Edits made offline are sent the
  next time Android reports a connection, even if the app is closed.

## What it does not do yet

- No plugins. The desktop plugin runtime is not on mobile.
- No Git or Google Drive sync storage: those stay on the desktop.
- Encrypted vaults (vault-level encryption, separate from sync encryption)
  are listed but cannot be opened.
- The phone syncs with a paired computer only while both are on the same local
  or overlay network (such as Tailscale) and Denote is open on the computer.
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

### Sign your own build

The APKs in the releases here are signed, and Android only installs an update signed with the same key. To build a
release APK yourself or publish a fork, create your own key with the script:

```bash
scripts/create-signing-key.sh --local   # a key on this computer, for builds of your own
scripts/create-signing-key.sh           # in a clone of your fork: also stores it for the fork's releases
```

The key goes to `~/.signing`, where `./gradlew assembleRelease` finds it. Uninstall the app from the releases here before you
install your own build. More in [the signing key](docs/development.md#releases).

## Test

```bash
cargo test --manifest-path bridge/Cargo.toml
```

```bash
./gradlew testDebugUnitTest lintDebug
```

## License

[MIT](LICENSE)
