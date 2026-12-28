mod common;

use std::cell::RefCell;
use std::sync::Arc;

use common::join_request_mac;
use fresence_mls::device::*;
use fresence_mls::group::Verdict;
use fresence_mls::refusal::Refusal;
use fresence_mls::openmls::prelude::*;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer as _;
use openmls_traits::storage::StorageProvider as _;
use fresence_mls::openmls::schedule::PreSharedKeyId;
use tls_codec::{Deserialize as _, Serialize as _};

const ROOM_KIND: u16 = 0xF000;

struct TestKey(SignatureKeyPair);

impl DeviceKey for TestKey {
    fn public_key(&self) -> Result<Vec<u8>, MlsError> {
        Ok(self.0.public().to_vec())
    }

    fn sign(&self, payload: Vec<u8>) -> Result<Option<Vec<u8>>, MlsError> {
        Ok(self.0.sign(&payload).ok())
    }
}

struct Peer {
    account: Vec<u8>,
    key: Arc<TestKey>,
    device: Device,
    stored: Vec<Record>,
}

impl Peer {
    fn new(account: &str) -> Self {
        let account = [account.as_bytes(), &[0u8; 32]].concat()[..32].to_vec();
        let key = Arc::new(TestKey(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
        let device = Device::open(account.clone(), key.clone(), vec![ROOM_KIND], vec![]).unwrap();
        Self { account, key, device, stored: vec![] }
    }

    fn device_key(&self) -> Vec<u8> {
        self.key.0.public().to_vec()
    }

    fn persist(&mut self) {
        let changes = self.device.take_changes();
        self.apply(changes);
    }

    fn store_everything(&mut self) {
        self.device.take_changes();
        self.stored = self.device.provider().records().into_iter().map(|(key, value)| Record { key, value }).collect();
    }

    fn apply(&mut self, changes: Changes) {
        self.stored.retain(|record| {
            !changes.deleted.contains(&record.key) && !changes.put.iter().any(|put| put.key == record.key)
        });
        self.stored.extend(changes.put);
    }

    fn restart(&mut self) {
        self.persist();
        self.restart_from_stored();
    }

    fn restart_from_stored(&mut self) {
        self.device = Device::open(self.account.clone(), self.key.clone(), vec![ROOM_KIND], self.stored.clone()).unwrap();
    }

    fn group(&self, group_id: &[u8]) -> MlsGroup {
        MlsGroup::load(self.device.provider().storage(), &GroupId::from_slice(group_id)).unwrap().unwrap()
    }
}

struct Expect {
    signer_account: Vec<u8>,
}

impl Rules for Expect {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError> {
        let refused = commit.proposals.iter().any(|proposal| {
            matches!(
                proposal.kind,
                ProposalKind::Update | ProposalKind::PreSharedKey | ProposalKind::ReInit | ProposalKind::ExternalInit
            )
        });
        if refused {
            Ok(Verdict::Refuse { code: Refusal::PolicyMismatch })
        } else {
            Ok(Verdict::Accept)
        }
    }

    fn welcome(&self, welcome: &WelcomeView) -> Result<Verdict, MlsError> {
        if welcome.signer.account == self.signer_account {
            Ok(Verdict::Accept)
        } else {
            Ok(Verdict::Refuse { code: Refusal::WelcomeSignerMismatch })
        }
    }
}

struct Unanswered;

impl Rules for Unanswered {
    fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Retry)
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Retry)
    }

    fn application(&self, _: &Leaf) -> Result<Verdict, MlsError> {
        Ok(Verdict::Retry)
    }
}

fn anyone() -> Expect {
    Expect { signer_account: vec![] }
}

fn rules_of(peer: &Peer) -> Expect {
    Expect { signer_account: peer.account.clone() }
}

fn room() -> Vec<GroupExtension> {
    vec![GroupExtension { kind: ROOM_KIND, data: b"room".to_vec() }]
}

fn group_of(owner: &Peer, others: &[&Peer]) -> Vec<u8> {
    let group_id = vec![7u8; 32];
    owner.device.create_group(group_id.clone(), room()).unwrap();
    let add = others.iter().map(|peer| peer.device.key_packages(1).unwrap().key_packages.remove(0)).collect();
    let commit = owner.device.commit(group_id.clone(), CommitIntent { add, ..Default::default() }, vec![]).unwrap();
    assert_eq!(owner.device.process(group_id.clone(), 1, commit.commit, &anyone()).unwrap(), Processed::OwnCommitMerged { tag: vec![], path: false });
    for peer in others {
        peer.device.join(commit.welcome.clone().unwrap(), 0, &rules_of(owner)).unwrap();
    }
    group_id
}

fn path_update() -> CommitIntent {
    CommitIntent { update_path: true, ..Default::default() }
}

struct JoinRequest {
    group_id: Vec<u8>,
    invite_id: [u8; 16],
    request_id: [u8; 16],
    joiner_account_id: Vec<u8>,
    joiner_device_key: Vec<u8>,
    mac: Vec<u8>,
}

#[test]
fn join_request_is_answered_by_an_add_and_the_welcome_is_accepted_from_the_inviter_account() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = vec![1u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    let secret = [9u8; 32];
    let invite_id = [3u8; 16];

    let request = JoinRequest {
        group_id: group_id.clone(),
        invite_id,
        request_id: [4u8; 16],
        joiner_account_id: bob.account.clone(),
        joiner_device_key: bob.device_key(),
        mac: vec![],
    };
    let request = JoinRequest {
        mac: join_request_mac(
            &secret,
            &request.group_id,
            &request.invite_id,
            &request.request_id,
            &request.joiner_account_id,
            &request.joiner_device_key,
        ),
        ..request
    };
    let claimed = bob.device.key_packages(2).unwrap().key_packages;

    let expected_mac = join_request_mac(
        &secret,
        &request.group_id,
        &invite_id,
        &request.request_id,
        &request.joiner_account_id,
        &request.joiner_device_key,
    );
    assert_eq!(request.mac, expected_mac);
    let leaf = alice.device.key_package_leaf(claimed[0].clone()).unwrap();
    assert_eq!((leaf.account, leaf.key), (request.joiner_account_id.clone(), request.joiner_device_key.clone()));
    let commit = alice
        .device
        .commit(group_id.clone(), CommitIntent { add: vec![claimed[0].clone()], ..Default::default() }, vec![])
        .unwrap();
    assert_eq!(
        alice.device.process(group_id.clone(), 1, commit.commit.clone(), &anyone()).unwrap(),
        Processed::OwnCommitMerged { tag: vec![], path: false }
    );

    let joined = bob.device.join(commit.welcome.unwrap(), 0, &rules_of(&alice)).unwrap();
    assert_eq!(joined, group_id);
    let members: Vec<Vec<u8>> = bob.device.members(group_id.clone()).unwrap().into_iter().map(|leaf| leaf.account).collect();
    assert_eq!(members, vec![alice.account.clone(), bob.account.clone()]);

    let hello = bob.device.send(group_id.clone(), b"hello".to_vec(), None).unwrap().wire;
    match alice.device.process(group_id.clone(), 1, hello.clone(), &anyone()).unwrap() {
        Processed::Application { sender, plaintext } => {
            assert_eq!(plaintext, b"hello");
            assert_eq!(sender.account, bob.account);
        }
        other => panic!("{other:?}"),
    }
    assert_eq!(
        bob.device.process(group_id.clone(), 1, hello, &anyone()).unwrap(),
        Processed::OwnMessage { sender: own_leaf(&bob, &group_id), plaintext: Some(b"hello".to_vec()) }
    );
}

