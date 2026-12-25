mod common;

use common::*;
use fresence_mls::group::*;
use fresence_mls::refusal::Refusal;
use fresence_mls::openmls::prelude::*;
use fresence_mls::provider::Provider;
use openmls_traits::storage::StorageProvider as _;
use std::time::{SystemTime, UNIX_EPOCH};

/// Leaves in join order: alice 0, bob 1, carol 2, dave 3.
fn leaf(index: u32) -> LeafNodeIndex {
    LeafNodeIndex::new(index)
}

fn epoch(group: &MlsGroup) -> u64 {
    group.epoch().as_u64()
}

#[test]
fn add_with_welcome_carrying_ratchet_tree_then_private_messages() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let mut a = alice.create_group();
    let (commit, welcome, _) = a
        .add_members(&alice.provider, &alice.signer, &[bob.key_package().key_package().clone()])
        .unwrap();
    assert_eq!(parse(&wire(&commit)).wire_format(), WireFormat::PrivateMessage);
    a.merge_pending_commit(&alice.provider).unwrap();

    let mut b = join_welcome(&bob.provider, &join_config(), welcome_of(&wire(&welcome)), None, 0, |_| Verdict::Accept).unwrap();
    assert_eq!(b.members().count(), 2);
    assert_eq!(b.epoch(), a.epoch());

    let hello = alice.send(&mut a, "hello");
    assert_eq!(parse(&hello).wire_format(), WireFormat::PrivateMessage);
    assert_eq!(bob.read(&mut b, &hello), b"hello");

    let update = b.self_update(&bob.provider, &bob.signer, LeafNodeParameters::default()).unwrap();
    let update = wire(update.commit());
    keep_pending_commit(&bob.provider, b.group_id(), &update, b"");
    assert_eq!(parse(&update).wire_format(), WireFormat::PrivateMessage);
    assert!(settle_pending_commit(&mut b, &bob.provider, &update).unwrap().is_some());
    assert_eq!(alice.merge(&mut a, &update), CommitOutcome::Merged);
    assert_eq!(a.epoch_authenticator().as_slice(), b.epoch_authenticator().as_slice());
}

#[test]
fn staged_commit_is_merged_after_the_rule_check() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let b = &mut joined[0];
    let (commit, _, _) = a
        .add_members(&alice.provider, &alice.signer, &[carol.key_package().key_package().clone()])
        .unwrap();
    let staged = bob.stage(b, &wire(&commit));
    let mut checked = false;
    let outcome = settle_staged_commit(b, &bob.provider, staged, |staged| {
        checked = staged.add_proposals().count() == 1;
        true
    })
    .unwrap();
    assert!(checked);
    assert_eq!(outcome, CommitOutcome::Merged);
    assert_eq!(epoch(b), 2);
}

#[test]
fn staged_commit_discarded_leaves_the_group_state_unchanged() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let b = &mut joined[0];
    let (commit, _, _) = a
        .add_members(&alice.provider, &alice.signer, &[carol.key_package().key_package().clone()])
        .unwrap();
    let before = bob.provider.snapshot();
    let staged = bob.stage(b, &wire(&commit));
    let staged_state = bob.provider.snapshot();
    let outcome = settle_staged_commit(b, &bob.provider, staged, |_| false).unwrap();

    assert_eq!(outcome, CommitOutcome::Discarded);
    assert_eq!(epoch(b), 1);
    assert_eq!(bob.provider.snapshot(), staged_state, "a discard writes nothing");
    let changed: Vec<&[u8]> = before
        .mls
        .iter()
        .filter(|(key, value)| staged_state.mls.get(*key) != Some(value))
        .map(|(key, _)| key.as_slice())
        .collect();
    assert_eq!(staged_state.mls.len(), before.mls.len());
    assert_eq!(changed.len(), 1);
    assert!(changed[0].starts_with(b"MessageSecrets"), "staging stores only the advanced handshake ratchet");
    let reloaded = MlsGroup::load(bob.provider.storage(), b.group_id()).unwrap().unwrap();
    assert_eq!(epoch(&reloaded), 1);
    assert!(reloaded.pending_commit().is_none());
}

