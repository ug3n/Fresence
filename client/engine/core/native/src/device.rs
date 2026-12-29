use std::sync::Arc;

use openmls::framing::errors::MessageDecryptionError;
use openmls::prelude::*;
use openmls::framing::errors::SecretTreeError;
use openmls_traits::signatures::{Signer, SignerError};
use openmls_traits::types::SignatureScheme;
use tls_codec::{Deserialize as _, Serialize as _};

use crate::group::{
    advance_cursor, begin_group, broken_key, broken_of, commit_tag_key, cursor_of, forget_group,
    check_epoch_tag, group_aad, is_pending_commit, join_welcome, keep_pending_commit, send_message, sent_plaintext,
    settle_pending_commit, settle_staged_commit, CommitOutcome, TagCheck, Verdict, WelcomeRefusal, epoch_sends,
    discard_sent, holds_sent,
};
use crate::provider::{Provider, Records, RecordsError};
use crate::refusal::Refusal;
use crate::store::StorageError;
use crate::CIPHERSUITE;

const KEY_PACKAGE_LIFETIME_SECONDS: u64 = 180 * 86_400;

#[cfg(feature = "test-hooks")]
pub static KEY_PACKAGE_LIFETIME_OVERRIDE_SECONDS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

fn key_package_lifetime_seconds() -> u64 {
    #[cfg(feature = "test-hooks")]
    match KEY_PACKAGE_LIFETIME_OVERRIDE_SECONDS.load(std::sync::atomic::Ordering::Relaxed) {
        0 => {}
        seconds => return seconds,
    }
    KEY_PACKAGE_LIFETIME_SECONDS
}
const MAX_FORWARD_DISTANCE: u32 = 20_000;
const OUT_OF_ORDER_TOLERANCE: u32 = 5;

#[uniffi::export(with_foreign)]
pub trait DeviceKey: Send + Sync {
    fn public_key(&self) -> Result<Vec<u8>, MlsError>;
    fn sign(&self, payload: Vec<u8>) -> Result<Option<Vec<u8>>, MlsError>;
}

pub trait Rules {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError>;
    fn welcome(&self, welcome: &WelcomeView) -> Result<Verdict, MlsError>;
    fn application(&self, _sender: &Leaf) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Record {
    pub key: Vec<u8>,
    pub value: Vec<u8>,
}

#[derive(Debug, Default, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Changes {
    pub put: Vec<Record>,
    pub deleted: Vec<Vec<u8>>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Leaf {
    pub index: u32,
    pub account: Vec<u8>,
    pub key: Vec<u8>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct GroupExtension {
    pub kind: u16,
    pub data: Vec<u8>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum ProposalKind {
    Add { account: Vec<u8>, key: Vec<u8> },
    Update,
    Remove { leaf: u32 },
    PreSharedKey,
    ReInit,
    ExternalInit,
    GroupContextExtensions,
    Other { kind: u16 },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ProposalView {
    pub sender: Option<u32>,
    pub inline: bool,
    pub kind: ProposalKind,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CommitView {
    pub group_id: Vec<u8>,
    pub epoch: u64,
    pub committer: Option<u32>,
    pub members: Vec<Leaf>,
    pub proposals: Vec<ProposalView>,
    pub path_leaf: Option<Leaf>,
    pub extensions: Vec<GroupExtension>,
    pub required_extensions: Vec<u16>,
    pub self_removed: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct WelcomeView {
    pub group_id: Vec<u8>,
    pub epoch: u64,
    pub signer: Leaf,
    pub own: Leaf,
    pub members: Vec<Leaf>,
    pub extensions: Vec<GroupExtension>,
    pub required_extensions: Vec<u16>,
}

#[derive(Debug, Default, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CommitIntent {
    pub add: Vec<Vec<u8>>,
    pub remove: Vec<u32>,
    pub extensions: Option<Vec<GroupExtension>>,
    pub update_path: bool,
}

/// A commit and its Welcome. The bytes may leave the device only after the
/// caller wrote `changes` durably.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Commit {
    pub commit: Vec<u8>,
    pub welcome: Option<Vec<u8>>,
    pub changes: Changes,
}

/// A message or proposal for the network. The bytes may leave the device only
/// after the caller wrote `changes` durably: a lost write with bytes already
/// sent reuses a sender-ratchet generation for a different plaintext.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Sent {
    pub wire: Vec<u8>,
    pub epoch: u64,
    pub changes: Changes,
}

/// KeyPackages for upload. They may be uploaded only after the caller wrote
/// `changes` durably, which holds their private keys.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct KeyPackages {
    pub key_packages: Vec<Vec<u8>>,
    pub changes: Changes,
}

/// One outcome per log entry; callers match on the variant, never on text.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum Processed {
    Application { sender: Leaf, plaintext: Vec<u8> },
    Proposal { sender: Option<Leaf> },
    Commit { outcome: Settled, lost_own_commit: bool },
    OwnCommitMerged { tag: Vec<u8>, path: bool },
    OwnCommitUnknown,
    OwnMessage { sender: Leaf, plaintext: Option<Vec<u8>> },
    OwnProposal { sender: Leaf },
    StaleCommit,
    Duplicate,
    EpochTooOld,
    FarFuture,
    Refused { code: Refusal },
    Diverged { code: Refusal },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Settled {
    Merged,
    SelfRemoved,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Error)]
pub enum MlsError {
    Decode,
    NotPrivateMessage,
    WrongGroup,
    UnknownGroup,
    GroupExists,
    InvalidKeyPackage,
    Refused { code: Refusal },
    Retry,
    CommitUnprocessable(String),
    OpenMls(String),
    Callback(String),
}

impl MlsError {
    fn openmls(error: impl std::fmt::Debug) -> Self {
        Self::OpenMls(format!("{error:?}"))
    }
}

impl std::fmt::Display for MlsError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        std::fmt::Debug::fmt(self, f)
    }
}

