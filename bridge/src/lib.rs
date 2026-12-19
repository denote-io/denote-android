//! JNI bridge between the Denote Android app and `denote-core`.
//!
//! The app calls one native method, [`dispatch`], with a method name and a
//! JSON argument object, and gets back a JSON envelope: `{"ok": value}` or
//! `{"error": {"kind", "message"}}`. Errors are data, never Java exceptions,
//! so the Kotlin side decides how to show them.

pub mod host;
pub mod secrets;
pub mod vault;

use std::{path::Path, sync::OnceLock};

use base64::{Engine, engine::general_purpose::STANDARD};
use denote_core::error::{AppError, AppResult};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use serde_json::{Value, json};
use zeroize::Zeroize;

use host::Host;

static HOST: OnceLock<Host> = OnceLock::new();

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct InitArgs {
    data_dir: String,
    vaults_dir: String,
    secret_key: String,
    app_version: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct VaultArgs {
    vault: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct PathArgs {
    vault: String,
    path: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct WriteArgs {
    vault: String,
    path: String,
    content: String,
    expected_revision: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct CreateArgs {
    vault: String,
    path: String,
    content: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct RenameArgs {
    vault: String,
    from: String,
    to: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct SearchArgs {
    vault: String,
    query: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct DailyArgs {
    vault: String,
    date: String,
    text: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct NameArgs {
    name: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct PairArgs {
    code: String,
    device_name: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct UnlockArgs {
    passphrase: String,
    remember: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct DownloadArgs {
    sync_id: String,
    name: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct ResolveArgs {
    conflict_id: String,
    choice: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct WriterArgs {
    writer_id: String,
}

fn parse<T: DeserializeOwned>(args: &str) -> AppResult<T> {
    serde_json::from_str(args)
        .map_err(|error| AppError::InvalidData(format!("Invalid bridge arguments: {error}")))
}

fn encode<T: Serialize>(value: T) -> AppResult<Value> {
    serde_json::to_value(value)
        .map_err(|error| AppError::State(format!("Unable to encode a bridge result: {error}")))
}

fn host() -> AppResult<&'static Host> {
    HOST.get()
        .ok_or_else(|| AppError::State("The bridge is not initialized".into()))
}

fn initialize(args: &str) -> AppResult<Value> {
    let mut args: InitArgs = parse(args)?;
    let decoded = STANDARD.decode(&args.secret_key);
    args.secret_key.zeroize();
    let mut bytes =
        decoded.map_err(|_| AppError::InvalidData("The secret key is not valid".into()))?;
    let key: Result<[u8; 32], _> = bytes.as_slice().try_into();
    bytes.zeroize();
    let key = key.map_err(|_| AppError::InvalidData("The secret key must be 32 bytes".into()))?;
    if let Some(existing) = HOST.get() {
        if existing.data_dir() != Path::new(&args.data_dir) {
            return Err(AppError::State(
                "The bridge is already open on another data folder".into(),
            ));
        }
        return Ok(Value::Null);
    }
    let opened = Host::open(
        Path::new(&args.data_dir),
        Path::new(&args.vaults_dir),
        key,
        &args.app_version,
    )?;
    if HOST.set(opened).is_ok() {
        host()?.start_scheduler()?;
    }
    Ok(Value::Null)
}

fn run(method: &str, args: &str) -> AppResult<Value> {
    if method == "init" {
        return initialize(args);
    }
    let host = host()?;
    let vaults = &host.vaults;
    match method {
        "events" => encode(host.events()),
        "vaults.list" => encode(vaults.list()?),
        "vaults.create" => encode(vaults.create(&parse::<NameArgs>(args)?.name)?),
        "files.list" => encode(vaults.entries(&parse::<VaultArgs>(args)?.vault)?),
        "files.read" => {
            let args: PathArgs = parse(args)?;
            encode(vaults.read(&args.vault, &args.path)?)
        }
        "files.write" => {
            let args: WriteArgs = parse(args)?;
            encode(vaults.write(
                &args.vault,
                &args.path,
                &args.content,
                args.expected_revision.as_deref(),
            )?)
        }
        "files.create" => {
            let args: CreateArgs = parse(args)?;
            encode(vaults.create_note(&args.vault, &args.path, &args.content)?)
        }
        "files.createFolder" => {
            let args: PathArgs = parse(args)?;
            encode(vaults.create_folder(&args.vault, &args.path)?)
        }
        "files.rename" => {
            let args: RenameArgs = parse(args)?;
            encode(vaults.rename(&args.vault, &args.from, &args.to)?)
        }
        "files.trash" => {
            let args: PathArgs = parse(args)?;
            encode(vaults.trash(&args.vault, &args.path)?)
        }
        "files.search" => {
            let args: SearchArgs = parse(args)?;
            encode(vaults.search(&args.vault, &args.query)?)
        }
        "files.appendDaily" => {
            let args: DailyArgs = parse(args)?;
            encode(vaults.append_daily(&args.vault, &args.date, &args.text)?)
        }
        "sync.status" => encode(host.sync_status()?),
        "sync.configure" => encode(host.sync_configure(parse(args)?)?),
        "sync.pair" => {
            let mut args: PairArgs = parse(args)?;
            let status = host.sync_pair(&args.code, &args.device_name);
            args.code.zeroize();
            encode(status?)
        }
        "sync.unlock" => {
            let mut args: UnlockArgs = parse(args)?;
            let status = host.sync_unlock(&args.passphrase, args.remember);
            args.passphrase.zeroize();
            encode(status?)
        }
        "sync.run" => encode(host.sync_run()?),
        "sync.cancel" => encode(host.sync_cancel()?),
        "sync.setOptions" => encode(host.sync_set_options(parse(args)?)?),
        "sync.mapVault" => encode(host.sync_map_vault(parse(args)?)?),
        "sync.downloadVault" => {
            let args: DownloadArgs = parse(args)?;
            encode(host.sync_download_vault(&args.sync_id, &args.name)?)
        }
        "sync.resolve" => {
            let args: ResolveArgs = parse(args)?;
            encode(host.sync_resolve(&args.conflict_id, &args.choice)?)
        }
        "sync.retireDevice" => {
            encode(host.sync_retire_device(&parse::<WriterArgs>(args)?.writer_id)?)
        }
        "sync.rejoin" => encode(host.sync_rejoin()?),
        "sync.disconnect" => encode(host.sync_disconnect()?),
        _ => Err(AppError::InvalidData(format!(
            "Unknown bridge method {method}"
        ))),
    }
}

fn error_kind(error: &AppError) -> &'static str {
    match error {
        AppError::Io(_) => "io",
        AppError::Database(_) => "database",
        AppError::InvalidPath(_) => "invalid-path",
        AppError::UnsupportedFile(_) => "unsupported-file",
        AppError::NotFound(_) => "not-found",
        AppError::InvalidData(_) => "invalid-data",
        AppError::Conflict(_) => "conflict",
        AppError::Locked | AppError::AppLocked => "locked",
        AppError::Authentication(_) => "authentication",
        AppError::Crypto(_) => "crypto",
        _ => "state",
    }
}

/// Runs one bridge method and returns its JSON envelope. Never panics across
/// the boundary: a panic becomes an error envelope.
pub fn dispatch(method: &str, args: &str) -> String {
    let outcome = std::panic::catch_unwind(|| run(method, args));
    let envelope = match outcome {
        Ok(Ok(value)) => json!({ "ok": value }),
        Ok(Err(error)) => {
            eprintln!("denote-bridge: {method} failed: {error}");
            json!({ "error": { "kind": error_kind(&error), "message": error.to_string() } })
        }
        Err(_) => {
            eprintln!("denote-bridge: {method} panicked");
            json!({ "error": { "kind": "state", "message": "The native bridge failed unexpectedly" } })
        }
    };
    envelope.to_string()
}

mod jni_entry {
    use jni::{
        EnvUnowned,
        errors::ThrowRuntimeExAndDefault,
        objects::{JObject, JString},
    };

    /// `dev.mbianchi.denote.bridge.NativeBridge.call(String, String): String`
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_mbianchi_denote_bridge_NativeBridge_call<'caller>(
        mut unowned_env: EnvUnowned<'caller>,
        _this: JObject<'caller>,
        method: JString<'caller>,
        args: JString<'caller>,
    ) -> JString<'caller> {
        unowned_env
            .with_env(|env| -> Result<_, jni::errors::Error> {
                let method = method.try_to_string(env)?;
                let args = args.try_to_string(env)?;
                JString::from_str(env, super::dispatch(&method, &args))
            })
            .resolve::<ThrowRuntimeExAndDefault>()
    }

    /// `dev.mbianchi.denote.bridge.NativeBridge.attach(Context)`: lets HTTPS
    /// verify certificates with Android's trust manager. Without it the first
    /// TLS connection panics.
    #[cfg(target_os = "android")]
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_mbianchi_denote_bridge_NativeBridge_attach<'caller>(
        mut unowned_env: EnvUnowned<'caller>,
        _this: JObject<'caller>,
        context: JObject<'caller>,
    ) {
        unowned_env
            .with_env(|env| rustls_platform_verifier::android::init_with_env(env, context))
            .resolve::<ThrowRuntimeExAndDefault>()
    }
}
