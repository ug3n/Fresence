#![no_main]

use fresence_mls::device::CommitIntent;
use fresence_mls_fuzz::{Capture, Peer, Scenario, GROUP_ID};
use libfuzzer_sys::fuzz_target;

fuzz_target!(|scenario: Scenario| {
    let kinds = scenario.kinds();
    let (alice, bob) = (Peer::new(1, &kinds), Peer::new(2, &kinds));
    let room = scenario.room();
    if alice.device.create_group(GROUP_ID.to_vec(), room.clone()).is_err() {
        return;
    }
    let key_package = bob.device.key_packages(1).unwrap().key_packages.remove(0);
    let intent = CommitIntent { add: vec![key_package], ..Default::default() };
    let Ok(commit) = alice.device.commit(GROUP_ID.to_vec(), intent, vec![]) else { return };
    let welcome = commit.welcome.unwrap();
    let wire = scenario.patched(&welcome);
    let rules = Capture::default();
    let joined = bob.device.join(wire.clone(), 0, &rules);
    if wire != welcome {
        return;
    }
    assert_eq!(joined, Ok(GROUP_ID.to_vec()));
    let view = rules.welcome.borrow().clone().unwrap();
    assert_eq!(view.group_id, GROUP_ID);
    assert_eq!(view.epoch, 1);
    assert_eq!(view.signer.account, alice.account);
    assert_eq!(view.own.account, bob.account);
    assert_eq!(view.members.len(), 2);
    assert_eq!(view.extensions, room);
});