impl std::error::Error for MlsError {}

impl From<uniffi::UnexpectedUniFFICallbackError> for MlsError {
    fn from(error: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Callback(error.reason)
    }
}

struct KeySigner<'a>(&'a dyn DeviceKey);

impl Signer for KeySigner<'_> {
    fn sign(&self, payload: &[u8]) -> Result<Vec<u8>, SignerError> {
        self.0.sign(payload.to_vec()).ok().flatten().ok_or(SignerError::SigningError)
    }

    fn signature_scheme(&self) -> SignatureScheme {
        SignatureScheme::ED25519
    }
}

pub struct Device {
    provider: Provider,
    key: Arc<dyn DeviceKey>,
    credential: CredentialWithKey,
    extension_kinds: Vec<u16>,
}

impl Device {
    pub fn open(
        account_id: Vec<u8>,
        key: Arc<dyn DeviceKey>,
        extension_kinds: Vec<u16>,
        records: Vec<Record>,
    ) -> Result<Self, MlsError> {
        let records: Records = records.into_iter().map(|r| (r.key, r.value)).collect();
        let provider = Provider::from_records(records).map_err(|error| match error {
            RecordsError::UnknownKeySpace => MlsError::Decode,
            RecordsError::Crypto(error) => MlsError::openmls(error),
        })?;
        let credential = CredentialWithKey {
            credential: BasicCredential::new(account_id).into(),
            signature_key: key.public_key()?.into(),
        };
        Ok(Self { provider, key, credential, extension_kinds })
    }

    /// Everything written since the last call that returned `Changes`.
    pub fn take_changes(&self) -> Changes {
        let dirty = self.provider.take_changes();
        Changes {
            put: dirty.put.into_iter().map(|(key, value)| Record { key, value }).collect(),
            deleted: dirty.deleted,
        }
    }

    pub fn provider(&self) -> &Provider {
        &self.provider
    }

