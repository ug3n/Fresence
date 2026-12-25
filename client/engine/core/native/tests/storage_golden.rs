use std::path::PathBuf;
use std::sync::Arc;

use fresence_mls::device::*;
use fresence_mls::group::Verdict;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer as _;
use serde_json::{json, Value};

const ROOM_KIND: u16 = 0xF000;
const GROUP: [u8; 32] = [7; 32];
const OTHER_GROUP: [u8; 32] = [9; 32];

fn path() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../../protocol/tests/testdata/vectors/mls/storage_golden.json")
}

struct Key(SignatureKeyPair);

impl DeviceKey for Key {
    fn public_key(&self) -> Result<Vec<u8>, MlsError> {
        Ok(self.0.public().to_vec())
    }

    fn sign(&self, payload: Vec<u8>) -> Result<Option<Vec<u8>>, MlsError> {
        Ok(self.0.sign(&payload).ok())
    }
}

struct Anyone;

impl Rules for Anyone {
    fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }
}

fn account(name: &str) -> Vec<u8> {
    [name.as_bytes(), &[0u8; 32]].concat()[..32].to_vec()
}

fn fresh(name: &str) -> (Device, Arc<Key>) {
    let key = Arc::new(Key(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
    (Device::open(account(name), key.clone(), vec![ROOM_KIND], vec![]).unwrap(), key)
}

fn records_json(device: &Device) -> Value {
    device.take_changes();
    let mut records: Vec<_> = device.provider().records().into_iter().collect();
    records.sort();
    Value::Array(records.into_iter().map(|(key, value)| json!({ "key": hex::encode(key), "value": hex::encode(value) })).collect())
}

fn records_of(value: &Value) -> Vec<Record> {
    value
        .as_array()
        .unwrap()
        .iter()
        .map(|r| Record { key: hex::decode(r["key"].as_str().unwrap()).unwrap(), value: hex::decode(r["value"].as_str().unwrap()).unwrap() })
        .collect()
}

fn bytes(value: &Value) -> Vec<u8> {
    hex::decode(value.as_str().unwrap()).unwrap()
}

fn open(value: &Value, name: &str) -> Device {
    let signer: SignatureKeyPair = serde_json::from_value(value["signer"].clone()).unwrap();
    Device::open(account(name), Arc::new(Key(signer)), vec![ROOM_KIND], records_of(&value["records"])).unwrap()
}

fn member(key: &Key, device: &Device) -> Value {
    json!({
        "signer": serde_json::to_value(&key.0).unwrap(),
        "records": records_json(device),
    })
}

#[test]
#[ignore]
fn write_storage_golden() {
    let (alice, alice_key) = fresh("alice");
    let (bob, bob_key) = fresh("bob");
    let (dave, _) = fresh("dave");
    let room = vec![GroupExtension { kind: ROOM_KIND, data: b"room".to_vec() }];
    let path_update = CommitIntent { update_path: true, ..Default::default() };

    alice.create_group(GROUP.to_vec(), room.clone()).unwrap();
    let add = vec![bob.key_packages(1).unwrap().key_packages.remove(0)];
    let first = alice.commit(GROUP.to_vec(), CommitIntent { add, ..Default::default() }, vec![]).unwrap();
    alice.process(GROUP.to_vec(), 1, first.commit, &Anyone).unwrap();
    bob.join(first.welcome.unwrap(), 1, &Anyone).unwrap();

    let published = alice.key_packages(1).unwrap().key_packages.remove(0);
    dave.create_group(OTHER_GROUP.to_vec(), room).unwrap();
    let invite = dave
        .commit(OTHER_GROUP.to_vec(), CommitIntent { add: vec![published], ..Default::default() }, vec![])
        .unwrap();

    alice.commit(GROUP.to_vec(), path_update.clone(), vec![1, 2, 3, 4]).unwrap();
    let winner = bob.commit(GROUP.to_vec(), path_update, vec![5, 6, 7, 8]).unwrap();
    bob.process(GROUP.to_vec(), 2, winner.commit.clone(), &Anyone).unwrap();

    let golden = json!({
        "openmls": "0.9.2",
        "group_id": hex::encode(GROUP),
        "alice": member(&alice_key, &alice),
        "bob": member(&bob_key, &bob),
        "winning_commit": hex::encode(winner.commit),
        "welcome_to_published_key_package": hex::encode(invite.welcome.unwrap()),
    });
    std::fs::write(path(), serde_json::to_string_pretty(&golden).unwrap() + "\n").unwrap();
}

#[test]
fn a_state_written_by_openmls_0_9_2_opens_and_keeps_working() {
    let golden: Value = serde_json::from_str(&std::fs::read_to_string(path()).unwrap()).unwrap();
    let group_id = bytes(&golden["group_id"]);
    let alice = open(&golden["alice"], "alice");
    let bob = open(&golden["bob"], "bob");

    assert_eq!(alice.epoch(group_id.clone()).unwrap(), 1);
    assert_eq!(alice.members(group_id.clone()).unwrap().len(), 2);
    assert!(alice.commit_tag(group_id.clone()).is_some(), "the pending commit and its tag are in the file");

    let processed = alice.process(group_id.clone(), 2, bytes(&golden["winning_commit"]), &Anyone).unwrap();
    assert_eq!(processed, Processed::Commit { outcome: Settled::Merged, lost_own_commit: true });
    assert_eq!(alice.epoch(group_id.clone()).unwrap(), 2);
    assert!(alice.commit_tag(group_id.clone()).is_none());

    let sent = alice.send(group_id.clone(), b"after the upgrade".to_vec(), None).unwrap();
    assert_eq!(sent.epoch, 2);
    assert!(matches!(
        bob.process(group_id, 3, sent.wire, &Anyone).unwrap(),
        Processed::Application { plaintext, .. } if plaintext == b"after the upgrade"
    ));
}

#[test]
fn a_key_package_private_key_stored_by_openmls_0_9_2_opens_a_welcome() {
    let golden: Value = serde_json::from_str(&std::fs::read_to_string(path()).unwrap()).unwrap();
    let alice = open(&golden["alice"], "alice");
    let joined = alice.join(bytes(&golden["welcome_to_published_key_package"]), 0, &Anyone).unwrap();
    assert_eq!(joined, OTHER_GROUP.to_vec());
    assert_eq!(alice.members(joined).unwrap().len(), 2);
}