#[test]
fn welcome_signed_by_another_account_is_refused_and_its_key_package_deleted() {
    let (alice, bob, mallory) = (Peer::new("alice"), Peer::new("bob"), Peer::new("mallory"));
    let group_id = vec![2u8; 32];
    mallory.device.create_group(group_id.clone(), room()).unwrap();
    let key_package = bob.device.key_packages(1).unwrap().key_packages.remove(0);
    let commit = mallory
        .device
        .commit(group_id.clone(), CommitIntent { add: vec![key_package.clone()], ..Default::default() }, vec![])
        .unwrap();

    let refused = bob.device.join(commit.welcome.clone().unwrap(), 0, &rules_of(&alice));
    assert_eq!(refused, Err(MlsError::Refused { code: Refusal::WelcomeSignerMismatch }));
    assert_eq!(bob.device.members(group_id.clone()), Err(MlsError::UnknownGroup));
    let reference = match MlsMessageIn::tls_deserialize_exact(&key_package).unwrap().extract() {
        MlsMessageBodyIn::KeyPackage(kp) => {
            kp.validate(bob.device.provider().crypto(), ProtocolVersion::Mls10)
                .unwrap()
                .hash_ref(bob.device.provider().crypto())
                .unwrap()
        }
        _ => unreachable!(),
    };
    let stored: Option<KeyPackageBundle> = bob.device.provider().storage().key_package(&reference).unwrap();
    assert!(stored.is_none());
    assert!(bob.device.join(commit.welcome.unwrap(), 0, &rules_of(&mallory)).is_err());
}

#[test]
fn welcome_with_the_chain_unanswered_stores_nothing_and_keeps_the_key_package() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = vec![5u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    let key_package = bob.device.key_packages(1).unwrap().key_packages.remove(0);
    bob.persist();
    let commit = alice
        .device
        .commit(group_id.clone(), CommitIntent { add: vec![key_package], ..Default::default() }, vec![])
        .unwrap();
    let welcome = commit.welcome.unwrap();

    assert_eq!(bob.device.join(welcome.clone(), 0, &Unanswered), Err(MlsError::Retry));
    assert_eq!(bob.device.take_changes(), Changes::default());
    assert_eq!(bob.device.join(welcome, 0, &rules_of(&alice)).unwrap(), group_id);
}

#[test]
fn welcome_for_a_held_group_is_refused_and_the_state_kept() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = vec![6u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    let key_packages = bob.device.key_packages(2).unwrap().key_packages;
    let add = |key_package: &Vec<u8>| CommitIntent { add: vec![key_package.clone()], ..Default::default() };
    let dropped = alice.device.commit(group_id.clone(), add(&key_packages[0]), vec![]).unwrap();
    alice.device.clear_pending_commit(group_id.clone()).unwrap();
    let kept = alice.device.commit(group_id.clone(), add(&key_packages[1]), vec![]).unwrap();
    alice.device.process(group_id.clone(), 1, kept.commit, &anyone()).unwrap();
    bob.device.join(kept.welcome.unwrap(), 0, &rules_of(&alice)).unwrap();

    assert_eq!(bob.device.join(dropped.welcome.unwrap(), 0, &rules_of(&alice)), Err(MlsError::GroupExists));
    assert_eq!(bob.device.epoch(group_id.clone()).unwrap(), 1);
    let message = alice.device.send(group_id.clone(), b"still here".to_vec(), None).unwrap().wire;
    assert!(matches!(bob.device.process(group_id, 1, message, &anyone()).unwrap(), Processed::Application { .. }));
}

struct Refusing;

impl Rules for Refusing {
    fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Refuse { code: Refusal::InvariantBroken })
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Refuse { code: Refusal::InvariantBroken })
    }
}

#[test]
fn a_commit_its_readers_would_not_accept_stages_nothing_and_can_be_built_again() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = vec![8u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    let key_package = bob.device.key_packages(1).unwrap().key_packages.remove(0);
    let add = || CommitIntent { add: vec![key_package.clone()], update_path: true, ..Default::default() };
    alice.device.take_changes();

    let refused = alice.device.commit_under(group_id.clone(), add(), vec![1], Some(&Refusing));
    assert_eq!(refused, Err(MlsError::Refused { code: Refusal::InvariantBroken }));
    assert_eq!(alice.device.commit_under(group_id.clone(), add(), vec![1], Some(&Unanswered)), Err(MlsError::Retry));
    assert!(alice.group(&group_id).pending_commit().is_none());

    let commit = alice.device.commit_under(group_id.clone(), add(), vec![1], Some(&anyone())).unwrap();
    assert_eq!(
        alice.device.process(group_id.clone(), 1, commit.commit, &anyone()).unwrap(),
        Processed::OwnCommitMerged { tag: vec![1], path: true }
    );
    bob.device.join(commit.welcome.unwrap(), 0, &rules_of(&alice)).unwrap();
}

#[test]
fn two_commits_for_one_epoch_the_loser_clears_its_pending_commit_and_takes_the_winner() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let ours = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
    let theirs = bob.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
    assert_ne!(ours.commit, theirs.commit);

    assert_eq!(bob.device.process(group_id.clone(), 1, theirs.commit.clone(), &anyone()).unwrap(), Processed::OwnCommitMerged { tag: vec![], path: true });
    assert_eq!(
        alice.device.process(group_id.clone(), 1, theirs.commit, &anyone()).unwrap(),
        Processed::Commit { outcome: Settled::Merged, lost_own_commit: true }
    );
    assert!(alice.group(&group_id).pending_commit().is_none());
    assert_eq!(alice.device.epoch(group_id.clone()).unwrap(), 2);
    assert_eq!(
        alice.group(&group_id).epoch_authenticator().as_slice(),
        bob.group(&group_id).epoch_authenticator().as_slice()
    );

    let redone = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
    assert_eq!(alice.device.process(group_id.clone(), 1, redone.commit.clone(), &anyone()).unwrap(), Processed::OwnCommitMerged { tag: vec![], path: true });
    assert_eq!(
        bob.device.process(group_id.clone(), 1, redone.commit, &anyone()).unwrap(),
        Processed::Commit { outcome: Settled::Merged, lost_own_commit: false }
    );
    let message = alice.device.send(group_id.clone(), b"after".to_vec(), None).unwrap().wire;
    assert!(matches!(
        bob.device.process(group_id, 1, message, &anyone()).unwrap(),
        Processed::Application { plaintext, .. } if plaintext == b"after"
    ));
}

fn commit_with(peer: &Peer, group_id: &[u8], proposal: Proposal) -> Option<Vec<u8>> {
    let mut group = peer.group(group_id);
    let provider = peer.device.provider();
    group.set_aad(fresence_mls::group::group_aad(provider, &group));
    let bundle = group
        .commit_builder()
        .add_proposal(proposal)
        .load_psks(provider.storage())
        .ok()?
        .build(provider.rand(), provider.crypto(), &peer.key.0, |_| true)
        .ok()?
        .stage_commit(provider)
        .ok()?;
    Some(bundle.commit().tls_serialize_detached().unwrap())
}

fn assert_refused_by_the_rule(kind: ProposalKind, proposal: impl Fn(&Peer, &Peer) -> Proposal) {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let commit = commit_with(&alice, &group_id, proposal(&alice, &bob)).expect("OpenMLS builds the commit");
    let rules = Recording::default();
    let outcome = bob.device.process(group_id.clone(), 1, commit, &rules).unwrap();
    assert_eq!(outcome, Processed::Refused { code: Refusal::PolicyMismatch });
    assert_eq!(rules.seen.borrow().as_slice(), &[kind]);
    assert_eq!(bob.device.epoch(group_id).unwrap(), 1);
}

#[derive(Default)]
struct Recording {
    seen: RefCell<Vec<ProposalKind>>,
}

