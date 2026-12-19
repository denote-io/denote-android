//! A phone joins a sync store a desktop created and edits round-trip both
//! ways, including an edit made while the phone was offline. Both devices are
//! bridge hosts; the storage is a folder standing in for WebDAV or S3.

use std::{fs, path::Path};

use denote_bridge::host::Host;
use serde_json::{Value, json};

const PASSPHRASE: &str = "synthetic sync passphrase";

struct Device {
    _directory: tempfile::TempDir,
    host: Host,
}

fn device() -> Device {
    let directory = tempfile::tempdir().unwrap();
    let host = Host::open(
        &directory.path().join("data"),
        &directory.path().join("vaults"),
        [9; 32],
        "0.0.0-test",
    )
    .unwrap();
    Device {
        _directory: directory,
        host,
    }
}

fn setup(device: &Device, mode: &str, name: &str, storage: &Path) -> Value {
    let request = json!({
        "mode": mode,
        "deviceName": name,
        "passphrase": PASSPHRASE,
        "rememberPassphrase": true,
        "backend": { "kind": "folder", "path": storage.to_string_lossy() },
    });
    let status = device
        .host
        .sync_configure(serde_json::from_value(request).unwrap())
        .unwrap();
    serde_json::to_value(status).unwrap()
}

fn run(device: &Device) -> Value {
    let status = serde_json::to_value(device.host.sync_run().unwrap()).unwrap();
    assert_eq!(status["lastRun"]["ok"], true, "{status}");
    status
}

#[test]
fn a_phone_joins_a_store_and_edits_round_trip_including_offline_ones() {
    let storage = tempfile::tempdir().unwrap();
    let desktop = device();
    let phone = device();

    // The desktop creates the store and shares a vault.
    let vault = desktop.host.vaults.create("Notes").unwrap();
    desktop
        .host
        .vaults
        .create_note(&vault.path, "inbox.md", "from the desktop\n")
        .unwrap();
    setup(&desktop, "create", "Synthetic desktop", storage.path());
    desktop
        .host
        .sync_map_vault(
            serde_json::from_value(json!({ "action": "enroll", "scopeId": vault.scope_id }))
                .unwrap(),
        )
        .unwrap();
    run(&desktop);

    // The phone joins with the passphrase and downloads the shared vault.
    setup(&phone, "join", "Synthetic phone", storage.path());
    let status = run(&phone);
    let pending = status["vaults"]
        .as_array()
        .unwrap()
        .iter()
        .find(|vault| vault["state"] == "pending-mapping")
        .unwrap_or_else(|| panic!("the shared vault waits for a location: {status}"));
    phone
        .host
        .sync_download_vault(pending["syncId"].as_str().unwrap(), "Notes")
        .unwrap();
    run(&phone);
    let on_phone = phone.host.vaults.list().unwrap().remove(0).path;
    assert_eq!(
        phone
            .host
            .vaults
            .read(&on_phone, "inbox.md")
            .unwrap()
            .content,
        "from the desktop\n"
    );

    // Offline on the phone: an edit and a new note, with no sync in between.
    let opened = phone.host.vaults.read(&on_phone, "inbox.md").unwrap();
    phone
        .host
        .vaults
        .write(
            &on_phone,
            "inbox.md",
            "from the desktop\nadded offline on the phone\n",
            Some(&opened.revision),
        )
        .unwrap();
    phone
        .host
        .vaults
        .append_daily(&on_phone, "2026-01-05", "captured on the train")
        .unwrap();
    // Meanwhile the desktop adds a different note.
    desktop
        .host
        .vaults
        .create_note(&vault.path, "desk.md", "written at the desk\n")
        .unwrap();
    run(&desktop);

    // Back online: one cycle each way converges both devices.
    run(&phone);
    run(&desktop);
    assert_eq!(
        fs::read_to_string(Path::new(&vault.path).join("inbox.md")).unwrap(),
        "from the desktop\nadded offline on the phone\n"
    );
    assert!(
        fs::read_to_string(Path::new(&vault.path).join("Daily/2026-01-05.md"))
            .unwrap()
            .contains("captured on the train")
    );
    assert_eq!(
        phone
            .host
            .vaults
            .read(&on_phone, "desk.md")
            .unwrap()
            .content,
        "written at the desk\n"
    );

    // Nothing in the store is readable without the passphrase.
    for entry in walk(storage.path()) {
        let bytes = fs::read(&entry).unwrap();
        assert!(
            !bytes
                .windows(8)
                .any(|window| window == b"desktop\n" || window == b"offline "),
            "{} holds plaintext",
            entry.display()
        );
    }
}

#[test]
fn a_phone_joins_by_qr_code_without_external_storage() {
    let desktop = device();
    let phone = device();
    let vault = desktop.host.vaults.create("Notes").unwrap();
    desktop
        .host
        .vaults
        .create_note(&vault.path, "inbox.md", "from the desktop\n")
        .unwrap();
    let request = json!({
        "mode": "create",
        "deviceName": "Synthetic desktop",
        "passphrase": "",
        "rememberPassphrase": true,
        "backend": { "kind": "this-device" },
    });
    desktop
        .host
        .sync_configure(serde_json::from_value(request).unwrap())
        .unwrap();
    let enroll = json!({ "action": "enroll", "scopeId": vault.scope_id });
    desktop
        .host
        .sync_map_vault(serde_json::from_value(enroll).unwrap())
        .unwrap();
    run(&desktop);

    let code = on_loopback(&desktop.host.sync_start_pairing().unwrap().code);
    let joined = phone.host.sync_pair(&code, "Synthetic phone").unwrap();
    let joined = serde_json::to_value(joined).unwrap();
    assert_eq!(joined["backend"]["kind"], "paired-device", "{joined}");
    assert_eq!(joined["backend"]["label"], "Synthetic desktop", "{joined}");
    assert!(
        device().host.sync_pair(&code, "Another phone").is_err(),
        "a code works once"
    );

    let status = run(&phone);
    let sync_id = status["vaults"][0]["syncId"].as_str().unwrap();
    phone.host.sync_download_vault(sync_id, "Notes").unwrap();
    run(&phone);
    let on_phone = phone.host.vaults.list().unwrap().remove(0).path;
    let opened = phone.host.vaults.read(&on_phone, "inbox.md").unwrap();
    assert_eq!(opened.content, "from the desktop\n");

    let edited = "from the desktop\nedited on the phone\n";
    phone
        .host
        .vaults
        .write(&on_phone, "inbox.md", edited, Some(&opened.revision))
        .unwrap();
    run(&phone);
    run(&desktop);
    assert_eq!(
        fs::read_to_string(Path::new(&vault.path).join("inbox.md")).unwrap(),
        edited
    );
}

/// The same code with this machine's loopback address, so no firewall matters.
fn on_loopback(code: &str) -> String {
    let (start, rest) = code.split_once("h=").unwrap();
    let (_, end) = rest.split_once('&').unwrap();
    format!("{start}h=127.0.0.1&{end}")
}

fn walk(root: &Path) -> Vec<std::path::PathBuf> {
    let mut files = Vec::new();
    let mut pending = vec![root.to_path_buf()];
    while let Some(directory) = pending.pop() {
        for entry in fs::read_dir(directory).unwrap() {
            let path = entry.unwrap().path();
            if path.is_dir() {
                pending.push(path);
            } else {
                files.push(path);
            }
        }
    }
    files
}