    fn signer(&self) -> KeySigner<'_> {
        KeySigner(self.key.as_ref())
    }

    fn capabilities(&self, last_resort: bool) -> Capabilities {
        let mut kinds: Vec<ExtensionType> =
            self.extension_kinds.iter().map(|kind| ExtensionType::Unknown(*kind)).collect();
        if last_resort {
            kinds.push(ExtensionType::LastResort);
        }
        Capabilities::new(None, Some(&[CIPHERSUITE]), Some(&kinds), None, None)
    }

    pub fn key_packages(&self, count: u32) -> Result<KeyPackages, MlsError> {
        self.build_key_packages(count, false)
    }

    pub fn last_resort_key_package(&self) -> Result<KeyPackages, MlsError> {
        self.build_key_packages(1, true)
    }

    fn build_key_packages(&self, count: u32, last_resort: bool) -> Result<KeyPackages, MlsError> {
        let key_packages = self.provider.transaction(|provider| {
            (0..count)
                .map(|_| {
                    let mut builder = KeyPackage::builder()
                        .key_package_lifetime(Lifetime::new(key_package_lifetime_seconds()))
                        .leaf_node_capabilities(self.capabilities(last_resort));
                    if last_resort {
                        builder = builder.mark_as_last_resort();
                    }
                    let bundle = builder
                        .build(CIPHERSUITE, provider, &self.signer(), self.credential.clone())
                        .map_err(MlsError::openmls)?;
                    encode(&MlsMessageOut::from(bundle.key_package().clone()))
                })
                .collect::<Result<Vec<_>, MlsError>>()
        })?;
        Ok(KeyPackages { key_packages, changes: self.take_changes() })
    }

    pub fn key_package_leaf(&self, key_package: Vec<u8>) -> Result<Leaf, MlsError> {
        let key_package = self.validate_key_package(&key_package)?;
        leaf_of(u32::MAX, key_package.leaf_node().credential(), key_package.leaf_node().signature_key())
    }

    fn validate_key_package(&self, wire: &[u8]) -> Result<KeyPackage, MlsError> {
        let MlsMessageBodyIn::KeyPackage(key_package) = decode(wire)?.extract() else {
            return Err(MlsError::InvalidKeyPackage);
        };
        let key_package = key_package
            .validate(self.provider.crypto(), ProtocolVersion::Mls10)
            .map_err(|_| MlsError::InvalidKeyPackage)?;
        if key_package.ciphersuite() != CIPHERSUITE {
            return Err(MlsError::InvalidKeyPackage);
        }
        Ok(key_package)
    }

    pub fn create_group(&self, group_id: Vec<u8>, extensions: Vec<GroupExtension>) -> Result<(), MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        if self.load(&group_id).is_ok() {
            return Err(MlsError::GroupExists);
        }
        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(CIPHERSUITE)
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .use_ratchet_tree_extension(true)
            .sender_ratchet_configuration(SenderRatchetConfiguration::new(OUT_OF_ORDER_TOLERANCE, MAX_FORWARD_DISTANCE))
            .capabilities(self.capabilities(false))
            .with_group_context_extensions(group_extensions(&extensions)?)
            .build();
        self.provider.transaction(|provider| {
            MlsGroup::new_with_group_id(provider, &self.signer(), &config, group_id.clone(), self.credential.clone())
                .map_err(MlsError::openmls)?;
            begin_group(provider, &group_id, 0);
            Ok(())
        })
    }

    pub fn extensions(&self, group_id: Vec<u8>) -> Result<Vec<GroupExtension>, MlsError> {
        Ok(view_extensions(self.load(&GroupId::from_slice(&group_id))?.extensions()).0)
    }

    pub fn pending_proposals(&self, group_id: Vec<u8>) -> Result<Vec<ProposalView>, MlsError> {
        let group = self.load(&GroupId::from_slice(&group_id))?;
        group
            .pending_proposals()
            .map(|queued| {
                Ok(ProposalView {
                    sender: member_index(queued.sender()),
                    inline: false,
                    kind: proposal_kind(queued.proposal())?,
                })
            })
            .collect()
    }

    pub fn cursor(&self, group_id: Vec<u8>) -> Option<u64> {
        cursor_of(&self.provider, &GroupId::from_slice(&group_id))
    }

    pub fn epoch_sends(&self, group_id: Vec<u8>) -> u64 {
        epoch_sends(&self.provider, &GroupId::from_slice(&group_id))
    }

    pub fn broken(&self, group_id: Vec<u8>) -> Option<Refusal> {
        broken_of(&self.provider, &GroupId::from_slice(&group_id))
    }

    pub fn commit_tag(&self, group_id: Vec<u8>) -> Option<Vec<u8>> {
        self.provider.app(&commit_tag_key(&GroupId::from_slice(&group_id)))
    }

    fn load(&self, group_id: &GroupId) -> Result<MlsGroup, MlsError> {
        MlsGroup::load(self.provider.storage(), group_id)
            .map_err(MlsError::openmls)?
            .ok_or(MlsError::UnknownGroup)
    }

    pub fn epoch(&self, group_id: Vec<u8>) -> Result<u64, MlsError> {
        Ok(self.load(&GroupId::from_slice(&group_id))?.epoch().as_u64())
    }

    pub fn members(&self, group_id: Vec<u8>) -> Result<Vec<Leaf>, MlsError> {
        members_of(self.load(&GroupId::from_slice(&group_id))?.members())
    }

    pub fn own_leaf(&self, group_id: Vec<u8>) -> Result<u32, MlsError> {
        Ok(self.load(&GroupId::from_slice(&group_id))?.own_leaf_index().u32())
    }

    /// With a reason the group is replaced by its broken marker. Without one
    /// everything of the group goes, the marker too, and a group that is not
    /// held is no error.
    pub fn delete_group(&self, group_id: Vec<u8>, reason: Option<Refusal>) -> Result<(), MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        let group = match self.load(&group_id) {
            Ok(group) => Some(group),
            Err(MlsError::UnknownGroup) if reason.is_none() => None,
            Err(error) => return Err(error),
        };
        self.provider.transaction(|provider| {
            if let Some(mut group) = group {
                group.delete(provider.storage()).map_err(MlsError::openmls)?;
            }
            forget_group(provider, &group_id);
            match reason {
                Some(reason) => provider.put_app(&broken_key(&group_id), reason.name().as_bytes()),
                None => provider.delete_app(&broken_key(&group_id)),
            }
            Ok(())
        })
    }

    pub fn skip(&self, group_id: Vec<u8>, seq: u64) -> Result<(), MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        self.load(&group_id)?;
        self.provider.transaction(|provider| {
            advance_cursor(provider, &group_id, seq);
            Ok(())
        })
    }

    pub fn commit(&self, group_id: Vec<u8>, intent: CommitIntent, tag: Vec<u8>) -> Result<Commit, MlsError> {
        self.commit_under(group_id, intent, tag, None)
    }

    /// Stages nothing and returns `Refused` or `Retry` when `rules` do not
    /// accept the commit as its readers will see it.
    pub fn commit_under(&self, group_id: Vec<u8>, intent: CommitIntent, tag: Vec<u8>, rules: Option<&dyn Rules>) -> Result<Commit, MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        let mut group = self.load(&group_id)?;
        if group.pending_commit().is_some() {
            return Err(MlsError::OpenMls("pending commit".into()));
        }
        let adds = intent
            .add
            .iter()
            .map(|wire| self.validate_key_package(wire))
            .collect::<Result<Vec<_>, _>>()?;
        let own = group.own_leaf_index();
        let (commit, welcome) = self.provider.transaction(|provider| {
            group.set_aad(group_aad(provider, &group));
            let mut builder = group
                .commit_builder()
                .force_self_update(intent.update_path)
                .propose_adds(adds)
                .propose_removals(intent.remove.iter().map(|leaf| LeafNodeIndex::new(*leaf)));
            if let Some(extensions) = &intent.extensions {
                builder = builder
                    .propose_group_context_extensions(group_extensions(extensions)?)
                    .map_err(MlsError::openmls)?;
            }
            let bundle = builder
                .load_psks(provider.storage())
                .map_err(MlsError::openmls)?
                .build(provider.rand(), provider.crypto(), &self.signer(), |queued| {
                    !removes_leaf(queued.proposal(), own)
                })
                .map_err(MlsError::openmls)?
                .stage_commit(provider)
                .map_err(MlsError::openmls)?;
            if let Some(rules) = rules {
                let staged = group.pending_commit().expect("staged above");
                match rules.commit(&commit_view(&group, &Sender::Member(own), staged)?)? {
                    Verdict::Accept => {}
                    Verdict::Refuse { code } => return Err(MlsError::Refused { code }),
                    Verdict::Retry => return Err(MlsError::Retry),
                }
            }
            let (commit, welcome, _) = bundle.into_messages();
            let commit = encode(&commit)?;
            keep_pending_commit(provider, &group_id, &commit, &tag);
            Ok::<_, MlsError>((commit, welcome.as_ref().map(encode).transpose()?))
        })?;
        Ok(Commit { commit, welcome, changes: self.take_changes() })
    }

    pub fn clear_pending_commit(&self, group_id: Vec<u8>) -> Result<(), MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        let mut group = self.load(&group_id)?;
        self.provider.transaction(|provider| {
            provider.delete_app(&crate::group::pending_commit_key(&group_id));
            provider.delete_app(&commit_tag_key(&group_id));
            group.clear_pending_commit(provider.storage()).map_err(MlsError::openmls)
        })
    }

    pub fn propose_leave(&self, group_id: Vec<u8>) -> Result<Sent, MlsError> {
        let mut group = self.load(&GroupId::from_slice(&group_id))?;
        let epoch = group.epoch().as_u64();
        let wire = self.provider.transaction(|provider| {
            encode(&group.leave_group(provider, &self.signer()).map_err(MlsError::openmls)?)
        })?;
        Ok(Sent { wire, epoch, changes: self.take_changes() })
    }

    pub fn send(&self, group_id: Vec<u8>, plaintext: Vec<u8>, supersedes: Option<Vec<u8>>) -> Result<Sent, MlsError> {
        let mut group = self.load(&GroupId::from_slice(&group_id))?;
        let epoch = group.epoch().as_u64();
        let wire = self
            .provider
            .transaction(|provider| {
                if let Some(old) = &supersedes {
                    discard_sent(provider, group.group_id(), old);
                }
                send_message(&mut group, provider, &self.signer(), &plaintext)
            })
            .map_err(MlsError::openmls)?;
        Ok(Sent { wire, epoch, changes: self.take_changes() })
    }

    /// Whether `wire`, sealed when this device had made `sends` messages in the
    /// epoch, may go out again: its plaintext is still held, so no commit was
    /// merged and no echo was read, and a receiver that read every later message
    /// still accepts it.
    pub fn resendable(&self, group_id: Vec<u8>, wire: Vec<u8>, sends: u64) -> bool {
        let group_id = GroupId::from_slice(&group_id);
        holds_sent(&self.provider, &group_id, &wire)
            && epoch_sends(&self.provider, &group_id).saturating_sub(sends) < u64::from(OUT_OF_ORDER_TOLERANCE)
    }

    /// Whether the plaintext of `wire` is still held: no echo of it was read and
    /// no commit was merged since.
    pub fn holds_sent(&self, group_id: Vec<u8>, wire: Vec<u8>) -> bool {
        holds_sent(&self.provider, &GroupId::from_slice(&group_id), &wire)
    }

    pub fn discard(&self, group_id: Vec<u8>, wire: Vec<u8>) -> Result<(), MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        self.provider.transaction(|provider| {
            discard_sent(provider, &group_id, &wire);
            Ok(())
        })
    }

    pub fn process(&self, group_id: Vec<u8>, seq: u64, wire: Vec<u8>, rules: &dyn Rules) -> Result<Processed, MlsError> {
        let group_id = GroupId::from_slice(&group_id);
        let message = decode(&wire)?
            .try_into_protocol_message()
            .map_err(|_| MlsError::NotPrivateMessage)?;
        let ProtocolMessage::PrivateMessage(private) = &message else {
            return Err(MlsError::NotPrivateMessage);
        };
        if message.group_id() != &group_id {
            return Err(MlsError::WrongGroup);
        }
        let mut group = self.load(&group_id)?;
        let content_type = message.content_type();
        let current = group.epoch();
        if message.epoch() < current {
            if content_type != ContentType::Commit {
                return Ok(Processed::EpochTooOld);
            }
            advance_cursor(&self.provider, &group_id, seq);
            return Ok(Processed::StaleCommit);
        }
        if message.epoch() > current {
            return Ok(Processed::FarFuture);
        }
        let aad = private.aad().to_vec();
        let mut undecryptable = false;
        let result = self.provider.transaction(|provider| {
            let processed = self.apply(provider, &mut group, message, &wire, rules, &mut undecryptable)?;
            match &processed {
                Processed::Commit { outcome: Settled::SelfRemoved, .. } => forget_group(provider, &group_id),
                Processed::EpochTooOld | Processed::FarFuture | Processed::Refused { .. } | Processed::Diverged { .. } => {}
                _ => advance_cursor(provider, &group_id, seq),
            }
            Ok(processed)
        });
        let result = match result {
            Err(_) if undecryptable && matches!(content_type, ContentType::Application | ContentType::Commit) => {
                match check_epoch_tag(&self.provider, &group, &aad) {
                    TagCheck::Matches => result,
                    TagCheck::Diverged => Ok(Processed::Diverged { code: Refusal::EpochTagMismatch }),
                    TagCheck::Refused(code) => Ok(Processed::Refused { code }),
                }
            }
            _ => result,
        };
        result.map_err(|error| match error {
            MlsError::OpenMls(reason) if content_type == ContentType::Commit => MlsError::CommitUnprocessable(reason),
            other => other,
        })
    }

    fn apply(
        &self,
        provider: &Provider,
        group: &mut MlsGroup,
        message: ProtocolMessage,
        wire: &[u8],
        rules: &dyn Rules,
        undecryptable: &mut bool,
    ) -> Result<Processed, MlsError> {
        let content_type = message.content_type();
        {
            let mut lost_own_commit = false;
            if content_type == ContentType::Commit && group.pending_commit().is_some() {
                let mut path = false;
                if is_pending_commit(provider, group.group_id(), wire) {
                    let own = Sender::Member(group.own_leaf_index());
                    let staged = group.pending_commit().expect("checked above");
                    let view = commit_view(group, &own, staged)?;
                    path = view.path_leaf.is_some();
                    match rules.commit(&view)? {
                        Verdict::Accept => {}
                        Verdict::Refuse { code } => return Ok(Processed::Refused { code }),
                        Verdict::Retry => return Err(MlsError::Retry),
                    }
                }
                if let Some(tag) = settle_pending_commit(group, provider, wire).map_err(MlsError::openmls)? {
                    return Ok(Processed::OwnCommitMerged { tag, path });
                }
                lost_own_commit = true;
            }
            let processed = match group.process_message(provider, message) {
                Ok(processed) => processed,
                Err(error) if is_secret_reuse(&error) => return Ok(Processed::Duplicate),
                Err(error) => {
                    *undecryptable = true;
                    return Err(MlsError::openmls(error));
                }
            };
            let sender = processed.sender().clone();
            match processed.into_content() {
                ProcessedMessageContent::ApplicationMessage(message) => {
                    let sender = member_leaf(group, &sender)?;
                    match rules.application(&sender)? {
                        Verdict::Accept => Ok(Processed::Application { sender, plaintext: message.into_bytes() }),
                        Verdict::Refuse { code } => Ok(Processed::Refused { code }),
                        Verdict::Retry => Err(MlsError::Retry),
                    }
                }
                ProcessedMessageContent::ProposalMessage(proposal) => {
                    if is_leave(&proposal) {
                        group.store_pending_proposal(provider.storage(), *proposal).map_err(MlsError::openmls)?;
                    }
                    let sender = member_index(&sender).map(|_| member_leaf(group, &sender)).transpose()?;
                    Ok(Processed::Proposal { sender })
                }
                ProcessedMessageContent::StagedCommitMessage(staged) => {
                    let view = commit_view(group, &sender, &staged)?;
                    let mut refusal = None;
                    let outcome = match rules.commit(&view)? {
                        Verdict::Retry => return Err(MlsError::Retry),
                        verdict => settle_staged_commit(group, provider, *staged, |_| match verdict {
                            Verdict::Refuse { code } => {
                                refusal = Some(code);
                                false
                            }
                            _ => true,
                        })
                        .map_err(MlsError::openmls)?,
                    };
                    Ok(match (outcome, refusal) {
                        (_, Some(code)) => Processed::Refused { code },
                        (CommitOutcome::SelfRemoved, _) => Processed::Commit { outcome: Settled::SelfRemoved, lost_own_commit },
                        _ => Processed::Commit { outcome: Settled::Merged, lost_own_commit },
                    })
                }
                ProcessedMessageContent::OwnPrivateMessage => {
                    let own = member_leaf(group, &Sender::Member(group.own_leaf_index()))?;
                    Ok(match content_type {
                        ContentType::Application => Processed::OwnMessage { sender: own, plaintext: sent_plaintext(provider, group.group_id(), wire) },
                        ContentType::Proposal => Processed::OwnProposal { sender: own },
                        ContentType::Commit => Processed::OwnCommitUnknown,
                    })
                }
                ProcessedMessageContent::ExternalJoinProposalMessage(_) | ProcessedMessageContent::OwnPendingCommit => {
                    Err(MlsError::NotPrivateMessage)
                }
            }
        }
    }

    pub fn join(&self, welcome: Vec<u8>, cursor: u64, rules: &dyn Rules) -> Result<Vec<u8>, MlsError> {
        let MlsMessageBodyIn::Welcome(welcome) = decode(&welcome)?.extract() else {
            return Err(MlsError::Decode);
        };
        let config = MlsGroupJoinConfig::builder()
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .use_ratchet_tree_extension(true)
            .sender_ratchet_configuration(SenderRatchetConfiguration::new(OUT_OF_ORDER_TOLERANCE, MAX_FORWARD_DISTANCE))
            .build();
        let mut view_error = None;
        let joined = join_welcome(&self.provider, &config, welcome, None, cursor, |staged| match welcome_view(staged) {
            Ok(view) => rules.welcome(&view).unwrap_or_else(|error| {
                view_error = Some(error);
                Verdict::Refuse { code: Refusal::MalformedView }
            }),
            Err(error) => {
                view_error = Some(error);
                Verdict::Refuse { code: Refusal::MalformedView }
            }
        });
        match joined {
            Ok(group) => Ok(group.group_id().to_vec()),
            Err(WelcomeRefusal::Retry) => Err(MlsError::Retry),
            Err(WelcomeRefusal::Rule(code)) => Err(view_error.unwrap_or(MlsError::Refused { code })),
            Err(WelcomeRefusal::OpenMls(WelcomeError::GroupAlreadyExists)) => Err(MlsError::GroupExists),
            Err(refusal) => Err(MlsError::openmls(refusal)),
        }
    }
}