impl Rules for Recording {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError> {
        self.seen.borrow_mut().extend(commit.proposals.iter().map(|proposal| proposal.kind.clone()));
        anyone().commit(commit)
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Refuse { code: Refusal::PolicyMismatch })
    }
}

#[test]
fn psk_proposal_is_refused_by_the_rule_hook() {
    let psk_id = PreSharedKeyId::external(b"fresence-test-psk".to_vec(), vec![1u8; 32]);
    assert_refused_by_the_rule(ProposalKind::PreSharedKey, |alice, bob| {
        psk_id.store(alice.device.provider(), &[5u8; 32]).unwrap();
        psk_id.store(bob.device.provider(), &[5u8; 32]).unwrap();
        Proposal::PreSharedKey(Box::new(PreSharedKeyProposal::new(psk_id.clone())))
    });
}

#[test]
fn reinit_proposal_never_reaches_a_merged_commit() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let ciphersuite = u16::from(CIPHERSUITE).to_be_bytes();
    let encoded = [&[4u8][..], b"next", &[0, 1], &ciphersuite, &[0]].concat();
    let proposal = Proposal::ReInit(Box::new(ReInitProposal::tls_deserialize_exact(encoded).unwrap()));
    let commit = commit_with(&alice, &group_id, proposal).expect("OpenMLS builds the commit");
    let rules = Recording::default();
    bob.device.process(group_id, 1, commit, &rules).unwrap();
    assert!(!rules.seen.borrow().contains(&ProposalKind::ReInit));
    assert!(anyone().commit(&CommitView {
        proposals: vec![ProposalView { sender: Some(0), inline: true, kind: ProposalKind::ReInit }],
        ..empty_view()
    }) == Ok(Verdict::Refuse { code: Refusal::PolicyMismatch }));
}

fn three_in_a_room() -> (Peer, Peer, Peer, Vec<u8>) {
    let (alice, bob, carol) = (Peer::new("alice"), Peer::new("bob"), Peer::new("carol"));
    let group_id = group_of(&alice, &[&bob, &carol]);
    (alice, bob, carol, group_id)
}

#[test]
fn update_proposal_by_reference_in_a_commit_is_unprocessable_and_the_state_kept() {
    let (alice, mut bob, carol, group_id) = three_in_a_room();
    let mut group = carol.group(&group_id);
    let provider = carol.device.provider();
    group.set_aad(fresence_mls::group::group_aad(provider, &group));
    let (proposal, _) = group.propose_self_update(provider, &carol.key.0, LeafNodeParameters::default()).unwrap();
    let wire = proposal.tls_serialize_detached().unwrap();
    assert!(matches!(read(&bob, &group_id, &wire), Processed::Proposal { .. }));
    bob.persist();
    let commit = {
        let mut group = alice.group(&group_id);
        let provider = alice.device.provider();
        let message = MlsMessageIn::tls_deserialize_exact(&wire).unwrap().try_into_protocol_message().unwrap();
        let ProcessedMessageContent::ProposalMessage(queued) = group.process_message(provider, message).unwrap().into_content()
        else {
            panic!("not a proposal");
        };
        group.store_pending_proposal(provider.storage(), *queued).unwrap();
        group.set_aad(fresence_mls::group::group_aad(provider, &group));
        let bundle = group
            .commit_builder()
            .consume_proposal_store(true)
            .load_psks(provider.storage())
            .unwrap()
            .build(provider.rand(), provider.crypto(), &alice.key.0, |_| true)
            .unwrap()
            .stage_commit(provider)
            .unwrap();
        bundle.commit().tls_serialize_detached().unwrap()
    };
    let members = bob.device.members(group_id.clone()).unwrap();
    assert!(matches!(bob.device.process(group_id.clone(), 3, commit, &anyone()), Err(MlsError::CommitUnprocessable(_))));
    assert_eq!(bob.device.take_changes(), Changes::default());
    assert_eq!(bob.device.epoch(group_id.clone()).unwrap(), 1);
    assert_eq!(bob.device.members(group_id).unwrap(), members);
}

#[test]
fn a_proposal_nobody_commits_leaves_the_room_writable() {
    let proposals: [fn(&mut MlsGroup, &Peer) -> MlsMessageOut; 2] = [
        |group, proposer| {
            let provider = proposer.device.provider();
            group.propose_self_update(provider, &proposer.key.0, LeafNodeParameters::default()).unwrap().0
        },
        |group, proposer| {
            let provider = proposer.device.provider();
            group.propose_remove_member(provider, &proposer.key.0, LeafNodeIndex::new(1)).unwrap().0
        },
    ];
    for propose in proposals {
        let (alice, _bob, carol, group_id) = three_in_a_room();
        let mut group = carol.group(&group_id);
        group.set_aad(fresence_mls::group::group_aad(carol.device.provider(), &group));
        let wire = propose(&mut group, &carol).tls_serialize_detached().unwrap();

        assert!(matches!(read(&alice, &group_id, &wire), Processed::Proposal { .. }));

        alice.device.send(group_id.clone(), b"still here".to_vec(), None).unwrap();
        assert_eq!(alice.device.pending_proposals(group_id).unwrap(), vec![]);
    }
}

fn empty_view() -> CommitView {
    CommitView {
        group_id: vec![],
        epoch: 0,
        committer: None,
        members: vec![],
        proposals: vec![],
        path_leaf: None,
        extensions: vec![],
        required_extensions: vec![],
        self_removed: false,
    }
}

#[test]
fn external_init_in_a_member_commit_is_refused_before_the_rule_hook() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();
    let proposal = Proposal::ExternalInit(Box::new(ExternalInitProposal::from(vec![1u8; 32])));
    let commit = commit_with(&alice, &group_id, proposal).expect("OpenMLS builds the commit");
    let rules = Recording::default();
    assert!(matches!(bob.device.process(group_id.clone(), 1, commit, &rules), Err(MlsError::CommitUnprocessable(_))));
    assert!(rules.seen.borrow().is_empty());
    assert_eq!(bob.device.take_changes(), Changes::default());
    assert_eq!(bob.device.epoch(group_id).unwrap(), 1);
}

#[test]
fn unanswered_chain_rolls_the_commit_back_and_it_is_staged_again() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(bob.device.process(group_id.clone(), 1, commit.clone(), &Unanswered), Err(MlsError::Retry));
    assert_eq!(bob.device.take_changes(), Changes::default());
    assert_eq!(
        bob.device.process(group_id, 1, commit, &anyone()).unwrap(),
        Processed::Commit { outcome: Settled::Merged, lost_own_commit: false }
    );
}

#[test]
fn unanswered_sender_rolls_the_message_back_and_its_key_stays_unspent() {
    let (mut alice, mut bob, group_id) = three_peers();
    let (hello, _) = send_text(&mut bob, &group_id, "hello");
    alice.persist();
    assert_eq!(alice.device.process(group_id.clone(), 1, hello.clone(), &Unanswered), Err(MlsError::Retry));
    assert_eq!(alice.device.take_changes(), Changes::default());
    assert!(matches!(
        alice.device.process(group_id, 1, hello, &anyone()).unwrap(),
        Processed::Application { plaintext, .. } if plaintext == b"hello".to_vec()
    ));
}

#[test]
fn a_sent_message_names_the_epoch_it_was_encrypted_in() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let epoch = alice.device.epoch(group_id.clone()).unwrap();
    let sent = alice.device.send(group_id.clone(), b"x".to_vec(), None).unwrap();
    assert_eq!(sent.epoch, epoch);
    let leave = alice.device.propose_leave(group_id).unwrap();
    assert_eq!(leave.epoch, epoch);
}

