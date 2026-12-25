use std::sync::Arc;
use std::time::Instant;

use fresence_mls::device::*;
use fresence_mls::group::Verdict;
use fresence_mls::openmls::prelude::*;
use fresence_mls::refusal::Refusal;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer as _;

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

struct Anyone;

impl Rules for Anyone {
    fn commit(&self, _: &CommitView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }

    fn welcome(&self, _: &WelcomeView) -> Result<Verdict, MlsError> {
        Ok(Verdict::Accept)
    }
}

fn peer(index: usize) -> Device {
    let account = [format!("p{index}").as_bytes(), &[0u8; 32]].concat()[..32].to_vec();
    let key = Arc::new(TestKey(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
    Device::open(account, key, vec![ROOM_KIND], vec![]).unwrap()
}

fn room() -> Vec<GroupExtension> {
    vec![GroupExtension { kind: ROOM_KIND, data: vec![1u8; 200] }]
}

fn changes_bytes(changes: &Changes) -> usize {
    changes.put.iter().map(|record| record.key.len() + record.value.len()).sum::<usize>()
        + changes.deleted.iter().map(Vec::len).sum::<usize>()
}

fn key_package(device: &Device) -> Vec<u8> {
    device.key_packages(1).unwrap().key_packages.remove(0)
}

fn group_with(owner: &Device, others: &[Device], group_id: &[u8]) -> Commit {
    owner.create_group(group_id.to_vec(), room()).unwrap();
    let add = others.iter().map(key_package).collect();
    let commit = owner.commit(group_id.to_vec(), CommitIntent { add, ..Default::default() }, vec![]).unwrap();
    owner.process(group_id.to_vec(), 1, commit.commit.clone(), &Anyone).unwrap();
    commit
}

fn gid(n: u8) -> Vec<u8> {
    vec![n; 32]
}

fn ms(start: Instant) -> f64 {
    start.elapsed().as_secs_f64() * 1000.0
}

#[test]
#[ignore]
fn commit_and_welcome_sizes() {
    for leaves in [2usize, 20, 100, 500] {
        let owner = peer(0);
        let others: Vec<Device> = (1..leaves).map(peer).collect();
        let started = Instant::now();
        let bulk = group_with(&owner, &others, &gid(1));
        println!(
            "leaves={leaves} bulk_add commit={} welcome={} changes={} took_ms={:.1}",
            bulk.commit.len(),
            bulk.welcome.as_ref().map_or(0, Vec::len),
            changes_bytes(&bulk.changes),
            ms(started)
        );
        let id = gid(1);
        let newcomer = peer(10_000);
        let add = owner.commit(id.clone(), CommitIntent { add: vec![key_package(&newcomer)], update_path: true, ..Default::default() }, vec![]).unwrap();
        println!(
            "leaves={leaves} add_one commit={} welcome={} changes={}",
            add.commit.len(),
            add.welcome.as_ref().map_or(0, Vec::len),
            changes_bytes(&add.changes)
        );
        owner.process(id.clone(), 2, add.commit, &Anyone).unwrap();
        let update = owner.commit(id.clone(), CommitIntent { update_path: true, ..Default::default() }, vec![]).unwrap();
        println!("leaves={leaves} path_update commit={}", update.commit.len());
        owner.process(id.clone(), 3, update.commit, &Anyone).unwrap();
        let removes = |count: u32| CommitIntent { remove: (1..=count.min(leaves as u32 - 1)).collect(), ..Default::default() };
        let one = owner.commit(id.clone(), removes(1), vec![]).unwrap();
        println!("leaves={leaves} remove_one commit={}", one.commit.len());
        owner.process(id.clone(), 4, one.commit, &Anyone).unwrap();
        if leaves > 12 {
            let ten = owner
                .commit(id.clone(), CommitIntent { remove: (2..12).collect(), ..Default::default() }, vec![])
                .unwrap();
            println!("leaves={leaves} remove_ten commit={}", ten.commit.len());
            owner.process(id.clone(), 5, ten.commit, &Anyone).unwrap();
        }
        if leaves == 20 {
            let ten_new: Vec<Device> = (20_000..20_010).map(peer).collect();
            let add = ten_new.iter().map(key_package).collect();
            let many = owner.commit(id.clone(), CommitIntent { add, update_path: true, ..Default::default() }, vec![]).unwrap();
            println!(
                "leaves={leaves} add_ten_devices_of_one_account commit={} welcome={}",
                many.commit.len(),
                many.welcome.as_ref().map_or(0, Vec::len)
            );
        }
    }
}

#[test]
#[ignore]
fn application_message_sizes() {
    let owner = peer(0);
    let others: Vec<Device> = (1..20).map(peer).collect();
    group_with(&owner, &others, &gid(1));
    for size in [0usize, 100, 1024, 4096, 16 * 1024, 64 * 1024, 200 * 1024] {
        let sent = owner.send(gid(1), vec![7u8; size], None).unwrap();
        println!(
            "plaintext={size} wire={} overhead={} changes={}",
            sent.wire.len(),
            sent.wire.len() - size,
            changes_bytes(&sent.changes)
        );
    }
    let started = Instant::now();
    let mut generation_changes = 0;
    for _ in 0..2000 {
        generation_changes += changes_bytes(&owner.send(gid(1), vec![7u8; 200], None).unwrap().changes);
    }
    println!("2000 sends of 200 B took_ms={:.1} changes_bytes_total={generation_changes}", ms(started));
}

#[test]
#[ignore]
fn per_call_time_against_group_count() {
    let alice = peer(0);
    let others: Vec<Device> = (1..20).map(peer).collect();
    for groups in [1u8, 10, 30] {
        for n in 1..=groups {
            if alice.epoch(gid(n)).is_ok() {
                continue;
            }
            let commit = group_with(&alice, &others, &gid(n));
            for other in &others {
                other.join(commit.welcome.clone().unwrap(), 0, &Anyone).unwrap();
            }
        }
        let id = gid(groups);
        let mut send = vec![];
        let mut process = vec![];
        let mut send_changes = 0;
        for round in 0..30 {
            let started = Instant::now();
            let sent = alice.send(id.clone(), vec![5u8; 200], None).unwrap();
            send.push(ms(started));
            send_changes = changes_bytes(&sent.changes);
            let wire = others[0].send(id.clone(), vec![6u8; 200], None).unwrap().wire;
            let started = Instant::now();
            alice.process(id.clone(), 10 + round, wire, &Anyone).unwrap();
            process.push(ms(started));
        }
        let commit = others[1].commit(id.clone(), CommitIntent { update_path: true, ..Default::default() }, vec![]).unwrap();
        let started = Instant::now();
        alice.process(id.clone(), 100, commit.commit, &Anyone).unwrap();
        let commit_ms = ms(started);
        send.sort_by(f64::total_cmp);
        process.sort_by(f64::total_cmp);
        println!(
            "groups={groups} send_median_ms={:.2} send_max_ms={:.2} process_median_ms={:.2} process_max_ms={:.2} commit_process_ms={:.2} send_changes_bytes={send_changes} state_records={}",
            send[15],
            send[29],
            process[15],
            process[29],
            commit_ms,
            alice.provider().records().len()
        );
    }
}

#[test]
#[ignore]
fn catch_up_replay_of_a_room() {
    let epochs: u64 = std::env::var("EPOCHS").ok().and_then(|v| v.parse().ok()).unwrap_or(200);
    let per_epoch: usize = std::env::var("MESSAGES").ok().and_then(|v| v.parse().ok()).unwrap_or(30);
    let members: Vec<Device> = (0..20).map(peer).collect();
    let late = peer(99);
    let id = gid(1);
    let first = group_with(&members[0], &members[1..], &id);
    for member in &members[1..] {
        member.join(first.welcome.clone().unwrap(), 0, &Anyone).unwrap();
    }
    let join = members[0].commit(id.clone(), CommitIntent { add: vec![key_package(&late)], ..Default::default() }, vec![]).unwrap();
    let mut log: Vec<Vec<u8>> = vec![join.commit.clone()];
    members[0].process(id.clone(), 2, join.commit.clone(), &Anyone).unwrap();
    for member in &members[1..] {
        member.process(id.clone(), 2, join.commit.clone(), &Anyone).unwrap();
    }
    late.join(join.welcome.clone().unwrap(), 2, &Anyone).unwrap();
    let mut seq = 3;
    for epoch in 0..epochs {
        for message in 0..per_epoch {
            let sender = &members[(epoch as usize + message) % 20];
            log.push(sender.send(id.clone(), vec![3u8; 200], None).unwrap().wire);
        }
        let committer = &members[(epoch as usize * 7) % 20];
        let commit = committer.commit(id.clone(), CommitIntent { update_path: true, ..Default::default() }, vec![]).unwrap().commit;
        for member in &members {
            member.process(id.clone(), seq, commit.clone(), &Anyone).unwrap();
        }
        seq += 1;
        log.push(commit);
    }
    let bytes: usize = log.iter().map(Vec::len).sum();
    let late = {
        let mut late = late;
        let _ = &mut late;
        late
    };
    let started = Instant::now();
    let mut changes = 0;
    for (i, entry) in log.iter().skip(1).enumerate() {
        let _ = i;
        let result = late.process(id.clone(), 3 + i as u64, entry.clone(), &Anyone).unwrap();
        let _ = result;
        changes += changes_bytes(&late.take_changes());
    }
    println!(
        "replay epochs={epochs} messages_per_epoch={per_epoch} entries={} log_bytes={bytes} took_ms={:.0} per_entry_ms={:.3} changes_bytes_total={changes} final_state_bytes={}",
        log.len(),
        ms(started),
        ms(started) / log.len() as f64,
        late.provider().records().iter().map(|(k, v)| k.len() + v.len()).sum::<usize>()
    );
    let _ = Refusal::PolicyMismatch;
}

#[test]
#[ignore]
fn forward_jump_after_skipped_messages() {
    for skipped in [500usize, 1000, 1001, 2000, 5000, 20_000] {
        let owner = peer(0);
        let bob = peer(1);
        let commit = group_with(&owner, std::slice::from_ref(&bob), &gid(1));
        bob.join(commit.welcome.unwrap(), 0, &Anyone).unwrap();
        let mut last = vec![];
        for _ in 0..=skipped {
            last = owner.send(gid(1), vec![1u8; 200], None).unwrap().wire;
        }
        let started = Instant::now();
        let result = bob.process(gid(1), 1, last, &Anyone);
        println!("skipped={skipped} ok={} took_ms={:.2}", result.is_ok(), ms(started));
    }
}
