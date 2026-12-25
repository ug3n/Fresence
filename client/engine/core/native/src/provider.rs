use std::collections::{BTreeSet, HashMap};
use std::sync::RwLock;

use openmls_libcrux_crypto::CryptoProvider;
use openmls_traits::types::CryptoError;
use openmls_traits::OpenMlsProvider;

use crate::store::Storage;

pub type Records = HashMap<Vec<u8>, Vec<u8>>;

const MLS_PREFIX: &[u8] = b"mls/";
const APP_PREFIX: &[u8] = b"app/";

type Undo = HashMap<Vec<u8>, (Option<Vec<u8>>, bool)>;

/// A key-value map that remembers which keys changed since `take_dirty` and,
/// inside a transaction, what each touched key held before, so a rollback
/// costs what the call touched and not the size of the map.
#[derive(Debug, Default)]
pub struct Tracked {
    map: Records,
    dirty: BTreeSet<Vec<u8>>,
    frames: Vec<Undo>,
}

impl Tracked {
    fn new(map: Records) -> Self {
        Self { map, dirty: BTreeSet::new(), frames: Vec::new() }
    }

    pub fn get(&self, key: &[u8]) -> Option<&Vec<u8>> {
        self.map.get(key)
    }

    pub fn keys_with_prefix(&self, prefix: &[u8]) -> Vec<Vec<u8>> {
        self.map.keys().filter(|key| key.starts_with(prefix)).cloned().collect()
    }

    pub fn insert(&mut self, key: Vec<u8>, value: Vec<u8>) {
        self.touch(&key);
        self.map.insert(key, value);
    }

    pub fn remove(&mut self, key: &[u8]) {
        self.touch(key);
        self.map.remove(key);
    }

    fn touch(&mut self, key: &[u8]) {
        let was_dirty = self.dirty.contains(key);
        if let Some(frame) = self.frames.last_mut() {
            frame.entry(key.to_vec()).or_insert_with(|| (self.map.get(key).cloned(), was_dirty));
        }
        if !was_dirty {
            self.dirty.insert(key.to_vec());
        }
    }

    fn begin(&mut self) {
        self.frames.push(Undo::new());
    }

    fn commit(&mut self) {
        let frame = self.frames.pop().expect("a transaction is open");
        if let Some(parent) = self.frames.last_mut() {
            for (key, before) in frame {
                parent.entry(key).or_insert(before);
            }
        }
    }

    fn rollback(&mut self) {
        let frame = self.frames.pop().expect("a transaction is open");
        for (key, (value, was_dirty)) in frame {
            match value {
                Some(value) => self.map.insert(key.clone(), value),
                None => self.map.remove(&key),
            };
            if !was_dirty {
                self.dirty.remove(&key);
            }
        }
    }

    fn take_dirty(&mut self) -> (Vec<(Vec<u8>, Vec<u8>)>, Vec<Vec<u8>>) {
        let mut put = Vec::new();
        let mut deleted = Vec::new();
        for key in std::mem::take(&mut self.dirty) {
            match self.map.get(&key) {
                Some(value) => put.push((key, value.clone())),
                None => deleted.push(key),
            }
        }
        (put, deleted)
    }
}

/// OpenMLS records and the app's own records share one store, so one
/// transaction covers a group state change and what the app keeps with it.
pub struct Provider {
    crypto: CryptoProvider,
    storage: Storage,
    app: RwLock<Tracked>,
}

#[derive(Clone, PartialEq, Debug)]
pub struct Snapshot {
    pub mls: Records,
    pub app: Records,
}

/// The keys written and deleted since the last `take_changes`, in the key
/// space of `records`.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Dirty {
    pub put: Vec<(Vec<u8>, Vec<u8>)>,
    pub deleted: Vec<Vec<u8>>,
}

#[derive(Debug)]
pub enum RecordsError {
    UnknownKeySpace,
    Crypto(CryptoError),
}

impl Provider {
    pub fn new() -> Result<Self, CryptoError> {
        Self::restore(Snapshot { mls: Records::new(), app: Records::new() })
    }

