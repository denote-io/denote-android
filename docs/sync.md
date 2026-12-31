# Sync

The phone uses Denote's whole-app sync, the same engine as the desktop app.
Read the desktop's [sync documentation](https://github.com/denote-io/denote/blob/main/docs/sync.md)
for the format, the threat model and conflict rules. This page covers what
is specific to Android.

## Set it up with a QR code

1. On your computer, enable the **Whole-app sync** plugin, open the **Sync** panel,
   and create sync storage. **This computer (no external storage)** needs no
   account, server or passphrase.
2. Connect the phone to the same network as the computer.
3. Under **Add a phone** on the computer, choose **Show QR code**.
4. On the phone, open **Sync**, tap **Scan QR code**, and point the camera at the
   screen. Android asks to allow the camera and, from Android 17, the local
   network. Without a camera, tap **Enter the code instead**.
5. After the first sync, the vaults your computer shares appear under **Vaults**.
   Tap **Download to this phone** for the ones you want.

A code adds one phone and expires after 5 minutes. It carries the fingerprint of
the computer's certificate, so the phone talks only to the computer that showed
it. The computer can end the phone's access with **Remove** in its device list.
The [pairing protocol](https://github.com/denote-io/denote/blob/main/docs/sync.md#local-sync-and-pairing)
is documented with the desktop app.

With computer or folder storage the phone syncs through the computer, over the
local network or an overlay network such as Tailscale, while Denote is open and
unlocked there. With WebDAV or S3-compatible storage the code hands the phone the
storage settings, and it then syncs without the computer.

## Set it up by hand

1. On your computer, set up sync in Denote with a WebDAV or S3-compatible
   backend and note the passphrase.
2. On the phone, open **Sync**, tap **Set up WebDAV or S3 storage instead**, choose
   **Join existing**, and enter the same backend details and passphrase.
3. After the first sync, the vaults your other devices share appear under
   **Vaults** on the Sync screen. Tap **Download to this phone** for the ones
   you want.

You can also start a new sync store from the phone (**Start new**) and join
it from the desktop.

## Backends

| Storage on the computer | Android |
| --- | --- |
| This computer | Yes, by QR code |
| Folder | Yes, by QR code, through the computer |
| WebDAV | Yes |
| S3-compatible | Yes |
| Google Drive | Not yet (needs a sign-in flow in the app) |
| Git | No (desktop only, needs the Git plugin) |

## Offline edits

Notes are files on the phone, so reading and editing never need a
connection. Sync runs:

- right after a local change (WorkManager one-time work, requires a network,
  exponential backoff),
- every 15 minutes in the background (WorkManager periodic work, requires a
  network),
- on the core's own timer while the app is open,
- when you tap **Sync now**.

Work that requires a network waits until Android reports one, also one without
internet, since a paired computer may be on it. When that computer is off or
elsewhere, the periodic sync looks for it again. That is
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

Everything sent is encrypted on the phone with the keys of the sync store,
protected by your sync passphrase or received while pairing. A storage provider sees opaque objects, not file names
or content. Files on the phone itself are plain Markdown inside the app's
private storage, protected by Android's file-based encryption.

## Open Denote on the Mac

A paired computer can sync only while Denote is open there. After a failed sync, the Sync screen offers to open it on
a Mac that runs the [Open on Mac](https://github.com/synctune-io/open-on-mac) helper. The pairing code holds the Mac's
Tailscale IP address, and the phone asks Tailscale's DNS for its name, so there is nothing to type. Only a phone paired
with an older version of the app asks for the name. The helper knows the phone by its Tailscale login and gets no sync key or vault data.

## Notifications

Background sync tells about new conflicts. Failed syncs stay quiet, because a paired computer is often off.
