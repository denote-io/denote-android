# Sync

The phone uses Denote's whole-app sync, the same engine as the desktop app.
Read the desktop's [sync documentation](https://github.com/denote-io/denote/blob/main/docs/sync.md)
for the format, the threat model and conflict rules. This page covers what
is specific to Android.

## Set it up

1. On your computer, set up sync in Denote with a WebDAV or S3-compatible
   backend and note the passphrase.
2. On the phone, open **Sync**, choose **Join existing**, and enter the same
   backend details and passphrase.
3. After the first sync, the vaults your other devices share appear under
   **Vaults** on the Sync screen. Tap **Download to this phone** for the ones
   you want.

You can also start a new sync store from the phone (**Start new**) and join
it from the desktop.

## Backends

| Backend | Android |
| --- | --- |
| WebDAV | Yes |
| S3-compatible | Yes |
| Google Drive | Not yet (needs a sign-in flow in the app) |
| Folder | No (desktop only) |
| Git | No (desktop only, needs the Git plugin) |

A phone and a computer can only sync through a backend both support, so use
WebDAV or S3 for a store the phone joins.

## Offline edits

Notes are files on the phone, so reading and editing never need a
connection. Sync runs:

- right after a local change (WorkManager one-time work, requires a
  connection, exponential backoff),
- every 15 minutes in the background (WorkManager periodic work, requires a
  connection),
- on the core's own timer while the app is open,
- when you tap **Sync now**.

Work that requires a connection waits until Android reports one. That is
what delivers edits made offline: you do not need to open the app again.
Android decides the exact moment, and battery saver or a force-stop can
delay it.

## Conflicts

If the same note changed on two devices, nothing is lost: the engine keeps
one version in place and writes the other beside it as a
`<name>.sync-conflict-...` copy, an ordinary file you can open and merge.
Conflicts that need a decision (for example settings changed on both sides)
are listed on the Sync screen, where you choose which side wins. If a synced
change arrives for the note you are typing in, the editor asks right away.

## What is encrypted

Everything uploaded is encrypted on the phone with keys derived from your
sync passphrase. The storage provider sees opaque objects, not file names
or content. Files on the phone itself are plain Markdown inside the app's
private storage, protected by Android's file-based encryption.