#[test]
fn a_skipped_entry_moves_the_cursor_and_keeps_the_group() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let epoch = alice.device.epoch(group_id.clone()).unwrap();
    assert_eq!(alice.device.cursor(group_id.clone()), Some(1));
    alice.device.skip(group_id.clone(), 5).unwrap();
    assert_eq!(alice.device.cursor(group_id.clone()), Some(5));
    assert_eq!(alice.device.epoch(group_id).unwrap(), epoch);
}

#[test]
fn skipping_an_unknown_group_is_refused() {
    let alice = Peer::new("alice");
    assert!(alice.device.skip(vec![9u8; 32], 2).is_err());
}

#[test]
fn records_handed_out_restore_the_device_after_a_restart() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    let sent = bob.device.send(group_id.clone(), b"kept".to_vec(), None).unwrap();
    bob.apply(sent.changes);
    let sent = sent.wire;
    bob.restart();
    assert!(bob.stored.iter().all(|record| record.key.starts_with(b"mls/") || record.key.starts_with(b"app/")));
    assert_eq!(
        bob.device.process(group_id.clone(), 1, sent, &anyone()).unwrap(),
        Processed::OwnMessage { sender: own_leaf(&bob, &group_id), plaintext: Some(b"kept".to_vec()) }
    );
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    alice.device.process(group_id.clone(), 1, commit.clone(), &anyone()).unwrap();
    bob.persist();
    bob.restart();
    assert_eq!(
        bob.device.process(group_id.clone(), 1, commit, &anyone()).unwrap(),
        Processed::Commit { outcome: Settled::Merged, lost_own_commit: false }
    );
    let message = alice.device.send(group_id.clone(), b"after restart".to_vec(), None).unwrap().wire;
    assert!(matches!(
        bob.device.process(group_id, 1, message, &anyone()).unwrap(),
        Processed::Application { plaintext, .. } if plaintext == b"after restart"
    ));
}

#[test]
fn a_removed_record_is_handed_out_as_deleted() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();
    bob.device.delete_group(group_id.clone(), None).unwrap();
    let changes = bob.device.take_changes();
    assert!(!changes.deleted.is_empty());
    assert_eq!(bob.device.take_changes(), Changes::default());
}

fn send_text(peer: &mut Peer, group_id: &[u8], text: &str) -> (Vec<u8>, Changes) {
    let sent = peer.device.send(group_id.to_vec(), text.as_bytes().to_vec(), None).unwrap();
    (sent.wire, sent.changes)
}

fn read(peer: &Peer, group_id: &[u8], wire: &[u8]) -> Processed {
    peer.device.process(group_id.to_vec(), 1, wire.to_vec(), &anyone()).unwrap()
}

fn text_of(processed: Processed) -> Vec<u8> {
    match processed {
        Processed::Application { plaintext, .. } => plaintext,
        other => panic!("{other:?}"),
    }
}

#[test]
fn a_write_lost_before_the_send_reuses_no_generation() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();

    let (_never_sent, _lost_changes) = send_text(&mut bob, &group_id, "a");
    bob.restart_from_stored();
    let (second, changes) = send_text(&mut bob, &group_id, "b");
    bob.apply(changes);

    assert_eq!(text_of(read(&alice, &group_id, &second)), b"b");
}

#[test]
fn the_wrong_order_send_then_lose_the_write_reuses_a_generation() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();

    let (sent, _lost_changes) = send_text(&mut bob, &group_id, "a");
    assert_eq!(text_of(read(&alice, &group_id, &sent)), b"a");
    bob.restart_from_stored();
    let (reused, _) = send_text(&mut bob, &group_id, "b");

    assert_eq!(read(&alice, &group_id, &reused), Processed::Duplicate);
}

#[test]
fn the_right_order_write_then_send_survives_a_crash_between_them() {
    let (alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    bob.persist();

    let (first, changes) = send_text(&mut bob, &group_id, "a");
    bob.apply(changes);
    bob.restart_from_stored();
    let (second, changes) = send_text(&mut bob, &group_id, "b");
    bob.apply(changes);

    assert_eq!(text_of(read(&alice, &group_id, &first)), b"a");
    assert_eq!(text_of(read(&alice, &group_id, &second)), b"b");
}

#[test]
fn every_call_that_yields_bytes_returns_its_changes() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    alice.device.take_changes();

    let key_packages = alice.device.key_packages(1).unwrap();
    assert!(!key_packages.changes.put.is_empty());
    let sent = alice.device.send(group_id.clone(), b"x".to_vec(), None).unwrap();
    assert!(!sent.changes.put.is_empty());
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
    assert!(!commit.changes.put.is_empty());
    assert_eq!(alice.device.take_changes(), Changes::default());
}

#[test]
fn a_failing_transaction_leaves_the_state_and_the_changes_untouched() {
    use fresence_mls::provider::Provider;
    let peer = Peer::new("alice");
    let provider = peer.device.provider();
    peer.device.take_changes();
    provider.put_app(b"kept", b"1");
    provider.take_changes();
    let saved = provider.snapshot();

    let failed: Result<(), ()> = provider.transaction(|provider: &Provider| {
        provider.put_app(b"new", b"2");
        provider.delete_app(b"kept");
        peer.device.create_group(vec![9u8; 32], room()).unwrap();
        Err(())
    });

    assert!(failed.is_err());
    assert_eq!(provider.snapshot(), saved);
    assert_eq!(provider.take_changes(), Default::default());
}

#[test]
fn a_failing_inner_transaction_undoes_only_its_own_writes() {
    let peer = Peer::new("alice");
    let provider = peer.device.provider();
    provider.transaction(|provider| -> Result<(), ()> {
        provider.put_app(b"outer", b"1");
        let inner: Result<(), ()> = provider.transaction(|provider| {
            provider.put_app(b"inner", b"2");
            Err(())
        });
        assert!(inner.is_err());
        Ok(())
    })
    .unwrap();

    assert_eq!(provider.app(b"outer"), Some(b"1".to_vec()));
    assert_eq!(provider.app(b"inner"), None);
}

struct Seeded(u64);

impl Seeded {
    fn next(&mut self, below: u64) -> u64 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        self.0 % below
    }
}

fn mirrors(peer: &Peer) {
    let kept: std::collections::HashMap<Vec<u8>, Vec<u8>> =
        peer.stored.iter().map(|record| (record.key.clone(), record.value.clone())).collect();
    let now = peer.device.provider().records();
    let name = |k: &Vec<u8>| String::from_utf8_lossy(&k[..k.len().min(40)]).to_string();
    let only_kept: Vec<_> = kept.keys().filter(|k| !now.contains_key(*k)).map(name).collect();
    let only_now: Vec<_> = now.keys().filter(|k| !kept.contains_key(*k)).map(name).collect();
    let changed: Vec<_> = now.keys().filter(|k| kept.get(*k).is_some_and(|v| v != &now[*k])).map(name).collect();
    assert!(only_kept.is_empty() && only_now.is_empty() && changed.is_empty(), "{only_kept:?} {only_now:?} {changed:?}");
}

