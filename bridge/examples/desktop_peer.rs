//! The computer's side of the emulator test (`scripts/emulator_test.py`): a
//! second device with synthetic notes.
//!
//! `desktop_peer seed <dir> <url>` creates a WebDAV store and shares a vault.
//! `desktop_peer sync <dir> <url>` syncs and prints `inbox.md`.
//! `desktop_peer serve <dir>` keeps the store itself, prints a pairing code,
//! and syncs with paired devices until it is stopped.

use std::{env, error::Error, fs, path::Path, thread};

use denote_bridge::host::Host;
use serde_json::{Value, json};

fn create(host: &Host, backend: Value, passphrase: &str) -> Result<(), Box<dyn Error>> {
    let vault = host.vaults.create("Notes")?;
    host.vaults
        .create_note(&vault.path, "inbox.md", "from the desktop\n")?;
    host.sync_configure(serde_json::from_value(json!({
        "mode": "create",
        "deviceName": "Synthetic desktop",
        "passphrase": passphrase,
        "rememberPassphrase": true,
        "backend": backend,
    }))?)?;
    host.sync_map_vault(serde_json::from_value(
        json!({ "action": "enroll", "scopeId": vault.scope_id }),
    )?)?;
    Ok(())
}

fn sync(host: &Host) -> Result<(), Box<dyn Error>> {
    let status = serde_json::to_value(host.sync_run()?)?;
    if status["lastRun"]["ok"] != true {
        return Err(format!("sync failed: {status}").into());
    }
    Ok(())
}

fn main() -> Result<(), Box<dyn Error>> {
    let args: Vec<String> = env::args().skip(1).collect();
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let directory = Path::new(
        args.get(1)
            .ok_or("usage: desktop_peer seed|sync <dir> <url> | serve <dir>")?,
    );
    let host = Host::open(
        &directory.join("data"),
        &directory.join("vaults"),
        [9; 32],
        "0.0.0-test",
    )?;

    match args.as_slice() {
        ["seed", _, url] => {
            let backend = json!({ "kind": "webdav", "url": url, "username": "tester", "password": "synthetic" });
            create(&host, backend, "synthetic-passphrase")?;
        }
        ["sync", _, _] => {}
        ["serve", _] => {
            create(&host, json!({ "kind": "this-device" }), "")?;
            sync(&host)?;
            host.start_scheduler()?;
            println!("{}", host.sync_start_pairing()?.code);
            loop {
                thread::park();
            }
        }
        _ => return Err("unknown command".into()),
    }

    sync(&host)?;
    print!(
        "{}",
        fs::read_to_string(directory.join("vaults/Notes/inbox.md"))?
    );
    Ok(())
}
