#![allow(dead_code)]

use fresence_mls::group::{settle_staged_commit, CommitOutcome};
use fresence_mls::openmls::prelude::*;
use fresence_mls::provider::Provider;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use tls_codec::{Deserialize as _, Serialize as _};

pub struct Client {
    pub provider: Provider,
    pub signer: SignatureKeyPair,
    pub credential: CredentialWithKey,
}

impl Client {
    pub fn new(name: &str) -> Self {
        let provider = Provider::new().unwrap();
        let signer = SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap();
        let credential = CredentialWithKey {
            credential: BasicCredential::new(name.as_bytes().to_vec()).into(),
            signature_key: signer.public().into(),
        };
        Self { provider, signer, credential }
    }

    pub fn key_package(&self) -> KeyPackageBundle {
        self.key_package_with(Lifetime::default())
    }

    pub fn key_package_with(&self, lifetime: Lifetime) -> KeyPackageBundle {
        KeyPackage::builder()
            .key_package_lifetime(lifetime)
            .build(CIPHERSUITE, &self.provider, &self.signer, self.credential.clone())
            .unwrap()
    }

    pub fn create_group(&self) -> MlsGroup {
        MlsGroup::new(&self.provider, &self.signer, &create_config(), self.credential.clone()).unwrap()
    }

    pub fn join(&self, welcome: &[u8]) -> MlsGroup {
        fresence_mls::group::join_welcome(&self.provider, &join_config(), welcome_of(welcome), None, 0, |_| fresence_mls::group::Verdict::Accept)
            .unwrap()
    }

    pub fn stage(&self, group: &mut MlsGroup, wire: &[u8]) -> StagedCommit {
        match self.process(group, wire).into_content() {
            ProcessedMessageContent::StagedCommitMessage(staged) => *staged,
            other => panic!("expected a commit, got {other:?}"),
        }
    }

    pub fn process(&self, group: &mut MlsGroup, wire: &[u8]) -> ProcessedMessage {
        group.process_message(&self.provider, protocol(wire)).unwrap()
    }

    pub fn merge(&self, group: &mut MlsGroup, wire: &[u8]) -> CommitOutcome {
        let staged = self.stage(group, wire);
        settle_staged_commit(group, &self.provider, staged, |_| true).unwrap()
    }

    pub fn store_proposal(&self, group: &mut MlsGroup, wire: &[u8]) {
        match self.process(group, wire).into_content() {
            ProcessedMessageContent::ProposalMessage(proposal) => {
                group.store_pending_proposal(self.provider.storage(), *proposal).unwrap()
            }
            other => panic!("expected a proposal, got {other:?}"),
        }
    }

    pub fn send(&self, group: &mut MlsGroup, text: &str) -> Vec<u8> {
        fresence_mls::group::send_message(group, &self.provider, &self.signer, text.as_bytes()).unwrap()
    }

    pub fn read(&self, group: &mut MlsGroup, wire: &[u8]) -> Vec<u8> {
        match self.process(group, wire).into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => message.into_bytes(),
            other => panic!("expected an application message, got {other:?}"),
        }
    }
}

pub fn create_config() -> MlsGroupCreateConfig {
    MlsGroupCreateConfig::builder()
        .ciphersuite(CIPHERSUITE)
        .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
        .use_ratchet_tree_extension(true)
        .build()
}

pub fn join_config() -> MlsGroupJoinConfig {
    MlsGroupJoinConfig::builder()
        .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
        .use_ratchet_tree_extension(true)
        .build()
}

pub fn wire(message: &MlsMessageOut) -> Vec<u8> {
    message.tls_serialize_detached().unwrap()
}

pub fn parse(wire: &[u8]) -> MlsMessageIn {
    MlsMessageIn::tls_deserialize_exact(wire).unwrap()
}

pub fn protocol(wire: &[u8]) -> ProtocolMessage {
    parse(wire).try_into_protocol_message().unwrap()
}

pub fn welcome_of(wire: &[u8]) -> Welcome {
    match parse(wire).extract() {
        MlsMessageBodyIn::Welcome(welcome) => welcome,
        other => panic!("expected a Welcome, got {other:?}"),
    }
}

pub use fresence_mls::pairing::{join_request_mac, JOIN_REQUEST_LABEL};

/// Alice creates the group and adds each of `others` in one commit.
pub fn group_of(alice: &Client, others: &[&Client]) -> (MlsGroup, Vec<MlsGroup>) {
    let mut group = alice.create_group();
    let key_packages: Vec<KeyPackage> = others.iter().map(|c| c.key_package().key_package().clone()).collect();
    let (_, welcome, _) = group.add_members(&alice.provider, &alice.signer, &key_packages).unwrap();
    group.merge_pending_commit(&alice.provider).unwrap();
    let welcome = wire(&welcome);
    let joined = others.iter().map(|c| c.join(&welcome)).collect();
    (group, joined)
}