#[test]
fn a_commit_is_decrypted_once_and_cannot_be_decrypted_again_from_the_same_state() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let b = &mut joined[0];
    let (commit, _, _) = a
        .add_members(&alice.provider, &alice.signer, &[carol.key_package().key_package().clone()])
        .unwrap();
    let commit = wire(&commit);
    let staged = bob.stage(b, &commit);
    drop(staged);
    let again = b.process_message(&bob.provider, protocol(&commit));
    assert!(again.is_err(), "the handshake key of that generation is consumed: {again:?}");
}

#[test]
fn interrupted_staging_is_staged_again_from_the_log_after_a_rollback() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, joined) = group_of(&alice, &[&bob]);
    let group_id = joined[0].group_id().clone();
    let (commit, _, _) = a
        .add_members(&alice.provider, &alice.signer, &[carol.key_package().key_package().clone()])
        .unwrap();
    let commit = wire(&commit);
    let interrupted: Result<(), ()> = bob.provider.transaction(|provider| {
        let mut b = MlsGroup::load(provider.storage(), &group_id).unwrap().unwrap();
        b.process_message(provider, protocol(&commit)).unwrap();
        Err(())
    });
    assert!(interrupted.is_err());
    let mut b = MlsGroup::load(bob.provider.storage(), &group_id).unwrap().unwrap();
    assert_eq!(bob.merge(&mut b, &commit), CommitOutcome::Merged);
}

#[test]
fn own_messages_come_back_undecryptable_and_the_plaintext_kept_at_send_is_read() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let sent = alice.send(&mut a, "mine");
    let own = alice.process(&mut a, &sent);
    assert!(matches!(own.content(), ProcessedMessageContent::OwnPrivateMessage));
    assert_eq!(sent_plaintext(&alice.provider, a.group_id(), &sent).unwrap(), b"mine");
    assert_eq!(bob.read(&mut joined[0], &sent), b"mine");
}

#[test]
fn pending_commit_survives_a_restart_and_merges_when_the_log_holds_it_byte_equal() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let group_id = a.group_id().clone();
    let commit = alice
        .provider
        .transaction(|provider| -> Result<Vec<u8>, ()> {
            let (commit, _, _) = a
                .add_members(provider, &alice.signer, &[carol.key_package().key_package().clone()])
                .unwrap();
            let commit = wire(&commit);
            keep_pending_commit(provider, &group_id, &commit, b"");
            Ok(commit)
        })
        .unwrap();

    let restarted = Provider::restore(alice.provider.snapshot()).unwrap();
    let mut a = MlsGroup::load(restarted.storage(), &group_id).unwrap().unwrap();
    assert!(a.pending_commit().is_some());
    let log = commit.clone();
    assert!(settle_pending_commit(&mut a, &restarted, &log).unwrap().is_some());
    assert_eq!(epoch(&a), 2);
    assert_eq!(bob.merge(&mut joined[0], &log), CommitOutcome::Merged);
    assert_eq!(a.epoch_authenticator().as_slice(), joined[0].epoch_authenticator().as_slice());
}

#[test]
fn another_commit_of_the_epoch_clears_the_pending_one() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let b = &mut joined[0];
    let ours = wire(a.self_update(&alice.provider, &alice.signer, LeafNodeParameters::default()).unwrap().commit());
    keep_pending_commit(&alice.provider, a.group_id(), &ours, b"");
    let theirs = wire(b.self_update(&bob.provider, &bob.signer, LeafNodeParameters::default()).unwrap().commit());
    keep_pending_commit(&bob.provider, b.group_id(), &theirs, b"");
    assert!(settle_pending_commit(b, &bob.provider, &theirs).unwrap().is_some());

    assert!(settle_pending_commit(&mut a, &alice.provider, &theirs).unwrap().is_none());
    assert!(a.pending_commit().is_none());
    assert_eq!(alice.merge(&mut a, &theirs), CommitOutcome::Merged);
    assert_eq!(a.epoch_authenticator().as_slice(), b.epoch_authenticator().as_slice());
}