#[test]
fn changes_applied_to_the_old_state_equal_the_new_state_after_random_calls() {
    for seed in 1..=6u64 {
        let mut random = Seeded(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15));
        let (mut alice, mut bob) = (Peer::new("alice"), Peer::new("bob"));
        let group_id = group_of(&alice, &[&bob]);
        alice.store_everything();
        bob.store_everything();
        for step in 0..24 {
            let text = format!("m{seed}-{step}");
            match random.next(5) {
                0 => {
                    let (wire, changes) = send_text(&mut alice, &group_id, &text);
                    alice.apply(changes);
                    read(&bob, &group_id, &wire);
                }
                1 => {
                    let (wire, changes) = send_text(&mut bob, &group_id, &text);
                    bob.apply(changes);
                    read(&alice, &group_id, &wire);
                }
                2 => {
                    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
                    alice.apply(commit.changes);
                    alice.device.process(group_id.clone(), 1, commit.commit.clone(), &anyone()).unwrap();
                    read(&bob, &group_id, &commit.commit);
                }
                3 => {
                    let commit = bob.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
                    bob.apply(commit.changes);
                    bob.device.process(group_id.clone(), 1, commit.commit.clone(), &anyone()).unwrap();
                    read(&alice, &group_id, &commit.commit);
                }
                _ => {
                    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap();
                    alice.apply(commit.changes);
                    let retry = bob.device.process(group_id.clone(), 1, commit.commit.clone(), &Unanswered);
                    assert_eq!(retry, Err(MlsError::Retry));
                    read(&bob, &group_id, &commit.commit);
                    alice.device.process(group_id.clone(), 1, commit.commit, &anyone()).unwrap();
                }
            }
            alice.persist();
            bob.persist();
            mirrors(&alice);
            mirrors(&bob);
        }
    }
}

#[test]
fn refusal_names_equal_the_checked_in_list() {
    use fresence_mls::refusal::Refusal;
    let names: Vec<&str> = Refusal::ALL.iter().map(|refusal| refusal.name()).collect();
    let listed: Vec<&str> = include_str!("refusal_names.txt").lines().collect();
    assert_eq!(names, listed);
    for refusal in Refusal::ALL {
        assert_eq!(Refusal::from_name(refusal.name()), Some(*refusal));
    }
    assert_eq!(Refusal::from_name("no_such_reason"), None);
}

fn own_leaf(peer: &Peer, group_id: &[u8]) -> Leaf {
    let index = peer.device.own_leaf(group_id.to_vec()).unwrap();
    peer.device.members(group_id.to_vec()).unwrap().into_iter().find(|leaf| leaf.index == index).unwrap()
}

fn three_peers() -> (Peer, Peer, Vec<u8>) {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = group_of(&alice, &[&bob]);
    (alice, bob, group_id)
}

#[test]
fn processed_application_proposal_and_own_echoes() {
    let (alice, mut bob, group_id) = three_peers();
    let (hello, _) = send_text(&mut bob, &group_id, "hello");
    assert!(matches!(read(&alice, &group_id, &hello), Processed::Application { .. }));
    assert!(matches!(read(&bob, &group_id, &hello), Processed::OwnMessage { plaintext: Some(_), .. }));

    let leave = bob.device.propose_leave(group_id.clone()).unwrap().wire;
    assert_eq!(read(&alice, &group_id, &leave), Processed::Proposal { sender: Some(own_leaf(&bob, &group_id)) });
    assert_eq!(read(&bob, &group_id, &leave), Processed::OwnProposal { sender: own_leaf(&bob, &group_id) });
}

#[test]
fn processed_own_commit_merged_and_unknown() {
    let (alice, bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(read(&alice, &group_id, &commit), Processed::OwnCommitMerged { tag: vec![], path: true });
    assert_eq!(read(&bob, &group_id, &commit), Processed::Commit { outcome: Settled::Merged, lost_own_commit: false });

    let lost = bob.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    bob.device.clear_pending_commit(group_id.clone()).unwrap();
    assert_eq!(read(&bob, &group_id, &lost), Processed::OwnCommitUnknown);
}

#[test]
fn processed_self_removed_and_refused_by_the_rule() {
    let (alice, bob, group_id) = three_peers();
    let kick = alice
        .device
        .commit(group_id.clone(), CommitIntent { remove: vec![1], ..Default::default() }, vec![])
        .unwrap()
        .commit;
    assert_eq!(read(&bob, &group_id, &kick), Processed::Commit { outcome: Settled::SelfRemoved, lost_own_commit: false });

    struct Refuses;
    impl Rules for Refuses {
        fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
            Ok(Verdict::Refuse { code: Refusal::InvariantBroken })
        }
        fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
            Ok(Verdict::Accept)
        }
    }
    let (alice, bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(
        bob.device.process(group_id, 1, commit, &Refuses).unwrap(),
        Processed::Refused { code: Refusal::InvariantBroken }
    );
}

#[test]
fn processed_stale_duplicate_too_old_and_far_future() {
    let (alice, mut bob, group_id) = three_peers();
    let (before, _) = send_text(&mut bob, &group_id, "before");
    let (again, _) = send_text(&mut bob, &group_id, "again");
    assert!(matches!(read(&alice, &group_id, &before), Processed::Application { .. }));
    assert_eq!(read(&alice, &group_id, &before), Processed::Duplicate);

    let first = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    read(&alice, &group_id, &first);
    let second = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(read(&bob, &group_id, &second), Processed::FarFuture);
    assert!(matches!(read(&bob, &group_id, &first), Processed::Commit { .. }));
    assert_eq!(read(&bob, &group_id, &first), Processed::StaleCommit);
    assert_eq!(read(&alice, &group_id, &again), Processed::EpochTooOld);
}

fn raw_message(peer: &Peer, group_id: &[u8], aad: Option<Vec<u8>>) -> Vec<u8> {
    let mut group = peer.group(group_id);
    if let Some(aad) = aad {
        group.set_aad(aad);
    }
    let provider = peer.device.provider();
    let message = group.create_message(provider, &peer.key.0, b"raw").unwrap();
    message.tls_serialize_detached().unwrap()
}

#[test]
fn two_clients_on_one_epoch_share_the_tag() {
    let (alice, bob, group_id) = three_peers();
    let tag = |peer: &Peer| fresence_mls::group::group_epoch_tag(peer.device.provider(), &peer.group(&group_id));
    assert_eq!(tag(&alice), tag(&bob));
    assert_eq!(tag(&alice).len(), 4);
}

#[test]
fn a_different_history_at_the_same_epoch_number_is_diverged() {
    let (alice, bob, group_id) = three_peers();
    let (carol, dave) = (Peer::new("carol"), Peer::new("dave"));
    assert_eq!(group_of(&carol, &[&dave]), group_id);
    assert_eq!(carol.device.epoch(group_id.clone()).unwrap(), alice.device.epoch(group_id.clone()).unwrap());
    let mut alice = alice;
    let (hello, _) = send_text(&mut alice, &group_id, "hello");
    assert_eq!(read(&dave, &group_id, &hello), Processed::Diverged { code: Refusal::EpochTagMismatch });
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(read(&dave, &group_id, &commit), Processed::Diverged { code: Refusal::EpochTagMismatch });
    assert_eq!(dave.device.epoch(group_id.clone()).unwrap(), 1);
    assert!(matches!(read(&bob, &group_id, &hello), Processed::Application { .. }));
}

#[test]
fn a_message_that_decrypts_is_read_whatever_its_tag_says() {
    let (alice, bob, group_id) = three_peers();
    let missing = raw_message(&bob, &group_id, None);
    assert!(matches!(read(&alice, &group_id, &missing), Processed::Application { .. }));
    let malformed = raw_message(&bob, &group_id, Some(vec![1, 2, 3]));
    assert!(matches!(read(&alice, &group_id, &malformed), Processed::Application { .. }));
    assert_eq!(alice.device.epoch(group_id).unwrap(), 1);
}