    pub fn restore(snapshot: Snapshot) -> Result<Self, CryptoError> {
        Ok(Self {
            crypto: CryptoProvider::new()?,
            storage: Storage { values: RwLock::new(Tracked::new(snapshot.mls)) },
            app: RwLock::new(Tracked::new(snapshot.app)),
        })
    }

    /// Clones the whole store; for tests and tools, not for a call path.
    pub fn snapshot(&self) -> Snapshot {
        Snapshot {
            mls: self.storage.values.read().unwrap().map.clone(),
            app: self.app.read().unwrap().map.clone(),
        }
    }

    /// Runs `f` as one transaction: every write it made is undone when it
    /// returns `Err`. Transactions nest; an inner failure undoes the inner
    /// writes only.
    pub fn transaction<T, E>(&self, f: impl FnOnce(&Self) -> Result<T, E>) -> Result<T, E> {
        self.storage.values.write().unwrap().begin();
        self.app.write().unwrap().begin();
        let result = f(self);
        let mut mls = self.storage.values.write().unwrap();
        let mut app = self.app.write().unwrap();
        if result.is_ok() {
            mls.commit();
            app.commit();
        } else {
            mls.rollback();
            app.rollback();
        }
        result
    }

    /// Takes the keys written or deleted since the previous call, with their
    /// current values, sorted by key. Applied to the records as of the
    /// previous call they give `records()`.
    pub fn take_changes(&self) -> Dirty {
        let (mls_put, mls_deleted) = self.storage.values.write().unwrap().take_dirty();
        let (app_put, app_deleted) = self.app.write().unwrap().take_dirty();
        let prefixed = |prefix: &[u8], key: Vec<u8>| [prefix, &key].concat();
        let mut put: Vec<(Vec<u8>, Vec<u8>)> = mls_put
            .into_iter()
            .map(|(key, value)| (prefixed(MLS_PREFIX, key), value))
            .chain(app_put.into_iter().map(|(key, value)| (prefixed(APP_PREFIX, key), value)))
            .collect();
        let mut deleted: Vec<Vec<u8>> = mls_deleted
            .into_iter()
            .map(|key| prefixed(MLS_PREFIX, key))
            .chain(app_deleted.into_iter().map(|key| prefixed(APP_PREFIX, key)))
            .collect();
        put.sort();
        deleted.sort();
        Dirty { put, deleted }
    }

    pub fn from_records(records: Records) -> Result<Self, RecordsError> {
        let mut snapshot = Snapshot { mls: Records::new(), app: Records::new() };
        for (key, value) in records {
            if let Some(key) = key.strip_prefix(MLS_PREFIX) {
                snapshot.mls.insert(key.to_vec(), value);
            } else if let Some(key) = key.strip_prefix(APP_PREFIX) {
                snapshot.app.insert(key.to_vec(), value);
            } else {
                return Err(RecordsError::UnknownKeySpace);
            }
        }
        Self::restore(snapshot).map_err(RecordsError::Crypto)
    }

    pub fn records(&self) -> Records {
        let snapshot = self.snapshot();
        let mls = snapshot.mls.into_iter().map(|(key, value)| ([MLS_PREFIX, &key].concat(), value));
        let app = snapshot.app.into_iter().map(|(key, value)| ([APP_PREFIX, &key].concat(), value));
        mls.chain(app).collect()
    }

    pub fn put_app(&self, key: &[u8], value: &[u8]) {
        self.app.write().unwrap().insert(key.to_vec(), value.to_vec());
    }

    pub fn app(&self, key: &[u8]) -> Option<Vec<u8>> {
        self.app.read().unwrap().get(key).cloned()
    }

    pub fn delete_app(&self, key: &[u8]) {
        self.app.write().unwrap().remove(key);
    }

    pub fn app_keys(&self, prefix: &[u8]) -> Vec<Vec<u8>> {
        self.app.read().unwrap().keys_with_prefix(prefix)
    }
}

impl OpenMlsProvider for Provider {
    type CryptoProvider = CryptoProvider;
    type RandProvider = CryptoProvider;
    type StorageProvider = Storage;

    fn storage(&self) -> &Self::StorageProvider {
        &self.storage
    }

    fn crypto(&self) -> &Self::CryptoProvider {
        &self.crypto
    }

    fn rand(&self) -> &Self::RandProvider {
        &self.crypto
    }
}
