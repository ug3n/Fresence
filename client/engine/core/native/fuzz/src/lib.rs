use std::cell::RefCell;
use std::sync::Arc;

use arbitrary::Arbitrary;
use fresence_mls::device::{
    CommitIntent, CommitView, Device, DeviceKey, GroupExtension, MlsError, Rules, WelcomeView,
};
use fresence_mls::group::Verdict;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer as _;

pub const GROUP_ID: [u8; 16] = [
    0x22, 0x29, 0x30, 0x37, 0x3e, 0x45, 0x4c, 0x53, 0x5a, 0x61, 0x68, 0x6f, 0x76, 0x7d, 0x84, 0x8b,
];

const MAX_EXTENSIONS: usize = 3;
const MAX_EXTENSION_DATA: usize = 48;

struct Key(SignatureKeyPair);

impl DeviceKey for Key {
    fn public_key(&self) -> Result<Vec<u8>, MlsError> {
        Ok(self.0.public().to_vec())
    }

    fn sign(&self, payload: Vec<u8>) -> Result<Option<Vec<u8>>, MlsError> {
        Ok(self.0.sign(&payload).ok())
    }
}

pub struct Peer {
    pub account: Vec<u8>,
    pub device: Device,
}

impl Peer {
    pub fn new(name: u8, extension_kinds: &[u16]) -> Self {
        let account = vec![name; 32];
        let key = Arc::new(Key(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
        let device = Device::open(account.clone(), key, extension_kinds.to_vec(), vec![]).unwrap();
        Self { account, device }
    }
}

#[derive(Debug, Default)]
pub struct Capture {
    pub commit: RefCell<Option<CommitView>>,
    pub welcome: RefCell<Option<WelcomeView>>,
}

impl Rules for Capture {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError> {
        *self.commit.borrow_mut() = Some(commit.clone());
        Ok(Verdict::Accept)
    }

    fn welcome(&self, welcome: &WelcomeView) -> Result<Verdict, MlsError> {
        *self.welcome.borrow_mut() = Some(welcome.clone());
        Ok(Verdict::Accept)
    }
}

#[derive(Debug, Arbitrary)]
pub struct Scenario {
    room: Vec<(u16, Vec<u8>)>,
    next: Vec<(u16, Vec<u8>)>,
    pub update_path: bool,
    patches: Vec<(u16, u8)>,
}

impl Scenario {
    pub fn room(&self) -> Vec<GroupExtension> {
        extensions(&self.room)
    }

    pub fn next(&self) -> Vec<GroupExtension> {
        extensions(&self.next)
    }

    pub fn kinds(&self) -> Vec<u16> {
        self.room().iter().chain(self.next().iter()).map(|extension| extension.kind).collect()
    }

    pub fn patched(&self, wire: &[u8]) -> Vec<u8> {
        let mut wire = wire.to_vec();
        for (position, mask) in &self.patches {
            let at = usize::from(*position) % wire.len();
            wire[at] ^= mask;
        }
        wire
    }

    pub fn intent_to_update(&self) -> CommitIntent {
        let next = self.next();
        CommitIntent { update_path: self.update_path, extensions: (!next.is_empty()).then_some(next), ..Default::default() }
    }
}

fn extensions(raw: &[(u16, Vec<u8>)]) -> Vec<GroupExtension> {
    raw.iter()
        .take(MAX_EXTENSIONS)
        .map(|(kind, data)| GroupExtension { kind: *kind, data: data[..data.len().min(MAX_EXTENSION_DATA)].to_vec() })
        .collect()
}
