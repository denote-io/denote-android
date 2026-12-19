//! Sync secrets (the master key and storage credentials) sealed in one file.
//! The sealing key never touches disk in the clear: the app keeps it wrapped by
//! the Android Keystore and hands it over at start.

use std::{
    collections::BTreeMap,
    fs,
    path::PathBuf,
    sync::{Mutex, PoisonError},
};

use chacha20poly1305::{
    XChaCha20Poly1305, XNonce,
    aead::{Aead, KeyInit, Payload},
};
use denote_core::{
    error::{AppError, AppResult},
    sync::service::SecretStore,
};
use zeroize::{Zeroize, Zeroizing};

const MAGIC: &[u8; 8] = b"DNSECRT1";
const AAD: &[u8] = b"denote-android-secrets-v1";
const NONCE_BYTES: usize = 24;

pub struct SealedSecrets {
    path: PathBuf,
    key: Zeroizing<[u8; 32]>,
    lock: Mutex<()>,
}

impl SealedSecrets {
    pub fn new(path: PathBuf, key: [u8; 32]) -> Self {
        Self {
            path,
            key: Zeroizing::new(key),
            lock: Mutex::new(()),
        }
    }

    fn cipher(&self) -> AppResult<XChaCha20Poly1305> {
        XChaCha20Poly1305::new_from_slice(self.key.as_slice())
            .map_err(|_| AppError::Crypto("The secret store key is invalid".into()))
    }

    fn load(&self) -> AppResult<BTreeMap<String, String>> {
        let sealed = match fs::read(&self.path) {
            Ok(sealed) => sealed,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
                return Ok(BTreeMap::new());
            }
            Err(error) => return Err(error.into()),
        };
        if sealed.len() < MAGIC.len() + NONCE_BYTES || &sealed[..MAGIC.len()] != MAGIC {
            return Err(AppError::Crypto("The secret store is damaged".into()));
        }
        let (nonce, ciphertext) = sealed[MAGIC.len()..].split_at(NONCE_BYTES);
        let nonce = XNonce::try_from(nonce)
            .map_err(|_| AppError::Crypto("The secret store is damaged".into()))?;
        let mut plain = self
            .cipher()?
            .decrypt(
                &nonce,
                Payload {
                    msg: ciphertext,
                    aad: AAD,
                },
            )
            .map_err(|_| {
                AppError::Crypto("The secret store cannot be opened with this device's key".into())
            })?;
        let entries = serde_json::from_slice(&plain)
            .map_err(|_| AppError::Crypto("The secret store is damaged".into()));
        plain.zeroize();
        entries
    }

    fn save(&self, entries: &BTreeMap<String, String>) -> AppResult<()> {
        let mut plain = serde_json::to_vec(entries)
            .map_err(|error| AppError::State(format!("Unable to encode secrets: {error}")))?;
        let mut nonce = [0u8; NONCE_BYTES];
        getrandom::fill(&mut nonce)
            .map_err(|error| AppError::Crypto(format!("No secure randomness: {error}")))?;
        let sealed = self.cipher()?.encrypt(
            &XNonce::from(nonce),
            Payload {
                msg: &plain,
                aad: AAD,
            },
        );
        plain.zeroize();
        let ciphertext =
            sealed.map_err(|_| AppError::Crypto("Unable to seal the secret store".into()))?;
        let mut bytes = Vec::with_capacity(MAGIC.len() + NONCE_BYTES + ciphertext.len());
        bytes.extend_from_slice(MAGIC);
        bytes.extend_from_slice(&nonce);
        bytes.extend_from_slice(&ciphertext);
        let temporary = self.path.with_extension("tmp");
        fs::write(&temporary, &bytes)?;
        if let Err(error) = fs::rename(&temporary, &self.path) {
            let _ = fs::remove_file(&temporary);
            return Err(error.into());
        }
        Ok(())
    }

    fn entry(plugin_id: &str, name: &str) -> String {
        format!("{plugin_id}/{name}")
    }
}

impl SecretStore for SealedSecrets {
    fn get(&self, plugin_id: &str, name: &str) -> AppResult<Option<Zeroizing<String>>> {
        let _guard = self.lock.lock().unwrap_or_else(PoisonError::into_inner);
        let mut entries = self.load()?;
        let value = entries.remove(&Self::entry(plugin_id, name));
        entries.values_mut().for_each(Zeroize::zeroize);
        Ok(value.map(Zeroizing::new))
    }

    fn set(&self, plugin_id: &str, name: &str, value: &str) -> AppResult<()> {
        let _guard = self.lock.lock().unwrap_or_else(PoisonError::into_inner);
        let mut entries = self.load()?;
        entries.insert(Self::entry(plugin_id, name), value.to_string());
        let saved = self.save(&entries);
        entries.values_mut().for_each(Zeroize::zeroize);
        saved
    }

    fn delete(&self, plugin_id: &str, name: &str) -> AppResult<()> {
        let _guard = self.lock.lock().unwrap_or_else(PoisonError::into_inner);
        let mut entries = self.load()?;
        if entries.remove(&Self::entry(plugin_id, name)).is_none() {
            return Ok(());
        }
        let saved = self.save(&entries);
        entries.values_mut().for_each(Zeroize::zeroize);
        saved
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn secrets_round_trip_and_never_appear_in_the_file() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("secrets.bin");
        let store = SealedSecrets::new(path.clone(), [7; 32]);
        assert!(store.get("denote.sync", "backend").unwrap().is_none());
        store
            .set("denote.sync", "backend", "synthetic-password")
            .unwrap();
        store
            .set("denote.sync", "master-key", "synthetic-key")
            .unwrap();
        assert_eq!(
            store
                .get("denote.sync", "backend")
                .unwrap()
                .unwrap()
                .as_str(),
            "synthetic-password"
        );
        let raw = fs::read(&path).unwrap();
        assert!(!raw.windows(9).any(|window| window == b"synthetic"));
        store.delete("denote.sync", "backend").unwrap();
        assert!(store.get("denote.sync", "backend").unwrap().is_none());
        assert!(store.get("denote.sync", "master-key").unwrap().is_some());
    }

    #[test]
    fn a_different_key_or_a_damaged_file_is_refused() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("secrets.bin");
        SealedSecrets::new(path.clone(), [1; 32])
            .set("denote.sync", "backend", "synthetic")
            .unwrap();
        assert!(
            SealedSecrets::new(path.clone(), [2; 32])
                .get("denote.sync", "backend")
                .is_err()
        );
        fs::write(&path, b"not a secret store").unwrap();
        assert!(
            SealedSecrets::new(path, [1; 32])
                .get("denote.sync", "backend")
                .is_err()
        );
    }
}