#[test]
fn application_messages_of_the_epoch_are_read_while_the_own_commit_is_pending() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let b = &mut joined[0];
    let before_commit = bob.send(b, "before the commit");
    let commit = wire(a.self_update(&alice.provider, &alice.signer, LeafNodeParameters::default()).unwrap().commit());
    keep_pending_commit(&alice.provider, a.group_id(), &commit, b"");

    assert_eq!(alice.read(&mut a, &before_commit), b"before the commit");
    assert!(settle_pending_commit(&mut a, &alice.provider, &commit).unwrap().is_some());
    assert_eq!(bob.merge(b, &commit), CommitOutcome::Merged);
    let after = bob.send(b, "after");
    assert_eq!(alice.read(&mut a, &after), b"after");
}

#[test]
fn create_message_is_refused_while_a_proposal_is_pending() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, _) = group_of(&alice, &[&bob, &carol]);
    a.propose_remove_member(&alice.provider, &alice.signer, leaf(2)).unwrap();
    let refused = a.create_message(&alice.provider, &alice.signer, b"x");
    assert!(matches!(refused, Err(CreateMessageError::GroupStateError(MlsGroupStateError::PendingProposal))), "{refused:?}");
}

fn assert_gone_then_readded(alice: &Client, a: &mut MlsGroup, bob: &Client) {
    let (commit, welcome, _) = a
        .add_members(&alice.provider, &alice.signer, &[bob.key_package().key_package().clone()])
        .unwrap();
    let _ = commit;
    a.merge_pending_commit(&alice.provider).unwrap();
    let back = bob.join(&wire(&welcome));
    assert_eq!(back.epoch(), a.epoch());
}

#[test]
fn self_removal_by_reference_deletes_the_state_and_a_later_readd_is_accepted() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob, &carol]);
    let group_id = a.group_id().clone();
    let (mut b, mut c) = (joined.remove(0), joined.remove(0));
    let proposal = wire(&c.propose_remove_member(&carol.provider, &carol.signer, leaf(1)).unwrap().0);
    alice.store_proposal(&mut a, &proposal);
    bob.store_proposal(&mut b, &proposal);
    let (commit, _, _) = a.commit_to_pending_proposals(&alice.provider, &alice.signer).unwrap();
    a.merge_pending_commit(&alice.provider).unwrap();
    let commit = wire(&commit);

    assert_eq!(bob.merge(&mut b, &commit), CommitOutcome::SelfRemoved);
    assert!(MlsGroup::load(bob.provider.storage(), &group_id).unwrap().is_none());
    assert_eq!(carol.merge(&mut c, &commit), CommitOutcome::Merged);
    assert_gone_then_readded(&alice, &mut a, &bob);
}

#[test]
fn self_removal_inline_deletes_the_state_and_a_later_readd_is_accepted() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let group_id = a.group_id().clone();
    let (commit, _, _) = a.remove_members(&alice.provider, &alice.signer, &[leaf(1)]).unwrap();
    a.merge_pending_commit(&alice.provider).unwrap();

    assert_eq!(bob.merge(&mut joined[0], &wire(&commit)), CommitOutcome::SelfRemoved);
    assert!(MlsGroup::load(bob.provider.storage(), &group_id).unwrap().is_none());
    assert_gone_then_readded(&alice, &mut a, &bob);
}

#[test]
fn proposals_fetched_from_the_log_are_committed_by_reference() {
    let (alice, bob, carol, dave) =
        (Client::new("alice"), Client::new("bob"), Client::new("carol"), Client::new("dave"));
    let (mut a, mut joined) = group_of(&alice, &[&bob, &carol, &dave]);
    let (mut b, mut c) = (joined.remove(0), joined.remove(0));
    let log = vec![wire(&b.propose_remove_member(&bob.provider, &bob.signer, leaf(3)).unwrap().0)];
    for entry in &log {
        alice.store_proposal(&mut a, entry);
        carol.store_proposal(&mut c, entry);
    }
    let (commit, _, _) = c.commit_to_pending_proposals(&carol.provider, &carol.signer).unwrap();
    c.merge_pending_commit(&carol.provider).unwrap();
    let commit = wire(&commit);
    let staged = alice.stage(&mut a, &commit);
    assert_eq!(staged.remove_proposals().map(|p| p.remove_proposal().removed()).collect::<Vec<_>>(), vec![leaf(3)]);
    settle_staged_commit(&mut a, &alice.provider, staged, |_| true).unwrap();
    assert_eq!(bob.merge(&mut b, &commit), CommitOutcome::Merged);
    assert_eq!(a.members().count(), 3);
}