fn is_secret_reuse(error: &ProcessMessageError<StorageError>) -> bool {
    matches!(
        error,
        ProcessMessageError::ValidationError(ValidationError::UnableToDecrypt(MessageDecryptionError::SecretTreeError(
            SecretTreeError::SecretReuseError
        )))
    )
}

fn decode(wire: &[u8]) -> Result<MlsMessageIn, MlsError> {
    MlsMessageIn::tls_deserialize_exact(wire).map_err(|_| MlsError::Decode)
}

fn encode(message: &MlsMessageOut) -> Result<Vec<u8>, MlsError> {
    message.tls_serialize_detached().map_err(MlsError::openmls)
}

fn group_extensions(extensions: &[GroupExtension]) -> Result<Extensions<GroupContext>, MlsError> {
    let kinds: Vec<ExtensionType> = extensions.iter().map(|e| ExtensionType::Unknown(e.kind)).collect();
    let mut all: Vec<Extension> = extensions
        .iter()
        .map(|e| Extension::Unknown(e.kind, UnknownExtension(e.data.clone())))
        .collect();
    if !kinds.is_empty() {
        all.push(Extension::RequiredCapabilities(RequiredCapabilitiesExtension::new(&kinds, &[], &[])));
    }
    Extensions::from_vec(all).map_err(MlsError::openmls)
}

