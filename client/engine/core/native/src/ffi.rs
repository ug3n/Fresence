use std::sync::Arc;

use crate::device::{
    Changes, Commit, CommitIntent, CommitView, Device, DeviceKey, GroupExtension, KeyPackages, Leaf, MlsError, Processed,
    Record, Sent,
    ProposalView, Rules, WelcomeView,
};
use crate::group::{epoch_tag as group_epoch_tag, Verdict};
use crate::refusal::Refusal;
use crate::pairing::{self, Direction, PairingKey, Sealed, CHANNEL_ID_LEN};
use crate::provider::Provider;
use crate::sign;

#[uniffi::export(with_foreign)]
pub trait GroupRules: Send + Sync {
    fn commit(&self, commit: CommitView) -> Result<Verdict, MlsError>;
    fn welcome(&self, welcome: WelcomeView) -> Result<Verdict, MlsError>;
    fn application(&self, sender: Leaf) -> Result<Verdict, MlsError>;
}

struct ForeignRules(Arc<dyn GroupRules>);

impl Rules for ForeignRules {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError> {
        self.0.commit(commit.clone())
    }

    fn welcome(&self, welcome: &WelcomeView) -> Result<Verdict, MlsError> {
        self.0.welcome(welcome.clone())
    }

    fn application(&self, sender: &Leaf) -> Result<Verdict, MlsError> {
        self.0.application(sender.clone())
    }
}

#[derive(uniffi::Object)]
pub struct MlsDevice(Device);

#[uniffi::export]
impl MlsDevice {
    #[uniffi::constructor]
    pub fn open(
        account_id: Vec<u8>,
        key: Arc<dyn DeviceKey>,
        extension_kinds: Vec<u16>,
        records: Vec<Record>,
    ) -> Result<Arc<Self>, MlsError> {
        Device::open(account_id, key, extension_kinds, records).map(|device| Arc::new(Self(device)))
    }

    pub fn take_changes(&self) -> Changes {
        self.0.take_changes()
    }

    pub fn key_packages(&self, count: u32) -> Result<KeyPackages, MlsError> {
        self.0.key_packages(count)
    }

    pub fn last_resort_key_package(&self) -> Result<KeyPackages, MlsError> {
        self.0.last_resort_key_package()
    }

    pub fn key_package_leaf(&self, key_package: Vec<u8>) -> Result<Leaf, MlsError> {
        self.0.key_package_leaf(key_package)
    }

    pub fn create_group(&self, group_id: Vec<u8>, extensions: Vec<GroupExtension>) -> Result<(), MlsError> {
        self.0.create_group(group_id, extensions)
    }

    pub fn epoch(&self, group_id: Vec<u8>) -> Result<u64, MlsError> {
        self.0.epoch(group_id)
    }

    pub fn members(&self, group_id: Vec<u8>) -> Result<Vec<Leaf>, MlsError> {
        self.0.members(group_id)
    }

    pub fn extensions(&self, group_id: Vec<u8>) -> Result<Vec<GroupExtension>, MlsError> {
        self.0.extensions(group_id)
    }

    pub fn pending_proposals(&self, group_id: Vec<u8>) -> Result<Vec<ProposalView>, MlsError> {
        self.0.pending_proposals(group_id)
    }

    pub fn cursor(&self, group_id: Vec<u8>) -> Option<u64> {
        self.0.cursor(group_id)
    }

    pub fn epoch_sends(&self, group_id: Vec<u8>) -> u64 {
        self.0.epoch_sends(group_id)
    }

    pub fn broken(&self, group_id: Vec<u8>) -> Option<Refusal> {
        self.0.broken(group_id)
    }

    pub fn commit_tag(&self, group_id: Vec<u8>) -> Option<Vec<u8>> {
        self.0.commit_tag(group_id)
    }

    pub fn own_leaf(&self, group_id: Vec<u8>) -> Result<u32, MlsError> {
        self.0.own_leaf(group_id)
    }

    pub fn delete_group(&self, group_id: Vec<u8>, reason: Option<Refusal>) -> Result<(), MlsError> {
        self.0.delete_group(group_id, reason)
    }

    pub fn skip(&self, group_id: Vec<u8>, seq: u64) -> Result<(), MlsError> {
        self.0.skip(group_id, seq)
    }

    pub fn commit(&self, group_id: Vec<u8>, intent: CommitIntent, tag: Vec<u8>, rules: Option<Arc<dyn GroupRules>>) -> Result<Commit, MlsError> {
        let rules = rules.map(ForeignRules);
        self.0.commit_under(group_id, intent, tag, rules.as_ref().map(|rules| rules as &dyn Rules))
    }

    pub fn clear_pending_commit(&self, group_id: Vec<u8>) -> Result<(), MlsError> {
        self.0.clear_pending_commit(group_id)
    }

    pub fn propose_leave(&self, group_id: Vec<u8>) -> Result<Sent, MlsError> {
        self.0.propose_leave(group_id)
    }