#[test]
fn duplicate_remove_of_one_leaf() {
    let (alice, bob, carol, dave) =
        (Client::new("alice"), Client::new("bob"), Client::new("carol"), Client::new("dave"));
    let (mut a, mut joined) = group_of(&alice, &[&bob, &carol, &dave]);
    let (mut b, mut c) = (joined.remove(0), joined.remove(0));
    let from_bob = wire(&b.propose_remove_member(&bob.provider, &bob.signer, leaf(3)).unwrap().0);
    let from_carol = wire(&c.propose_remove_member(&carol.provider, &carol.signer, leaf(3)).unwrap().0);
    alice.store_proposal(&mut a, &from_bob);
    alice.store_proposal(&mut a, &from_carol);
    bob.store_proposal(&mut b, &from_carol);
    let (by_reference, _, _) = a.commit_to_pending_proposals(&alice.provider, &alice.signer).unwrap();
    let staged = bob.stage(&mut b, &wire(&by_reference));
    assert_eq!(staged.remove_proposals().count(), 1, "the committer keeps one of the two Removes");
    a.clear_pending_commit(alice.provider.storage()).unwrap();

    let inline = a
        .commit_builder()
        .consume_proposal_store(false)
        .propose_removals([leaf(3), leaf(3)])
        .load_psks(alice.provider.storage())
        .unwrap()
        .build(alice.provider.rand(), alice.provider.crypto(), &alice.signer, |_| true)
        .unwrap()
        .stage_commit(&alice.provider)
        .unwrap();
    let staged = bob.stage(&mut b, &wire(inline.commit()));
    assert_eq!(staged.remove_proposals().count(), 1, "an inline duplicate is dropped too");
    assert_eq!(settle_staged_commit(&mut b, &bob.provider, staged, |_| true).unwrap(), CommitOutcome::Merged);
    assert_eq!(b.members().count(), 3);
}

#[test]
fn a_commit_leaving_out_pending_proposals_is_accepted() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob, &carol]);
    let (mut b, mut c) = (joined.remove(0), joined.remove(0));
    let proposal = wire(&c.propose_remove_member(&carol.provider, &carol.signer, leaf(1)).unwrap().0);
    alice.store_proposal(&mut a, &proposal);
    let bundle = a
        .commit_builder()
        .consume_proposal_store(false)
        .force_self_update(true)
        .load_psks(alice.provider.storage())
        .unwrap()
        .build(alice.provider.rand(), alice.provider.crypto(), &alice.signer, |_| true)
        .unwrap()
        .stage_commit(&alice.provider)
        .unwrap();
    a.merge_pending_commit(&alice.provider).unwrap();
    let commit = wire(bundle.commit());

    bob.store_proposal(&mut b, &proposal);
    let staged = bob.stage(&mut b, &commit);
    assert_eq!(staged.remove_proposals().count(), 0);
    assert_eq!(settle_staged_commit(&mut b, &bob.provider, staged, |_| true).unwrap(), CommitOutcome::Merged);
    assert_eq!(carol.merge(&mut c, &commit), CommitOutcome::Merged);
    assert_eq!(b.members().count(), 3);
}

#[test]
fn path_only_commit() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let (mut a, mut joined) = group_of(&alice, &[&bob]);
    let commit = wire(a.self_update(&alice.provider, &alice.signer, LeafNodeParameters::default()).unwrap().commit());
    a.merge_pending_commit(&alice.provider).unwrap();
    let staged = bob.stage(&mut joined[0], &commit);
    assert_eq!(staged.queued_proposals().count(), 0);
    assert!(staged.update_path_leaf_node().is_some());
    settle_staged_commit(&mut joined[0], &bob.provider, staged, |_| true).unwrap();
    assert_eq!(a.epoch_authenticator().as_slice(), joined[0].epoch_authenticator().as_slice());
}

