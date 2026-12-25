# Development

## Toolchain

| Tool | Version |
| --- | --- |
| JDK | 17 or newer |
| Gradle | 9.9.4 (wrapper) |
| Android Gradle Plugin | 9.5.3 (built-in Kotlin) |
| Kotlin | 2.5.0 |
| compileSdk / targetSdk | 37.2 / 37 |
| minSdk | 30 (Android 11) |
| NDK | 28.2.13676358 (`ndkVersion` in `app/build.gradle.kts`) |
| Rust | stable, from rustup |
| cargo-ndk | 4.1.2 |

`minSdk` is 30 because the shared core uses `renameat2` for no-replace
renames, which the NDK exposes from API 30.

If Homebrew's `rustc` is first on your `PATH`, put rustup's first, because
only rustup has the Android targets:

```bash
export PATH="$HOME/.cargo/bin:$PATH"
```

## Layout

```text
app/        Android app (Kotlin, Compose)
bridge/     Rust cdylib that exposes denote-core over JNI
docs/       This documentation
```

## The Rust bridge

`./gradlew assembleDebug` runs the `buildRustBridge` task, which calls
`cargo ndk` for `arm64-v8a` and `x86_64` and puts the libraries where the
APK picks them up. To build it alone:

```bash
cd bridge && cargo ndk -t arm64-v8a -t x86_64 -P 30 build --release
```

The bridge is also an ordinary Rust library, so its tests run on your
computer with no emulator:

```bash
cargo test --manifest-path bridge/Cargo.toml
```

`bridge/tests/sync.rs` runs two "devices" against a folder backend: one
creates a store, the other joins, both edit offline, and both end with the
same files.

### The denote-core pin

`bridge/Cargo.toml` pins `denote-core` to a commit of
[denote-io/denote](https://github.com/denote-io/denote). To take a newer
core, change `rev`, run `cargo update -p denote-core --manifest-path bridge/Cargo.toml`,
and run both test suites. The sync format is versioned by the core, so the
phone and the desktop should run cores that speak the same format version.

## The app

View models take a `DenoteBridge` provider, so JVM tests use
`FakeBridge` (in `app/src/test`) and never load the native library:

```bash
./gradlew testDebugUnitTest lintDebug
```

Adding a bridge method:

1. Add the arm in `dispatch` in `bridge/src/lib.rs` with a test.
2. Add it to `DenoteBridge`, `JsonDenoteBridge` and `FakeBridge`.

## Emulator test

CI installs the release APK on an emulator and runs `scripts/emulator_test.py`.
A second device shares a vault over a local WebDAV server; the phone joins,
edits it offline, and the edit must reach the other device after the app is
closed and the connection returns. It also checks that HTTPS works, pairs with a
computer, and lets the app update itself to a second build. Two variables exist
only for that: `DENOTE_TEST_VERSION` and `DENOTE_TEST_UPDATE_SERVER`.

## Releases

Every merge to `main` that changes more than Markdown publishes a GitHub release
with a signed APK.
`scripts/release-version.sh` picks the version: `appVersion` in
`app/build.gradle.kts` when it is above the latest `v<version>` tag, otherwise
that tag with the patch raised by one. Raise `appVersion` in a pull request for a
minor or major release, or to name the patch; leave it for an automatic patch.
Releases run one at a time, and a re-run on a commit that is already released
publishes nothing. Installed apps find the release by themselves.
It must hold exactly one `.apk`.

The signing key is in the `ANDROID_KEYSTORE_BASE64` and
`ANDROID_KEYSTORE_PASSWORD` repository secrets, and on a maintainer's computer in
`~/.signing/denote-android` (`release.p12` and `password`). With those files
`./gradlew assembleRelease` signs the APK; without them it stays unsigned.
`SIGNING_DIR` names another folder than `~/.signing`. This uploads the key again:

```bash
scripts/create-signing-key.sh
```

Keep a backup of that folder. Android refuses an update signed with another
key, so a lost key means every user has to uninstall first.

A fork needs its own key. Run the same script in a clone whose `origin` is the
fork: it creates a key in the same place and stores it as secrets of the fork.
It refuses to create or upload a second key for this repository, and the release
job here fails for an APK signed with any key other than the one in
`scripts/release-certificate.sha256`. A fork that publishes releases must also
change `updateRepository` in `app/build.gradle.kts`, or its app looks for updates
here and refuses them.

## Trying it

There is no emulator requirement, but nothing here replaces running it on a
device. Install the debug APK on a phone or an `x86_64` or `arm64` emulator
running Android 11 or newer:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Logs use the tags `Denote`, `DenoteSync`, `DenoteScan` and `DenoteUpdate`:

```bash
adb logcat -s Denote DenoteSync DenoteScan DenoteUpdate
```
