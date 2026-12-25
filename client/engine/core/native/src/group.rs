use openmls::prelude::*;
use openmls_traits::types::HashType;
use openmls_traits::storage::StorageProvider as _;
use tls_codec::Serialize as _;

use crate::provider::Provider;
use crate::refusal::Refusal;
use crate::store::StorageError;

#[derive(Debug, PartialEq, Eq)]
pub enum CommitOutcome {
    Merged,
    SelfRemoved,
    Discarded,
}

/// Settles a commit OpenMLS staged once: `accept` runs on the staged result,
/// then the commit is merged or dropped. The commit is never decrypted again.
pub fn settle_staged_commit(
    group: &mut MlsGroup,
    provider: &Provider,
    staged: StagedCommit,
    accept: impl FnOnce(&StagedCommit) -> bool,
) -> Result<CommitOutcome, MergeCommitError<StorageError>> {
    if !accept(&staged) {
        return Ok(CommitOutcome::Discarded);
    }
    let self_removed = staged.self_removed();
    group.merge_staged_commit(provider, staged)?;
    if self_removed {
        group.delete(provider.storage()).map_err(MergeCommitError::StorageError)?;
        forget_group(provider, group.group_id());
        return Ok(CommitOutcome::SelfRemoved);
    }
    forget_sent(provider, group.group_id());
    Ok(CommitOutcome::Merged)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Verdict {
    Accept,
    Refuse { code: Refusal },
    Retry,
}

#[derive(Debug)]
pub enum WelcomeRefusal {
    Rule(Refusal),
    Retry,
    OpenMls(WelcomeError<StorageError>),
    Storage(StorageError),
}

/// Opens a Welcome in one transaction. A refused Welcome rolls the
/// transaction back, which restores the KeyPackage OpenMLS consumed, so the
/// KeyPackage private keys it addressed are deleted after the rollback.
pub fn join_welcome(
    provider: &Provider,
    config: &MlsGroupJoinConfig,
    welcome: Welcome,
    ratchet_tree: Option<RatchetTreeIn>,
    cursor: u64,
    accept: impl FnOnce(&StagedWelcome) -> Verdict,
) -> Result<MlsGroup, WelcomeRefusal> {
    let addressed: Vec<KeyPackageRef> =
        welcome.secrets().iter().map(|secret| secret.new_member()).collect();
    let joined = provider.transaction(|provider| {
        let staged = StagedWelcome::new_from_welcome(provider, config, welcome, ratchet_tree)
            .map_err(WelcomeRefusal::OpenMls)?;
        match accept(&staged) {
            Verdict::Accept => {}
            Verdict::Refuse { code } => return Err(WelcomeRefusal::Rule(code)),
            Verdict::Retry => return Err(WelcomeRefusal::Retry),
        }
        let group = staged.into_group(provider).map_err(WelcomeRefusal::OpenMls)?;
        begin_group(provider, group.group_id(), cursor);
        Ok(group)
    });
    if matches!(joined, Err(WelcomeRefusal::Rule(_) | WelcomeRefusal::OpenMls(_))) {
        for key_package in &addressed {
            provider
                .storage()
                .delete_key_package(key_package)
                .map_err(WelcomeRefusal::Storage)?;
        }
    }
    joined
}

fn record_key(provider: &Provider, kind: &[u8], bytes: &[u8]) -> Vec<u8> {
    let digest = provider
        .crypto()
        .hash(HashType::Sha2_256, bytes)
        .expect("sha256 is supported");
    [kind, digest.as_slice()].concat()
}

pub const EPOCH_TAG_LABEL: &[u8] = b"fresence/epoch-tag/v1";
pub const EPOCH_TAG_LEN: usize = 4;

pub fn epoch_tag(provider: &Provider, epoch: u64, authenticator: &[u8]) -> Vec<u8> {
    let input = [EPOCH_TAG_LABEL, &epoch.to_be_bytes(), authenticator].concat();
    let digest = provider.crypto().hash(HashType::Sha2_256, &input).expect("sha256 is supported");
    digest[..EPOCH_TAG_LEN].to_vec()
}

pub fn group_epoch_tag(provider: &Provider, group: &MlsGroup) -> Vec<u8> {
    epoch_tag(provider, group.epoch().as_u64(), group.epoch_authenticator().as_slice())
}

pub const AAD_VERSION: u8 = 1;

pub fn group_aad(provider: &Provider, group: &MlsGroup) -> Vec<u8> {
    [&[AAD_VERSION][..], &group_epoch_tag(provider, group)].concat()
}

pub enum TagCheck {
    Matches,
    Diverged,
    Refused(Refusal),
}

/// Names why a message did not decrypt; a message that decrypts is not
/// checked, its sender already proved the epoch secrets.
pub fn check_epoch_tag(provider: &Provider, group: &MlsGroup, aad: &[u8]) -> TagCheck {
    if aad.is_empty() {
        TagCheck::Refused(Refusal::EpochTagMissing)
    } else if aad.len() != 1 + EPOCH_TAG_LEN || aad[0] != AAD_VERSION {
        TagCheck::Refused(Refusal::EpochTagMalformed)
    } else if aad == group_aad(provider, group) {
        TagCheck::Matches
    } else {
        TagCheck::Diverged
    }
}

/// Keeps the plaintext of a sent application message under the hash of its
/// wire bytes: OpenMLS cannot decrypt the device's own messages later.
pub fn send_message(
    group: &mut MlsGroup,
    provider: &Provider,
    signer: &impl openmls_traits::signatures::Signer,
    plaintext: &[u8],
) -> Result<Vec<u8>, CreateMessageError> {
    provider.transaction(|provider| {
        group.set_aad(group_aad(provider, group));
        let wire = group
            .create_message(provider, signer, plaintext)?
            .tls_serialize_detached()
            .expect("an MlsMessageOut serializes");
        provider.put_app(&sent_key(provider, group.group_id(), &wire), plaintext);
        let sends = epoch_sends(provider, group.group_id()) + 1;
        provider.put_app(&sends_key(group.group_id()), &sends.to_be_bytes());
        Ok(wire)
    })
}

/// Application messages this device made in the current epoch, delivered or not.
pub fn epoch_sends(provider: &Provider, group_id: &GroupId) -> u64 {
    provider.app(&sends_key(group_id)).and_then(|bytes| Some(u64::from_be_bytes(bytes.try_into().ok()?))).unwrap_or(0)
}

fn sends_key(group_id: &GroupId) -> Vec<u8> {
    [b"sends/".as_slice(), group_id.as_slice()].concat()
}

pub fn sent_plaintext(provider: &Provider, group_id: &GroupId, wire: &[u8]) -> Option<Vec<u8>> {
    let key = sent_key(provider, group_id, wire);
    let plaintext = provider.app(&key);
    provider.delete_app(&key);
    plaintext
}

pub fn holds_sent(provider: &Provider, group_id: &GroupId, wire: &[u8]) -> bool {
    provider.app(&sent_key(provider, group_id, wire)).is_some()
}

pub fn discard_sent(provider: &Provider, group_id: &GroupId, wire: &[u8]) {
    provider.delete_app(&sent_key(provider, group_id, wire));
}

const SENT_PREFIX: &[u8] = b"sent/";
const SENT_DIGEST_LEN: usize = 32;

fn sent_key(provider: &Provider, group_id: &GroupId, wire: &[u8]) -> Vec<u8> {
    record_key(provider, &[SENT_PREFIX, group_id.as_slice()].concat(), wire)
}

fn forget_sent(provider: &Provider, group_id: &GroupId) {
    provider.delete_app(&sends_key(group_id));
    let prefix = [SENT_PREFIX, group_id.as_slice()].concat();
    for key in provider.app_keys(&prefix) {
        if key.len() == prefix.len() + SENT_DIGEST_LEN {
            provider.delete_app(&key);
        }
    }
}

pub(crate) fn pending_commit_key(group_id: &GroupId) -> Vec<u8> {
    [b"pending/".as_slice(), group_id.as_slice()].concat()
}

pub(crate) fn commit_tag_key(group_id: &GroupId) -> Vec<u8> {
    [b"commit-tag/".as_slice(), group_id.as_slice()].concat()
}

pub(crate) fn cursor_key(group_id: &GroupId) -> Vec<u8> {
    [b"cursor/".as_slice(), group_id.as_slice()].concat()
}

pub(crate) fn broken_key(group_id: &GroupId) -> Vec<u8> {
    [b"broken/".as_slice(), group_id.as_slice()].concat()
}

/// Stores the wire bytes of a commit OpenMLS keeps pending and the caller's
/// tag for it, in the transaction that created it.
pub fn keep_pending_commit(provider: &Provider, group_id: &GroupId, wire: &[u8], tag: &[u8]) {
    provider.put_app(&pending_commit_key(group_id), wire);
    provider.put_app(&commit_tag_key(group_id), tag);
}

/// A group exists in MLS exactly when it has a cursor: both are written by
/// the transaction that creates or joins it.
pub fn begin_group(provider: &Provider, group_id: &GroupId, cursor: u64) {
    provider.delete_app(&broken_key(group_id));
    advance_cursor(provider, group_id, cursor);
}

pub fn advance_cursor(provider: &Provider, group_id: &GroupId, seq: u64) {
    provider.put_app(&cursor_key(group_id), &seq.to_be_bytes());
}

/// Removes every app record that belongs to a group MLS no longer holds.
pub fn forget_group(provider: &Provider, group_id: &GroupId) {
    provider.delete_app(&cursor_key(group_id));
    provider.delete_app(&pending_commit_key(group_id));
    provider.delete_app(&commit_tag_key(group_id));
    forget_sent(provider, group_id);
}

pub fn cursor_of(provider: &Provider, group_id: &GroupId) -> Option<u64> {
    provider.app(&cursor_key(group_id)).and_then(|bytes| Some(u64::from_be_bytes(bytes.try_into().ok()?)))
}

pub fn broken_of(provider: &Provider, group_id: &GroupId) -> Option<Refusal> {
    provider.app(&broken_key(group_id)).map(|bytes| {
        std::str::from_utf8(&bytes).ok().and_then(Refusal::from_name).unwrap_or(Refusal::StateUnreadable)
    })
}

/// Whether the commit kept at `commit` is byte-equal to the log entry.
pub fn is_pending_commit(provider: &Provider, group_id: &GroupId, log_commit: &[u8]) -> bool {
    provider.app(&pending_commit_key(group_id)).is_some_and(|wire| wire == log_commit)
}

/// Called when log processing reaches the commit of the group's epoch:
/// merges the pending commit only when the log holds it byte for byte,
/// otherwise clears it so the caller processes the other commit. Returns
/// the tag stored with the commit when it was merged.
pub fn settle_pending_commit(
    group: &mut MlsGroup,
    provider: &Provider,
    log_commit: &[u8],
) -> Result<Option<Vec<u8>>, MergePendingCommitError<StorageError>> {
    let key = pending_commit_key(group.group_id());
    let tag_key = commit_tag_key(group.group_id());
    let ours = provider.app(&key).is_some_and(|wire| wire == log_commit);
    let tag = provider.app(&tag_key).unwrap_or_default();
    provider.delete_app(&key);
    provider.delete_app(&tag_key);
    if ours && group.pending_commit().is_some() {
        group.merge_pending_commit(provider)?;
        forget_sent(provider, group.group_id());
        return Ok(Some(tag));
    }
    group
        .clear_pending_commit(provider.storage())
        .map_err(|e| MergePendingCommitError::MergeCommitError(MergeCommitError::StorageError(e)))?;
    Ok(None)
}