#[test]
fn a_message_that_does_not_decrypt_is_named_by_its_aad() {
    let (_alice, _bob, group_id) = three_peers();
    let (carol, dave) = (Peer::new("carol"), Peer::new("dave"));
    assert_eq!(group_of(&carol, &[&dave]), group_id);
    let wrong_version = vec![9, 0, 0, 0, 0];
    let alice = Peer::new("erin");
    let frank = Peer::new("frank");
    assert_eq!(group_of(&alice, &[&frank]), group_id);
    let from = |aad: Option<Vec<u8>>| raw_message(&alice, &group_id, aad);
    assert_eq!(read(&dave, &group_id, &from(None)), Processed::Refused { code: Refusal::EpochTagMissing });
    assert_eq!(read(&dave, &group_id, &from(Some(wrong_version))), Processed::Refused { code: Refusal::EpochTagMalformed });
    assert_eq!(read(&dave, &group_id, &from(Some(vec![1, 2, 3]))), Processed::Refused { code: Refusal::EpochTagMalformed });
    let own_tag = fresence_mls::group::group_aad(alice.device.provider(), &alice.group(&group_id));
    assert_eq!(read(&dave, &group_id, &from(Some(own_tag))), Processed::Diverged { code: Refusal::EpochTagMismatch });
    assert_eq!(dave.device.epoch(group_id).unwrap(), 1);
}

#[test]
fn the_aad_is_a_version_byte_and_the_four_byte_tag() {
    let (alice, bob, group_id) = three_peers();
    let aad = |peer: &Peer| fresence_mls::group::group_aad(peer.device.provider(), &peer.group(&group_id));
    assert_eq!(aad(&alice), aad(&bob));
    assert_eq!(aad(&alice).len(), 5);
    assert_eq!(aad(&alice)[0], 1);
    assert_eq!(aad(&alice)[1..], fresence_mls::group::group_epoch_tag(alice.device.provider(), &alice.group(&group_id))[..]);
}

fn group_exists(peer: &Peer, group_id: &[u8]) -> bool {
    peer.device.epoch(group_id.to_vec()).is_ok()
}

fn assert_cursor_follows_group(peer: &Peer, group_id: &[u8]) {
    assert_eq!(peer.device.cursor(group_id.to_vec()).is_some(), group_exists(peer, group_id));
}

#[test]
fn extensions_are_read_from_the_group_and_pending_proposals_are_listed() {
    let (alice, mut bob, group_id) = three_peers();
    assert_eq!(alice.device.extensions(group_id.clone()).unwrap(), room());
    assert_eq!(alice.device.extensions(vec![9; 32]), Err(MlsError::UnknownGroup));

    let leave = bob.device.propose_leave(group_id.clone()).unwrap().wire;
    bob.persist();
    read(&alice, &group_id, &leave);
    let pending = alice.device.pending_proposals(group_id.clone()).unwrap();
    assert_eq!(pending.len(), 1);
    assert_eq!(pending[0].sender, Some(1));
    assert_eq!(pending[0].kind, ProposalKind::Remove { leaf: 1 });
}

#[test]
fn a_processed_entry_moves_mls_and_the_cursor_in_one_changes() {
    let (mut alice, mut bob, group_id) = three_peers();
    bob.persist();
    alice.persist();
    assert_eq!(bob.device.cursor(group_id.clone()), Some(0));
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    alice.persist();

    bob.device.process(group_id.clone(), 41, commit, &anyone()).unwrap();
    let changes = bob.device.take_changes();
    assert!(changes.put.iter().any(|record| record.key.starts_with(b"app/cursor/")));
    assert!(changes.put.iter().any(|record| record.key.starts_with(b"mls/")));
    bob.apply(changes);
    bob.restart_from_stored();
    assert_eq!(bob.device.cursor(group_id.clone()), Some(41));
    assert_eq!(bob.device.epoch(group_id).unwrap(), 2);
}

#[test]
fn a_lost_write_after_process_leaves_the_cursor_and_the_epoch_both_behind() {
    let (alice, mut bob, group_id) = three_peers();
    bob.persist();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    bob.device.process(group_id.clone(), 41, commit, &anyone()).unwrap();
    bob.restart_from_stored();
    assert_eq!(bob.device.cursor(group_id.clone()), Some(0));
    assert_eq!(bob.device.epoch(group_id).unwrap(), 1);
}

#[test]
fn a_retried_or_refused_entry_leaves_the_cursor_where_it_was() {
    let (alice, bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(bob.device.process(group_id.clone(), 7, commit.clone(), &Unanswered), Err(MlsError::Retry));
    assert_eq!(bob.device.cursor(group_id.clone()), Some(0));

    struct Refuses;
    impl Rules for Refuses {
        fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
            Ok(Verdict::Refuse { code: Refusal::InvariantBroken })
        }
        fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
            Ok(Verdict::Accept)
        }
    }
    assert!(matches!(bob.device.process(group_id.clone(), 7, commit, &Refuses).unwrap(), Processed::Refused { .. }));
    assert_eq!(bob.device.cursor(group_id), Some(0));
}

#[test]
fn a_cursor_exists_exactly_while_mls_holds_the_group() {
    let (alice, bob, group_id) = three_peers();
    assert_cursor_follows_group(&alice, &group_id);
    assert_cursor_follows_group(&bob, &group_id);

    let kick = alice.device.commit(group_id.clone(), CommitIntent { remove: vec![1], ..Default::default() }, vec![]).unwrap().commit;
    bob.device.process(group_id.clone(), 3, kick, &anyone()).unwrap();
    assert!(!group_exists(&bob, &group_id));
    assert_cursor_follows_group(&bob, &group_id);
    assert_eq!(bob.device.broken(group_id.clone()), None);

    alice.device.delete_group(group_id.clone(), None).unwrap();
    assert_cursor_follows_group(&alice, &group_id);
}

#[test]
fn delete_with_a_reason_writes_the_broken_marker_in_the_same_changes() {
    let (alice, mut bob, group_id) = three_peers();
    bob.persist();
    alice.device.take_changes();
    bob.device.delete_group(group_id.clone(), Some(Refusal::BehindLog)).unwrap();
    let changes = bob.device.take_changes();
    assert!(changes.put.iter().any(|record| record.key.starts_with(b"app/broken/")));
    assert!(changes.deleted.iter().any(|key| key.starts_with(b"app/cursor/")));
    assert!(changes.deleted.iter().any(|key| key.starts_with(b"mls/")));
    bob.apply(changes);
    bob.restart_from_stored();
    assert_eq!(bob.device.broken(group_id.clone()), Some(Refusal::BehindLog));
    assert_eq!(bob.device.cursor(group_id.clone()), None);
    assert_eq!(bob.device.epoch(group_id), Err(MlsError::UnknownGroup));
}

#[test]
fn a_failed_delete_writes_no_marker() {
    let (alice, _bob, _) = three_peers();
    alice.device.take_changes();
    assert_eq!(alice.device.delete_group(vec![9; 32], Some(Refusal::BehindLog)), Err(MlsError::UnknownGroup));
    assert_eq!(alice.device.take_changes(), Changes::default());
}

#[test]
fn a_commit_tag_survives_a_restart_and_comes_back_on_merge() {
    let (mut alice, bob, group_id) = three_peers();
    alice.store_everything();
    let made = alice.device.commit(group_id.clone(), path_update(), b"invite-7".to_vec()).unwrap();
    let commit = made.commit;
    alice.apply(made.changes);
    assert_eq!(alice.device.commit_tag(group_id.clone()), Some(b"invite-7".to_vec()));
    alice.restart();
    assert_eq!(alice.device.commit_tag(group_id.clone()), Some(b"invite-7".to_vec()));

    assert_eq!(
        alice.device.process(group_id.clone(), 5, commit.clone(), &anyone()).unwrap(),
        Processed::OwnCommitMerged { tag: b"invite-7".to_vec(), path: true }
    );
    assert_eq!(alice.device.commit_tag(group_id.clone()), None);
    assert_eq!(alice.device.cursor(group_id.clone()), Some(5));
    assert!(matches!(read(&bob, &group_id, &commit), Processed::Commit { .. }));
}