    pub fn send(&self, group_id: Vec<u8>, plaintext: Vec<u8>, supersedes: Option<Vec<u8>>) -> Result<Sent, MlsError> {
        self.0.send(group_id, plaintext, supersedes)
    }

    pub fn resendable(&self, group_id: Vec<u8>, wire: Vec<u8>, sends: u64) -> bool {
        self.0.resendable(group_id, wire, sends)
    }

    pub fn holds_sent(&self, group_id: Vec<u8>, wire: Vec<u8>) -> bool {
        self.0.holds_sent(group_id, wire)
    }

    pub fn discard(&self, group_id: Vec<u8>, wire: Vec<u8>) -> Result<(), MlsError> {
        self.0.discard(group_id, wire)
    }

    pub fn process(&self, group_id: Vec<u8>, seq: u64, wire: Vec<u8>, rules: Arc<dyn GroupRules>) -> Result<Processed, MlsError> {
        self.0.process(group_id, seq, wire, &ForeignRules(rules))
    }

    pub fn join(&self, welcome: Vec<u8>, cursor: u64, rules: Arc<dyn GroupRules>) -> Result<Vec<u8>, MlsError> {
        self.0.join(welcome, cursor, &ForeignRules(rules))
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ProvisionSealed {
    pub enc: Vec<u8>,
    pub ct: Vec<u8>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ProvisionDirection {
    ToLiveDevice,
    ToNewDevice,
}

#[uniffi::export]
pub fn join_request_mac(
    secret: Vec<u8>,
    group_id: Vec<u8>,
    invite_id: Vec<u8>,
    request_id: Vec<u8>,
    joiner_account_id: Vec<u8>,
    joiner_device_key: Vec<u8>,
) -> Vec<u8> {
    pairing::join_request_mac(&secret, &group_id, &invite_id, &request_id, &joiner_account_id, &joiner_device_key)
}

#[uniffi::export]
pub fn epoch_tag(epoch: u64, authenticator: Vec<u8>) -> Result<Vec<u8>, MlsError> {
    let provider = Provider::new().map_err(|error| MlsError::OpenMls(format!("{error:?}")))?;
    Ok(group_epoch_tag(&provider, epoch, &authenticator))
}

#[uniffi::export]
pub fn ed25519_public_key(seed: Vec<u8>) -> Result<Vec<u8>, MlsError> {
    sign::public_key(&seed).map(|key| key.to_vec())
}

#[uniffi::export]
pub fn ed25519_sign(seed: Vec<u8>, message: Vec<u8>) -> Result<Vec<u8>, MlsError> {
    sign::sign(&seed, &message).map(|signature| signature.to_vec())
}

#[uniffi::export]
pub fn ed25519_verify(public_key: Vec<u8>, message: Vec<u8>, signature: Vec<u8>) -> bool {
    sign::verify(&public_key, &message, &signature)
}

#[uniffi::export]
pub fn provision_info(channel_id: Vec<u8>, direction: ProvisionDirection) -> Result<Vec<u8>, MlsError> {
    let channel_id: [u8; CHANNEL_ID_LEN] = channel_id.try_into().map_err(|_| MlsError::Decode)?;
    let direction = match direction {
        ProvisionDirection::ToLiveDevice => Direction::ToLiveDevice,
        ProvisionDirection::ToNewDevice => Direction::ToNewDevice,
    };
    Ok(pairing::info(&channel_id, direction))
}

#[uniffi::export]
pub fn provision_seal(public_key: Vec<u8>, info: Vec<u8>, psk: Vec<u8>, plaintext: Vec<u8>) -> Result<ProvisionSealed, MlsError> {
    let Sealed { enc, ct } = pairing::seal(&public_key, &info, &psk, &plaintext).map_err(|_| MlsError::Decode)?;
    Ok(ProvisionSealed { enc, ct })
}

#[derive(uniffi::Object)]
pub struct ProvisionKey(PairingKey);

#[uniffi::export]
impl ProvisionKey {
    #[uniffi::constructor]
    pub fn generate() -> Result<Arc<Self>, MlsError> {
        PairingKey::generate().map(|key| Arc::new(Self(key))).map_err(|_| MlsError::Decode)
    }

    pub fn public_key(&self) -> Vec<u8> {
        self.0.public_key().to_vec()
    }

    pub fn open(&self, sealed: ProvisionSealed, info: Vec<u8>, psk: Vec<u8>) -> Result<Vec<u8>, MlsError> {
        let sealed = Sealed { enc: sealed.enc, ct: sealed.ct };
        self.0.open(&sealed, &info, &psk).map_err(|_| MlsError::Decode)
    }
}

#[cfg(feature = "test-hooks")]
#[no_mangle]
pub extern "C" fn fresence_mls_test_set_key_package_lifetime(seconds: u64) {
    crate::device::KEY_PACKAGE_LIFETIME_OVERRIDE_SECONDS.store(seconds, std::sync::atomic::Ordering::Relaxed);
}
