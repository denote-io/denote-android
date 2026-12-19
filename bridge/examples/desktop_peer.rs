//! The computer's side of the emulator test (`scripts/emulator_test.py`): a
//! second device on the same WebDAV sync store, with synthetic notes.
//!
//! `desktop_peer seed <dir> <url>` creates the store and shares a vault.
//! `desktop_peer sync <dir> <url>` syncs and prints `inbox.md`.

use std::{env, error::Error, fs, path::Path};

use denote_bridge::host::Host;
use serde_json::json;

fn main() -> Result<(), Box<dyn Error>> {
    let args: Vec<String> = env::args().skip(1).collect();
    let [command, directory, url] = args.as_slice() else {
        return Err("usage: desktop_peer seed|sync <dir> <url>".into());
    };
    let directory = Path::new(directory);
    let host = Host::open(
        &directory.join("data"),
        &directory.join("vaults"),
        [9; 32],
        "0.0.0-test",
    )?;

    if command == "seed" {
        let vault = host.vaults.create("Notes")?;
        host.vaults
            .create_note(&vault.path, "inbox.md", "from the desktop\n")?;
        host.sync_configure(serde_json::from_value(json!({
            "mode": "create",
            "deviceName": "Synthetic desktop",
            "passphrase": "synthetic-passphrase",
            "rememberPassphrase": true,
            "backend": { "kind": "webdav", "url": url, "username": "tester", "password": "synthetic" },
        }))?)?;
        host.sync_map_vault(serde_json::from_value(
            json!({ "action": "enroll", "scopeId": vault.scope_id }),
        )?)?;
    }

    let status = serde_json::to_value(host.sync_run()?)?;
    if status["lastRun"]["ok"] != true {
        return Err(format!("sync failed: {status}").into());
    }
    print!(
        "{}",
        fs::read_to_string(directory.join("vaults/Notes/inbox.md"))?
    );
    Ok(())
}