#[test]
fn the_tag_of_a_commit_that_lost_the_epoch_is_dropped() {
    let (alice, bob, group_id) = three_peers();
    alice.device.commit(group_id.clone(), path_update(), b"mine".to_vec()).unwrap();
    let winner = bob.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(
        alice.device.process(group_id.clone(), 5, winner, &anyone()).unwrap(),
        Processed::Commit { outcome: Settled::Merged, lost_own_commit: true }
    );
    assert_eq!(alice.device.commit_tag(group_id), None);
}

#[test]
fn clearing_the_pending_commit_drops_its_tag() {
    let (alice, _bob, group_id) = three_peers();
    alice.device.commit(group_id.clone(), path_update(), b"mine".to_vec()).unwrap();
    alice.device.clear_pending_commit(group_id.clone()).unwrap();
    assert_eq!(alice.device.commit_tag(group_id), None);
}

#[test]
fn a_joined_group_starts_at_the_given_cursor() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let group_id = vec![7u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    assert_eq!(alice.device.cursor(group_id.clone()), Some(0));
    let add = vec![bob.device.key_packages(1).unwrap().key_packages.remove(0)];
    let commit = alice.device.commit(group_id.clone(), CommitIntent { add, ..Default::default() }, vec![]).unwrap();
    bob.device.join(commit.welcome.unwrap(), 12, &rules_of(&alice)).unwrap();
    assert_eq!(bob.device.cursor(group_id), Some(12));
}

struct RefusesAll;

impl Rules for RefusesAll {
    fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Refuse { code: Refusal::InvariantBroken })
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }
}

#[test]
fn the_committer_refuses_its_own_commit_by_the_same_rules_as_everyone_else() {
    let (alice, _bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![7]).unwrap().commit;
    let epoch = alice.device.epoch(group_id.clone()).unwrap();
    let outcome = alice.device.process(group_id.clone(), 2, commit, &RefusesAll).unwrap();
    assert_eq!(outcome, Processed::Refused { code: Refusal::InvariantBroken });
    assert_eq!(alice.device.epoch(group_id.clone()).unwrap(), epoch);
    assert_eq!(alice.device.cursor(group_id), Some(1));
}

#[test]
fn an_unanswered_rule_hook_leaves_the_own_commit_pending() {
    let (alice, _bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![7]).unwrap().commit;
    assert_eq!(alice.device.process(group_id.clone(), 2, commit.clone(), &Unanswered), Err(MlsError::Retry));
    assert_eq!(alice.device.commit_tag(group_id.clone()), Some(vec![7]));
    assert_eq!(alice.device.process(group_id, 2, commit, &anyone()).unwrap(), Processed::OwnCommitMerged { tag: vec![7], path: true });
}

fn stored_keys(peer: &Peer, prefix: &[u8]) -> Vec<Vec<u8>> {
    peer.device.provider().records().into_keys().filter(|key| key.starts_with(prefix)).collect()
}

#[test]
fn a_sent_plaintext_is_dropped_when_its_echo_is_processed() {
    let (_alice, mut bob, group_id) = three_peers();
    let (wire, _) = send_text(&mut bob, &group_id, "mine");
    assert_eq!(stored_keys(&bob, b"app/sent/").len(), 1);
    bob.device.take_changes();
    let echo = bob.device.process(group_id.clone(), 3, wire, &anyone()).unwrap();
    assert!(matches!(echo, Processed::OwnMessage { plaintext: Some(text), .. } if text == b"mine"));
    assert_eq!(stored_keys(&bob, b"app/sent/"), Vec::<Vec<u8>>::new());
    assert_eq!(bob.device.take_changes().deleted.iter().filter(|key| key.starts_with(b"app/sent/")).count(), 1);
}

#[test]
fn leaving_a_group_drops_the_sent_plaintexts_of_that_group_only() {
    let (_alice, mut bob, group_id) = three_peers();
    let other = vec![8u8; 32];
    bob.device.create_group(other.clone(), room()).unwrap();
    send_text(&mut bob, &group_id, "gone");
    send_text(&mut bob, &other, "stays");
    assert_eq!(stored_keys(&bob, b"app/sent/").len(), 2);
    bob.device.delete_group(group_id, None).unwrap();
    assert_eq!(stored_keys(&bob, b"app/sent/").len(), 1);
}