#[test]
fn a_commit_carrying_an_update_is_refused_by_the_rule_and_discarded() {
    let (alice, bob, carol) = (Client::new("alice"), Client::new("bob"), Client::new("carol"));
    let (mut a, mut joined) = group_of(&alice, &[&bob, &carol]);
    let (mut b, mut c) = (joined.remove(0), joined.remove(0));
    let update = wire(&b.propose_self_update(&bob.provider, &bob.signer, LeafNodeParameters::default()).unwrap().0);
    carol.store_proposal(&mut c, &update);
    let (commit, _, _) = c.commit_to_pending_proposals(&carol.provider, &carol.signer).unwrap();

    alice.store_proposal(&mut a, &update);
    let staged = alice.stage(&mut a, &wire(&commit));
    let outcome = settle_staged_commit(&mut a, &alice.provider, staged, |s| s.update_proposals().count() == 0);
    assert_eq!(outcome.unwrap(), CommitOutcome::Discarded);
    assert_eq!(epoch(&a), 1);
}

fn stored_key_package(client: &Client, reference: &KeyPackageRef) -> Option<KeyPackageBundle> {
    client.provider.storage().key_package(reference).unwrap()
}

/// The memory store keeps serde_json records, where bytes are decimal lists.
fn holds_bytes(client: &Client, needle: &[u8]) -> bool {
    let as_json = serde_json::to_vec(needle).unwrap();
    let as_json = &as_json[1..as_json.len() - 1];
    let snapshot = client.provider.snapshot();
    snapshot.mls.values().chain(snapshot.app.values()).any(|value| {
        value.windows(needle.len()).any(|w| w == needle) || value.windows(as_json.len()).any(|w| w == as_json)
    })
}

#[test]
fn refused_welcome_rolls_back_and_deletes_the_key_package_private_key() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let bundle = bob.key_package();
    let reference = bundle.key_package().hash_ref(bob.provider.crypto()).unwrap();
    let init_private = bundle.init_private_key().to_vec();
    let mut a = alice.create_group();
    let (_, welcome, _) = a.add_members(&alice.provider, &alice.signer, &[bundle.key_package().clone()]).unwrap();
    assert!(stored_key_package(&bob, &reference).is_some());
    assert!(holds_bytes(&bob, &init_private));

    let mut opened = false;
    let refused = join_welcome(&bob.provider, &join_config(), welcome_of(&wire(&welcome)), None, 0, |staged| {
        opened = staged.members().count() == 2;
        Verdict::Refuse { code: Refusal::WelcomeSignerMismatch }
    });

    assert!(opened, "OpenMLS opened the Welcome before the rule refused it");
    assert!(matches!(refused, Err(WelcomeRefusal::Rule(_))));
    assert!(MlsGroup::load(bob.provider.storage(), a.group_id()).unwrap().is_none());
    assert!(stored_key_package(&bob, &reference).is_none());
    assert!(!holds_bytes(&bob, &init_private));
}

#[test]
fn welcome_failing_in_openmls_also_deletes_the_key_package() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let bundle = bob.key_package();
    let reference = bundle.key_package().hash_ref(bob.provider.crypto()).unwrap();
    let mut a = alice.create_group();
    let (_, welcome, _) = a.add_members(&alice.provider, &alice.signer, &[bundle.key_package().clone()]).unwrap();
    let mut tampered = wire(&welcome);
    *tampered.last_mut().unwrap() ^= 1;
    let refused = join_welcome(&bob.provider, &join_config(), welcome_of(&tampered), None, 0, |_| {
        panic!("a Welcome refused by OpenMLS does not reach the rule")
    });
    assert!(matches!(refused, Err(WelcomeRefusal::OpenMls(_))), "{refused:?}");
    assert!(stored_key_package(&bob, &reference).is_none());
}

#[test]
fn expired_key_package_is_refused() {
    let (alice, bob) = (Client::new("alice"), Client::new("bob"));
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs();
    let expired = bob.key_package_with(Lifetime::init(now - 2 * 86_400, now - 86_400));
    let incoming = KeyPackageIn::from(expired.key_package().clone());
    assert!(incoming.validate(alice.provider.crypto(), ProtocolVersion::Mls10).is_err());
}