fn view_extensions(extensions: &Extensions<GroupContext>) -> (Vec<GroupExtension>, Vec<u16>) {
    let own = extensions
        .iter()
        .filter_map(|extension| match extension {
            Extension::Unknown(kind, UnknownExtension(data)) => Some(GroupExtension { kind: *kind, data: data.clone() }),
            _ => None,
        })
        .collect();
    let required = extensions
        .required_capabilities()
        .map(|required| required.extension_types().iter().map(|kind| u16::from(*kind)).collect())
        .unwrap_or_default();
    (own, required)
}

fn removes_leaf(proposal: &Proposal, leaf: LeafNodeIndex) -> bool {
    matches!(proposal, Proposal::Remove(remove) if remove.removed() == leaf)
}

// The one standalone proposal clients send and commit; any other one left pending refuses every send in the epoch.
fn is_leave(queued: &QueuedProposal) -> bool {
    matches!(queued.sender(), Sender::Member(leaf) if removes_leaf(queued.proposal(), *leaf))
}

fn leaf_of(index: u32, credential: &Credential, key: &SignaturePublicKey) -> Result<Leaf, MlsError> {
    let credential = BasicCredential::try_from(credential.clone()).map_err(MlsError::openmls)?;
    Ok(Leaf { index, account: credential.identity().to_vec(), key: key.as_slice().to_vec() })
}