#[test]
fn a_record_in_an_unknown_key_space_fails_the_open() {
    let key = Arc::new(TestKey(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
    let stray = vec![Record { key: b"junk/1".to_vec(), value: vec![1] }];
    assert_eq!(Device::open(vec![0; 32], key, vec![ROOM_KIND], stray).err(), Some(MlsError::Decode));
}

#[test]
fn an_undecodable_stored_record_is_an_error_not_a_panic() {
    let (_alice, mut bob, group_id) = three_peers();
    bob.store_everything();
    for record in bob.stored.iter_mut().filter(|record| record.key.starts_with(b"mls/")) {
        record.value = b"not json".to_vec();
    }
    bob.restart_from_stored();
    assert!(bob.device.epoch(group_id.clone()).is_err());
    assert!(bob.device.members(group_id).is_err());
}

fn stored_key_package(peer: &Peer, wire: &[u8]) -> Option<KeyPackageBundle> {
    let MlsMessageBodyIn::KeyPackage(key_package) = MlsMessageIn::tls_deserialize_exact(wire).unwrap().extract() else {
        unreachable!()
    };
    let reference = key_package
        .validate(peer.device.provider().crypto(), ProtocolVersion::Mls10)
        .unwrap()
        .hash_ref(peer.device.provider().crypto())
        .unwrap();
    peer.device.provider().storage().key_package(&reference).unwrap()
}

fn welcome_for(owner: &Peer, group_id: &[u8], key_package: &[u8]) -> Vec<u8> {
    owner.device.create_group(group_id.to_vec(), room()).unwrap();
    let intent = CommitIntent { add: vec![key_package.to_vec()], ..Default::default() };
    owner.device.commit(group_id.to_vec(), intent, vec![]).unwrap().welcome.unwrap()
}

#[test]
fn last_resort_key_package_carries_the_last_resort_extension_and_a_normal_one_does_not() {
    let bob = Peer::new("bob");
    let last_resort = bob.device.last_resort_key_package().unwrap().key_packages.remove(0);
    let normal = bob.device.key_packages(1).unwrap().key_packages.remove(0);

    assert!(stored_key_package(&bob, &last_resort).unwrap().key_package().last_resort());
    assert!(!stored_key_package(&bob, &normal).unwrap().key_package().last_resort());
}

#[test]
fn last_resort_key_package_survives_a_welcome_and_joins_a_second_one() {
    let (alice, carol, bob) = (Peer::new("alice"), Peer::new("carol"), Peer::new("bob"));
    let last_resort = bob.device.last_resort_key_package().unwrap().key_packages.remove(0);

    let first = welcome_for(&alice, &[1u8; 32], &last_resort);
    let second = welcome_for(&alice, &[2u8; 32], &last_resort);
    assert_eq!(bob.device.join(first, 0, &rules_of(&alice)).unwrap(), vec![1u8; 32]);
    assert!(stored_key_package(&bob, &last_resort).is_some());

    assert_eq!(bob.device.join(second, 0, &rules_of(&alice)).unwrap(), vec![2u8; 32]);
    assert!(stored_key_package(&bob, &last_resort).is_some());

    let third = welcome_for(&carol, &[3u8; 32], &last_resort);
    assert_eq!(bob.device.join(third, 0, &rules_of(&carol)).unwrap(), vec![3u8; 32]);
}

#[test]
fn normal_key_package_is_deleted_after_its_welcome_and_a_second_welcome_does_not_join() {
    let (alice, bob) = (Peer::new("alice"), Peer::new("bob"));
    let normal = bob.device.key_packages(1).unwrap().key_packages.remove(0);

    let first = welcome_for(&alice, &[1u8; 32], &normal);
    let second = welcome_for(&alice, &[2u8; 32], &normal);
    bob.device.join(first, 0, &rules_of(&alice)).unwrap();
    assert!(stored_key_package(&bob, &normal).is_none());

    assert!(bob.device.join(second, 0, &rules_of(&alice)).is_err());
}

struct Throws;

impl fresence_mls::ffi::GroupRules for Throws {
    fn commit(&self, _: CommitView) -> Result<Verdict, MlsError> {
        Err(MlsError::Callback("boom".into()))
    }

    fn welcome(&self, _: WelcomeView) -> Result<Verdict, MlsError> {
        Err(MlsError::Callback("boom".into()))
    }

    fn application(&self, _: Leaf) -> Result<Verdict, MlsError> {
        Err(MlsError::Callback("boom".into()))
    }
}

fn foreign(peer: &mut Peer) -> Arc<fresence_mls::ffi::MlsDevice> {
    peer.store_everything();
    fresence_mls::ffi::MlsDevice::open(peer.account.clone(), peer.key.clone(), vec![ROOM_KIND], peer.stored.clone()).unwrap()
}

#[test]
fn a_throwing_commit_rule_surfaces_as_a_callback_error_instead_of_a_retry() {
    let (alice, mut bob, group_id) = three_peers();
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    let device = foreign(&mut bob);
    assert_eq!(device.process(group_id, 1, commit, Arc::new(Throws)).err(), Some(MlsError::Callback("boom".into())));
}

#[test]
fn a_throwing_welcome_rule_surfaces_as_a_callback_error_instead_of_a_retry() {
    let (alice, mut carol) = (Peer::new("alice"), Peer::new("carol"));
    let group_id = vec![5u8; 32];
    alice.device.create_group(group_id.clone(), room()).unwrap();
    let key_package = carol.device.key_packages(1).unwrap().key_packages.remove(0);
    let welcome = alice
        .device
        .commit(group_id, CommitIntent { add: vec![key_package], ..Default::default() }, vec![])
        .unwrap()
        .welcome
        .unwrap();
    let device = foreign(&mut carol);
    assert_eq!(device.join(welcome, 0, Arc::new(Throws)).err(), Some(MlsError::Callback("boom".into())));
}

#[test]
fn a_broken_marker_of_a_newer_release_reads_as_state_unreadable() {
    let (alice, mut bob, group_id) = three_peers();
    bob.persist();
    alice.device.take_changes();
    bob.device.delete_group(group_id.clone(), Some(Refusal::BehindLog)).unwrap();
    bob.persist();
    let marker = bob.stored.iter_mut().find(|record| record.key.starts_with(b"app/broken/")).unwrap();
    marker.value = b"a_reason_from_a_newer_release".to_vec();
    bob.restart_from_stored();
    assert_eq!(bob.device.broken(group_id), Some(Refusal::StateUnreadable));
}

fn nth_message(sender: &mut Peer, group_id: &[u8], n: usize) -> Vec<u8> {
    for _ in 0..n {
        send_text(sender, group_id, "skipped");
    }
    send_text(sender, group_id, "last").0
}

#[test]
fn a_message_20_000_ahead_decrypts_and_20_001_ahead_is_refused() {
    for (first, second) in [("alice", "bob"), ("bob", "alice")] {
        let (mut sender, receiver) = (Peer::new(first), Peer::new(second));
        let group_id = if first == "alice" { group_of(&sender, &[&receiver]) } else { group_of(&receiver, &[&sender]) };
        let near = nth_message(&mut sender, &group_id, 20_000);
        let far = send_text(&mut sender, &group_id, "far").0;
        assert!(receiver.device.process(group_id.clone(), 1, far, &anyone()).is_err());
        assert_eq!(text_of(read(&receiver, &group_id, &near)), b"last");
    }
}

#[test]
fn a_member_reads_the_last_of_10_000_messages_of_one_epoch() {
    let (alice, mut bob, group_id) = three_peers();
    let last = nth_message(&mut bob, &group_id, 9_999);
    assert_eq!(text_of(read(&alice, &group_id, &last)), b"last");
}

#[test]
fn sends_of_an_epoch_are_counted_until_the_epoch_advances() {
    let (mut alice, mut bob, group_id) = three_peers();
    let other = vec![8u8; 32];
    bob.device.create_group(other.clone(), room()).unwrap();
    send_text(&mut alice, &group_id, "never delivered");
    send_text(&mut bob, &group_id, "one");
    send_text(&mut bob, &group_id, "two");
    send_text(&mut bob, &other, "elsewhere");
    assert_eq!(alice.device.epoch_sends(group_id.clone()), 1);
    assert_eq!(bob.device.epoch_sends(group_id.clone()), 2);
    bob.store_everything();
    bob.restart_from_stored();
    assert_eq!(bob.device.epoch_sends(group_id.clone()), 2);
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(alice.device.epoch_sends(group_id.clone()), 1);
    for peer in [&alice, &bob] {
        read(peer, &group_id, &commit);
        assert_eq!(peer.device.epoch_sends(group_id.clone()), 0);
    }
    assert_eq!(bob.device.epoch_sends(other), 1);
    bob.device.delete_group(group_id.clone(), None).unwrap();
    assert_eq!(bob.device.epoch_sends(group_id), 0);
}

fn sent_records(peer: &Peer) -> usize {
    peer.device.provider().records().into_iter().filter(|(key, _)| key.starts_with(b"app/sent/")).count()
}

#[test]
fn sent_records_never_read_back_are_forgotten_when_the_epoch_advances() {
    let (mut alice, mut bob, group_id) = three_peers();
    for peer in [&mut alice, &mut bob] {
        send_text(peer, &group_id, "replaced");
        send_text(peer, &group_id, "replaced");
        assert_eq!(sent_records(peer), 2);
    }
    let commit = alice.device.commit(group_id.clone(), path_update(), vec![]).unwrap().commit;
    assert_eq!(sent_records(&alice), 2);
    for peer in [&alice, &bob] {
        read(peer, &group_id, &commit);
        assert_eq!(sent_records(peer), 0);
    }
}

#[test]
fn a_sealed_message_is_resendable_exactly_while_a_receiver_still_accepts_it() {
    for later in [4, 5] {
        let (mut alice, bob, group_id) = three_peers();
        let (sealed, _) = send_text(&mut alice, &group_id, "late");
        let sends = alice.device.epoch_sends(group_id.clone());
        for _ in 0..later {
            let (wire, _) = send_text(&mut alice, &group_id, "later");
            assert_eq!(text_of(read(&bob, &group_id, &wire)), b"later");
        }
        let resendable = alice.device.resendable(group_id.clone(), sealed.clone(), sends);
        assert_eq!(resendable, later < 5);
        let opened = bob.device.process(group_id.clone(), 1, sealed, &anyone());
        assert_eq!(matches!(opened, Ok(Processed::Application { .. })), resendable, "{later}: {opened:?}");
    }
}

#[test]
fn a_superseded_or_discarded_message_keeps_no_plaintext() {
    let (mut alice, _bob, group_id) = three_peers();
    let (first, _) = send_text(&mut alice, &group_id, "x");
    let second = alice.device.send(group_id.clone(), b"x".to_vec(), Some(first.clone())).unwrap().wire;
    let sends = alice.device.epoch_sends(group_id.clone());
    assert_eq!(sent_records(&alice), 1);
    assert!(!alice.device.resendable(group_id.clone(), first, sends));
    assert!(alice.device.resendable(group_id.clone(), second.clone(), sends));
    alice.device.discard(group_id.clone(), second).unwrap();
    assert_eq!(sent_records(&alice), 0);
    assert_eq!(alice.device.epoch_sends(group_id), sends);
}
