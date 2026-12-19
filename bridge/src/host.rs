//! The process-wide bridge state: the metadata database, the vaults, and the
//! sync service wired to Android-side host services.

use std::{
    path::{Path, PathBuf},
    sync::{
        Arc,
        atomic::{AtomicU64, Ordering},
    },
};

use denote_core::{
    db,
    error::{AppError, AppResult},
    sync::{
        config::{SyncOptions, SyncSetupRequest, SyncVaultRequest},
        engine::VaultLock,
        plugin_data::PluginDataSource,
        service::{SecretStore, SyncEnvironment, SyncService},
        status::{PairingCodeView, SyncAppliedEvent, SyncStatusView},
    },
};
use serde::Serialize;

use crate::{
    secrets::SealedSecrets,
    vault::{VaultGate, Vaults},
};

/// The identity sync is authorized under. It matches the desktop sync plugin,
/// so configuration and secrets use the same names on every platform.
pub const SYNC_OWNER: &str = "denote.sync";

/// Counters the app polls to learn that the sync status or vault files changed.
#[derive(Default)]
pub struct Events {
    status: AtomicU64,
    applied: AtomicU64,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
pub struct EventCounters {
    pub status: u64,
    pub applied: u64,
}

struct AndroidEnvironment {
    secrets: SealedSecrets,
    gate: Arc<VaultGate>,
    events: Arc<Events>,
    app_version: String,
}

impl SyncEnvironment for AndroidEnvironment {
    fn authorize(&self, _plugin_id: &str) -> AppResult<()> {
        Ok(())
    }

    fn plugin_data(&self) -> Option<&dyn PluginDataSource> {
        None
    }

    fn secrets(&self) -> AppResult<&dyn SecretStore> {
        Ok(&self.secrets)
    }

    fn vault_lock(&self) -> AppResult<&dyn VaultLock> {
        Ok(self.gate.as_ref())
    }

    fn open_url(&self, _url: &str) -> AppResult<()> {
        Err(AppError::State(
            "Google Drive sign-in is not available on Android yet.".into(),
        ))
    }

    fn emit_status(&self, _status: &SyncStatusView) {
        self.events.status.fetch_add(1, Ordering::SeqCst);
    }

    fn emit_applied(&self, _applied: &SyncAppliedEvent) {
        self.events.applied.fetch_add(1, Ordering::SeqCst);
    }

    fn app_version(&self) -> String {
        self.app_version.clone()
    }
}

pub struct Host {
    pub vaults: Vaults,
    service: SyncService,
    events: Arc<Events>,
    data_dir: PathBuf,
}

impl Host {
    /// Opens the bridge. `secret_key` seals the sync secrets at rest.
    pub fn open(
        data_dir: &Path,
        vaults_dir: &Path,
        secret_key: [u8; 32],
        app_version: &str,
    ) -> AppResult<Self> {
        std::fs::create_dir_all(data_dir)?;
        std::fs::create_dir_all(vaults_dir)?;
        let app_db = data_dir.join("denote.sqlite3");
        db::initialize(&app_db)?;
        let gate = Arc::new(VaultGate::default());
        let events = Arc::new(Events::default());
        let environment = Arc::new(AndroidEnvironment {
            secrets: SealedSecrets::new(data_dir.join("sync-secrets.bin"), secret_key),
            gate: gate.clone(),
            events: events.clone(),
            app_version: app_version.to_string(),
        });
        let service = SyncService::new(data_dir, app_db.clone(), environment)?;
        Ok(Self {
            vaults: Vaults::new(app_db, vaults_dir.to_path_buf(), gate),
            service,
            events,
            data_dir: data_dir.to_path_buf(),
        })
    }

    pub fn data_dir(&self) -> &Path {
        &self.data_dir
    }

    /// Starts the interval scheduler that syncs while the process is alive.
    pub fn start_scheduler(&self) -> AppResult<()> {
        self.service.start_scheduler()
    }

    pub fn events(&self) -> EventCounters {
        EventCounters {
            status: self.events.status.load(Ordering::SeqCst),
            applied: self.events.applied.load(Ordering::SeqCst),
        }
    }

    pub fn sync_status(&self) -> AppResult<SyncStatusView> {
        self.service.status(SYNC_OWNER)
    }

    pub fn sync_configure(&self, request: SyncSetupRequest) -> AppResult<SyncStatusView> {
        self.service.configure(SYNC_OWNER, request)
    }

    /// Joins sync with the QR code a computer shows.
    pub fn sync_pair(&self, code: &str, device_name: &str) -> AppResult<SyncStatusView> {
        self.service.join_with_code(SYNC_OWNER, code, device_name)
    }

    /// The computer's side of pairing. Only tests use it: the app does not host.
    pub fn sync_start_pairing(&self) -> AppResult<PairingCodeView> {
        self.service.start_pairing(SYNC_OWNER)
    }

    pub fn sync_unlock(&self, passphrase: &str, remember: bool) -> AppResult<SyncStatusView> {
        self.service.unlock(SYNC_OWNER, passphrase, remember)
    }

    pub fn sync_run(&self) -> AppResult<SyncStatusView> {
        self.service.run_now(SYNC_OWNER)
    }

    pub fn sync_cancel(&self) -> AppResult<()> {
        self.service.cancel(SYNC_OWNER)
    }

    pub fn sync_set_options(&self, options: SyncOptions) -> AppResult<SyncStatusView> {
        self.service.set_options(SYNC_OWNER, options)
    }

    pub fn sync_map_vault(&self, request: SyncVaultRequest) -> AppResult<SyncStatusView> {
        self.service.map_vault(SYNC_OWNER, request)
    }

    /// Downloads a vault another device shares into the app's private storage.
    pub fn sync_download_vault(&self, sync_id: &str, name: &str) -> AppResult<SyncStatusView> {
        let path = self.vaults.download_path(name)?;
        self.sync_map_vault(SyncVaultRequest::MapNew {
            sync_id: sync_id.to_string(),
            path,
        })
    }

    pub fn sync_resolve(&self, conflict_id: &str, choice: &str) -> AppResult<SyncStatusView> {
        self.service.resolve(SYNC_OWNER, conflict_id, choice)
    }

    pub fn sync_retire_device(&self, writer_id: &str) -> AppResult<SyncStatusView> {
        self.service.retire_device(SYNC_OWNER, writer_id)
    }

    pub fn sync_rejoin(&self) -> AppResult<SyncStatusView> {
        self.service.rejoin(SYNC_OWNER)
    }

    pub fn sync_disconnect(&self) -> AppResult<SyncStatusView> {
        self.service.disconnect(SYNC_OWNER)
    }
}

impl Drop for Host {
    fn drop(&mut self) {
        self.service.shutdown();
    }
}