fn members_of(members: impl Iterator<Item = Member>) -> Result<Vec<Leaf>, MlsError> {
    members
        .map(|member| {
            let key = SignaturePublicKey::from(member.signature_key.clone());
            leaf_of(member.index.u32(), &member.credential, &key)
        })
        .collect()
}

fn member_index(sender: &Sender) -> Option<u32> {
    match sender {
        Sender::Member(index) => Some(index.u32()),
        _ => None,
    }
}

fn member_leaf(group: &MlsGroup, sender: &Sender) -> Result<Leaf, MlsError> {
    let index = member_index(sender).ok_or(MlsError::NotPrivateMessage)?;
    let member = group.member_at(LeafNodeIndex::new(index)).ok_or(MlsError::UnknownGroup)?;
    members_of(std::iter::once(member)).map(|mut leaves| leaves.remove(0))
}

fn proposal_kind(proposal: &Proposal) -> Result<ProposalKind, MlsError> {
    Ok(match proposal {
        Proposal::Add(add) => {
            let leaf = add.key_package().leaf_node();
            let leaf = leaf_of(u32::MAX, leaf.credential(), leaf.signature_key())?;
            ProposalKind::Add { account: leaf.account, key: leaf.key }
        }
        Proposal::Update(_) => ProposalKind::Update,
        Proposal::Remove(remove) => ProposalKind::Remove { leaf: remove.removed().u32() },
        Proposal::PreSharedKey(_) => ProposalKind::PreSharedKey,
        Proposal::ReInit(_) => ProposalKind::ReInit,
        Proposal::ExternalInit(_) => ProposalKind::ExternalInit,
        Proposal::GroupContextExtensions(_) => ProposalKind::GroupContextExtensions,
        other => ProposalKind::Other { kind: u16::from(other.proposal_type()) },
    })
}

