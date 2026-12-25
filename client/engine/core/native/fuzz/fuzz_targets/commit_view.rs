#![no_main]

use fresence_mls::device::{CommitIntent, Processed, Settled};
use fresence_mls_fuzz::{Capture, Peer, Scenario, GROUP_ID};
use libfuzzer_sys::fuzz_target;

fuzz_target!(|scenario: Scenario| {
    let kinds = scenario.kinds();
    let (alice, bob) = (Peer::new(1, &kinds), Peer::new(2, &kinds));
    if alice.device.create_group(GROUP_ID.to_vec(), scenario.room()).is_err() {
        return;
    }
    let key_package = bob.device.key_packages(1).unwrap().key_packages.remove(0);
    let intent = CommitIntent { add: vec![key_package], ..Default::default() };
    let Ok(first) = alice.device.commit(GROUP_ID.to_vec(), intent, vec![]) else { return };
    alice.device.process(GROUP_ID.to_vec(), 1, first.commit, &Capture::default()).unwrap();
    bob.device.join(first.welcome.unwrap(), 0, &Capture::default()).unwrap();

    let Ok(second) = alice.device.commit(GROUP_ID.to_vec(), scenario.intent_to_update(), vec![]) else { return };
    let wire = scenario.patched(&second.commit);
    let rules = Capture::default();
    let processed = bob.device.process(GROUP_ID.to_vec(), 2, wire.clone(), &rules);
    if wire != second.commit {
        return;
    }
    assert_eq!(processed, Ok(Processed::Commit { outcome: Settled::Merged, lost_own_commit: false }));
    let view = rules.commit.borrow().clone().unwrap();
    assert_eq!(view.group_id, GROUP_ID);
    assert_eq!(view.epoch, 2);
    assert_eq!(view.committer, Some(0));
    assert_eq!(view.members.len(), 2);
    assert!(!view.self_removed);
    let next = scenario.next();
    if !next.is_empty() {
        assert_eq!(view.extensions, next);
    }
});
