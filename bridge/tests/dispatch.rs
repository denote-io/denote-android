use denote_bridge::dispatch;
use serde_json::{Value, json};

fn call(method: &str, args: Value) -> Value {
    serde_json::from_str(&dispatch(method, &args.to_string())).unwrap()
}

#[test]
fn the_json_bridge_reports_results_and_errors_as_envelopes() {
    assert_eq!(
        call("vaults.list", json!({}))["error"]["kind"],
        "state",
        "calls before init are refused"
    );
    let directory = tempfile::tempdir().unwrap();
    let init = json!({
        "dataDir": directory.path().join("data"),
        "vaultsDir": directory.path().join("vaults"),
        "secretKey": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "appVersion": "0.0.0-test",
    });
    assert_eq!(call("init", init.clone()), json!({ "ok": null }));
    assert_eq!(
        call("init", init),
        json!({ "ok": null }),
        "init is idempotent"
    );

    let vault = call("vaults.create", json!({ "name": "Notes" }));
    let path = vault["ok"]["path"].as_str().unwrap().to_string();
    let note = call(
        "files.create",
        json!({ "vault": path, "path": "a.md", "content": "hello" }),
    );
    assert_eq!(note["ok"]["content"], "hello");
    let listed = call("files.list", json!({ "vault": path }));
    assert_eq!(listed["ok"][0]["path"], "a.md");
    assert_eq!(listed["ok"][0]["isFolder"], false);

    let duplicate = call(
        "files.create",
        json!({ "vault": path, "path": "a.md", "content": "again" }),
    );
    assert_eq!(duplicate["error"]["kind"], "conflict");
    assert_eq!(
        call("sync.status", json!({}))["ok"]["state"],
        "not-configured"
    );
    assert_eq!(call("events", json!({}))["ok"]["applied"], 0);
    assert_eq!(call("nope", json!({}))["error"]["kind"], "invalid-data");
    assert_eq!(
        call("files.read", json!({ "vault": path }))["error"]["kind"],
        "invalid-data"
    );
}