fn commit_view(group: &MlsGroup, sender: &Sender, staged: &StagedCommit) -> Result<CommitView, MlsError> {
    let proposals = staged
        .queued_proposals()
        .map(|queued| {
            Ok(ProposalView {
                sender: member_index(queued.sender()),
                inline: queued.proposal_or_ref_type() == ProposalOrRefType::Proposal,
                kind: proposal_kind(queued.proposal())?,
            })
        })
        .collect::<Result<Vec<_>, MlsError>>()?;
    let committer = member_index(sender);
    let path_leaf = staged
        .update_path_leaf_node()
        .map(|leaf| leaf_of(committer.unwrap_or(u32::MAX), leaf.credential(), leaf.signature_key()))
        .transpose()?;
    let (extensions, required_extensions) = view_extensions(staged.group_context().extensions());
    Ok(CommitView {
        group_id: group.group_id().to_vec(),
        epoch: staged.group_context().epoch().as_u64(),
        committer,
        members: members_of(group.members())?,
        proposals,
        path_leaf,
        extensions,
        required_extensions,
        self_removed: staged.self_removed(),
    })
}

fn welcome_view(staged: &StagedWelcome) -> Result<WelcomeView, MlsError> {
    let signer = staged.welcome_sender().map_err(MlsError::openmls)?;
    let signer = leaf_of(staged.welcome_sender_index().u32(), signer.credential(), signer.signature_key())?;
    let members = members_of(staged.members())?;
    let own_index = staged.own_leaf_index().u32();
    let own = members.iter().find(|leaf| leaf.index == own_index).cloned().ok_or(MlsError::Refused { code: Refusal::OwnLeafMismatch })?;
    let (extensions, required_extensions) = view_extensions(staged.group_context().extensions());
    Ok(WelcomeView {
        group_id: staged.group_context().group_id().to_vec(),
        epoch: staged.group_context().epoch().as_u64(),
        signer,
        own,
        members,
        extensions,
        required_extensions,
    })
}
