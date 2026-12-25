use std::collections::{BTreeSet, HashMap};
use std::sync::Arc;

use fresence_mls::device::*;
use fresence_mls::group::Verdict;
use fresence_mls::openmls::prelude::*;
use fresence_mls::refusal::Refusal;
use fresence_mls::CIPHERSUITE;
use openmls_basic_credential::SignatureKeyPair;
use openmls_traits::signatures::Signer as _;
use tls_codec::Serialize as _;

const ROOM_KIND: u16 = 0xF000;
const GROUP: [u8; 32] = [7u8; 32];
const CAP: usize = 5;
const GOOD: usize = 7;
const EVIL: usize = 2;
const EVIL_PREFIX: &[u8] = b"evil";

struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }

    fn chance(&mut self, percent: u64) -> bool {
        self.next() % 100 < percent
    }

    fn take(&mut self, pool: &mut Vec<usize>) -> usize {
        let at = self.below(pool.len());
        pool.swap_remove(at)
    }
}

struct TestKey(SignatureKeyPair);

impl DeviceKey for TestKey {
    fn public_key(&self) -> Result<Vec<u8>, MlsError> {
        Ok(self.0.public().to_vec())
    }

    fn sign(&self, payload: Vec<u8>) -> Result<Option<Vec<u8>>, MlsError> {
        Ok(self.0.sign(&payload).ok())
    }
}

/// The rule table of the model room: only Add and Remove proposals, no banned
/// account, at most CAP members, a path leaf of the committer's own account.
struct Table;

impl Rules for Table {
    fn commit(&self, commit: &CommitView) -> Result<Verdict, MlsError> {
        let mut adds = 0;
        let mut removed = BTreeSet::new();
        for proposal in &commit.proposals {
            match &proposal.kind {
                ProposalKind::Add { .. } => adds += 1,
                ProposalKind::Remove { leaf } => {
                    if !commit.members.iter().any(|member| member.index == *leaf) {
                        return Ok(Verdict::Refuse { code: Refusal::UnknownDevice });
                    }
                    removed.insert(*leaf);
                }
                _ => return Ok(Verdict::Refuse { code: Refusal::ProposalNotAllowed }),
            }
        }
        let banned = commit.proposals.iter().any(|proposal| {
            matches!(&proposal.kind, ProposalKind::Add { account, .. } if account.starts_with(EVIL_PREFIX))
        });
        if banned {
            return Ok(Verdict::Refuse { code: Refusal::BannedAccount });
        }
        if let (Some(leaf), Some(committer)) = (&commit.path_leaf, commit.committer) {
            let own = commit.members.iter().find(|member| member.index == committer);
            if own.map(|member| &member.account) != Some(&leaf.account) {
                return Ok(Verdict::Refuse { code: Refusal::AuthorNotAllowed });
            }
        }
        if commit.members.len() + adds - removed.len() > CAP {
            return Ok(Verdict::Refuse { code: Refusal::InvariantBroken });
        }
        Ok(Verdict::Accept)
    }

    fn welcome(&self, welcome: &WelcomeView) -> Result<Verdict, MlsError> {
        let signed = welcome.members.iter().any(|member| member.index == welcome.signer.index);
        let banned = welcome.members.iter().any(|member| member.account.starts_with(EVIL_PREFIX));
        if !signed || banned || welcome.members.len() > CAP {
            return Ok(Verdict::Refuse { code: Refusal::InvariantBroken });
        }
        Ok(Verdict::Accept)
    }
}

struct Peer {
    account: Vec<u8>,
    key: Arc<TestKey>,
    device: Device,
    stored: Vec<Record>,
    member: bool,
    next: u64,
    pending: bool,
    leaving: bool,
}

impl Peer {
    fn new(name: String) -> Self {
        let account = [name.as_bytes(), &[0u8; 32]].concat()[..32].to_vec();
        let key = Arc::new(TestKey(SignatureKeyPair::new(CIPHERSUITE.signature_algorithm()).unwrap()));
        let device = Device::open(account.clone(), key.clone(), vec![ROOM_KIND], vec![]).unwrap();
        Self { account, key, device, stored: vec![], member: false, next: 0, pending: false, leaving: false }
    }

    fn persist(&mut self) {
        let changes = self.device.take_changes();
        self.write(changes);
    }

    fn write(&mut self, changes: Changes) {
        self.stored.retain(|record| {
            !changes.deleted.contains(&record.key) && !changes.put.iter().any(|put| put.key == record.key)
        });
        self.stored.extend(changes.put);
    }

    fn reopen(&mut self) {
        self.device = Device::open(self.account.clone(), self.key.clone(), vec![ROOM_KIND], self.stored.clone()).unwrap();
    }

    fn is_evil(&self) -> bool {
        self.account.starts_with(EVIL_PREFIX)
    }
}

#[derive(Clone)]
enum Kind {
    App { sender: usize, plaintext: Vec<u8> },
    Proposal { sender: usize },
    Commit { committer: usize, tag: Vec<u8>, refused: Option<Refusal>, removed: Vec<usize> },
}

#[derive(Clone)]
struct Entry {
    wire: Vec<u8>,
    epoch: u64,
    kind: Kind,
}

struct World {
    seed: u64,
    step: usize,
    rng: Rng,
    peers: Vec<Peer>,
    log: Vec<Entry>,
    head: u64,
    model: HashMap<u64, BTreeSet<usize>>,
    tally: HashMap<String, usize>,
}

impl World {
    fn new(seed: u64) -> Self {
        let mut peers: Vec<Peer> = (0..GOOD).map(|i| Peer::new(format!("peer-{i}"))).collect();
        peers.extend((0..EVIL).map(|i| Peer::new(format!("evil-{i}"))));
        let mut world = Self { seed, step: 0, rng: Rng(seed), peers, log: vec![], head: 0, model: HashMap::new(), tally: HashMap::new() };
        world.peers[0].device.create_group(GROUP.to_vec(), vec![GroupExtension { kind: ROOM_KIND, data: b"room".to_vec() }]).unwrap();
        world.peers[0].persist();
        world.peers[0].member = true;
        world.peers[0].next = 1;
        world.model.insert(0, BTreeSet::from([0]));
        world
    }

    fn fail(&self, message: String) -> ! {
        panic!("random_ops seed={} step={}: {message}", self.seed, self.step)
    }

    fn gid() -> Vec<u8> {
        GROUP.to_vec()
    }

    fn peer_of(&self, account: &[u8]) -> usize {
        self.peers.iter().position(|peer| peer.account == account).expect("known account")
    }

    fn members_of(&self, d: usize) -> Vec<Leaf> {
        self.peers[d].device.members(Self::gid()).unwrap_or_else(|e| self.fail(format!("members of {d}: {e:?}")))
    }

    fn actors(&self) -> Vec<usize> {
        (0..self.peers.len()).filter(|i| self.peers[*i].member).collect()
    }

    fn catch_up(&mut self, d: usize) {
        while self.peers[d].member && self.peers[d].next <= self.log.len() as u64 {
            let seq = self.peers[d].next;
            self.deliver(d, seq, true);
        }
    }

    fn deliver(&mut self, d: usize, seq: u64, durable: bool) {
        let entry = self.log[seq as usize - 1].clone();
        let before = match self.peers[d].device.epoch(Self::gid()) {
            Ok(epoch) => epoch,
            Err(e) => self.fail(format!("epoch of {d} before seq {seq}: {e:?}")),
        };
        let processed = match self.peers[d].device.process(Self::gid(), seq, entry.wire.clone(), &Table) {
            Ok(processed) => processed,
            Err(e) => self.fail(format!("device {d} process seq {seq} at epoch {before}: {e:?}")),
        };
        let pending = self.peers[d].pending;
        let name = format!("{processed:?}");
        let name = name.split(|c: char| c == ' ' || c == '{').next().unwrap().to_string();
        let lost = matches!(processed, Processed::Commit { lost_own_commit: true, .. });
        *self.tally.entry(if lost { "CommitLostOwn".to_string() } else { name }).or_insert(0) += 1;
        println!("  deliver {d} seq {seq} durable {durable} epoch {before}/{} -> {processed:?}", entry.epoch);
        let ok = match &entry.kind {
            Kind::App { sender, plaintext } => {
                if entry.epoch < before {
                    processed == Processed::EpochTooOld
                } else if entry.epoch > before {
                    false
                } else {
                    match &processed {
                        Processed::Application { plaintext: got, .. } => *sender != d && got == plaintext,
                        Processed::OwnMessage { plaintext: got, .. } => {
                            *sender == d && got.as_ref().is_none_or(|got| got == plaintext)
                        }
                        _ => false,
                    }
                }
            }
            Kind::Proposal { sender } => {
                if entry.epoch < before {
                    processed == Processed::EpochTooOld
                } else if entry.epoch > before {
                    false
                } else {
                    match &processed {
                        Processed::Proposal { .. } => *sender != d,
                        Processed::OwnProposal { .. } => *sender == d,
                        _ => false,
                    }
                }
            }
            Kind::Commit { committer, tag, refused, removed } => {
                if entry.epoch != before {
                    false
                } else if let Some(code) = refused {
                    processed == Processed::Refused { code: *code }
                } else if *committer == d {
                    matches!(&processed, Processed::OwnCommitMerged { tag: merged, .. } if merged == tag)
                } else {
                    match &processed {
                        Processed::Commit { outcome, lost_own_commit } => {
                            *lost_own_commit == pending && (*outcome == Settled::SelfRemoved) == removed.contains(&d)
                        }
                        _ => false,
                    }
                }
            }
        };
        if !ok {
            self.fail(format!("device {d} at epoch {before} got {processed:?} for seq {seq} (entry epoch {}, pending {pending})", entry.epoch));
        }
        if !durable {
            self.peers[d].reopen();
            return;
        }
        let removed_self = matches!(processed, Processed::Commit { outcome: Settled::SelfRemoved, .. });
        let skipped = matches!(
            processed,
            Processed::EpochTooOld | Processed::FarFuture | Processed::Refused { .. } | Processed::Diverged { .. }
        );
        if skipped {
            if let Err(e) = self.peers[d].device.skip(Self::gid(), seq) {
                self.fail(format!("skip {seq} on {d}: {e:?}"));
            }
        }
        if let (Kind::Commit { committer, .. }, Processed::Refused { .. }) = (&entry.kind, &processed) {
            if *committer == d {
                if let Err(e) = self.peers[d].device.clear_pending_commit(Self::gid()) {
                    self.fail(format!("clear pending of {d}: {e:?}"));
                }
                self.peers[d].pending = false;
            }
        }
        if matches!(processed, Processed::OwnCommitMerged { .. } | Processed::Commit { .. }) {
            self.peers[d].pending = false;
            self.peers[d].leaving = false;
        }
        if removed_self {
            self.peers[d].member = false;
        }
        self.peers[d].next = seq + 1;
        self.peers[d].persist();
    }

    fn step(&mut self) {
        self.step += 1;
        let actors = self.actors();
        let d = actors[self.rng.below(actors.len())];
        let roll = self.rng.below(100);
        println!("step {} peer {d} roll {roll}", self.step);
        match roll {
            0..=24 => self.send(d),
            25..=59 => self.commit(d),
            60..=66 => self.leave(d),
            67..=76 => {
                self.peers[d].persist();
                self.peers[d].reopen();
            }
            77..=91 => self.catch_up(d),
            92..=95 => self.catch_up_part(d),
            _ => self.lost_process_write(d),
        }
        self.check();
    }

    fn catch_up_part(&mut self, d: usize) {
        let n = 1 + self.rng.below(3);
        for _ in 0..n {
            if self.peers[d].member && self.peers[d].next <= self.log.len() as u64 {
                let seq = self.peers[d].next;
                self.deliver(d, seq, true);
            }
        }
    }

    fn lost_process_write(&mut self, d: usize) {
        if self.peers[d].next <= self.log.len() as u64 {
            let seq = self.peers[d].next;
            self.deliver(d, seq, false);
        }
    }

    fn ready_to_act(&mut self, d: usize) -> bool {
        if self.rng.chance(70) || self.peers[d].pending {
            self.catch_up(d);
        }
        self.peers[d].member && !self.peers[d].pending
    }

    fn has_left(&self, d: usize) -> bool {
        self.peers[d].leaving || !self.peers[d].device.pending_proposals(Self::gid()).unwrap().is_empty()
    }

    fn send(&mut self, d: usize) {
        if !self.ready_to_act(d) || self.has_left(d) {
            return;
        }
        let plaintext = format!("m{}-{}", self.seed, self.step).into_bytes();
        let sent = match self.peers[d].device.send(Self::gid(), plaintext.clone(), None) {
            Ok(sent) => sent,
            Err(e) => self.fail(format!("send on {d}: {e:?}")),
        };
        let branch = self.rng.below(100);
        println!("  send by {d} branch {branch} at log {} epoch {}", self.log.len(), sent.epoch);
        match branch {
            0..=4 => self.peers[d].reopen(),
            5..=9 => self.peers[d].write(sent.changes.clone()),
            _ => {
                self.peers[d].write(sent.changes.clone());
                self.log.push(Entry { wire: sent.wire, epoch: sent.epoch, kind: Kind::App { sender: d, plaintext } });
            }
        }
    }

    fn leave(&mut self, d: usize) {
        if !self.ready_to_act(d) || self.model[&self.head].len() < 2 {
            return;
        }
        let sent = match self.peers[d].device.propose_leave(Self::gid()) {
            Ok(sent) => sent,
            Err(e) => self.fail(format!("leave on {d}: {e:?}")),
        };
        match self.rng.below(100) {
            0..=4 => self.peers[d].reopen(),
            5..=9 => {
                self.peers[d].write(sent.changes.clone());
                self.peers[d].leaving = true;
            }
            _ => {
                self.peers[d].write(sent.changes.clone());
                self.peers[d].leaving = true;
                self.log.push(Entry { wire: sent.wire, epoch: sent.epoch, kind: Kind::Proposal { sender: d } });
            }
        }
    }

    fn commit(&mut self, d: usize) {
        if !self.ready_to_act(d) {
            return;
        }
        let members = self.members_of(d);
        let own_account = self.peers[d].account.clone();
        let pending_leaves: Vec<u32> = match self.peers[d].device.pending_proposals(Self::gid()) {
            Ok(proposals) => proposals
                .into_iter()
                .filter_map(|p| match p.kind {
                    ProposalKind::Remove { leaf } => Some(leaf),
                    _ => None,
                })
                .collect(),
            Err(e) => self.fail(format!("pending proposals of {d}: {e:?}")),
        };
        let own_leaf = members.iter().find(|m| m.account == own_account).unwrap().index;
        let pending_leaves: Vec<u32> = pending_leaves.into_iter().filter(|leaf| *leaf != own_leaf).collect();
        let mut candidates: Vec<usize> = (0..self.peers.len())
            .filter(|i| !self.peers[*i].member && !members.iter().any(|m| m.account == self.peers[*i].account))
            .collect();
        let mut removable: Vec<usize> = members
            .iter()
            .filter(|m| m.account != own_account && !pending_leaves.contains(&m.index))
            .map(|m| self.peers[..].iter().position(|p| p.account == m.account).unwrap())
            .collect();
        let lone = members.len() == 1;
        let mut added = vec![];
        let want_adds = if lone { 1 + self.rng.below(2) } else { self.rng.below(3).saturating_sub(1) };
        for _ in 0..want_adds {
            if candidates.is_empty() {
                break;
            }
            if lone {
                let good: Vec<usize> = candidates.iter().copied().filter(|i| !self.peers[*i].is_evil()).collect();
                let pick = good[self.rng.below(good.len())];
                candidates.retain(|i| *i != pick);
                added.push(pick);
            } else {
                added.push(self.rng.take(&mut candidates));
            }
        }
        let mut removes = vec![];
        if !lone && self.rng.chance(25) {
            for _ in 0..1 + self.rng.below(2) {
                if removable.is_empty() {
                    break;
                }
                removes.push(self.rng.take(&mut removable));
            }
        }
        let extensions = (!lone && self.rng.chance(5)).then(|| vec![GroupExtension { kind: ROOM_KIND, data: b"changed".to_vec() }]);
        let remove_leaves: Vec<u32> = removes
            .iter()
            .map(|r| members.iter().find(|m| m.account == self.peers[*r].account).unwrap().index)
            .collect();
        let update_path = self.rng.chance(40) || (added.is_empty() && removes.is_empty() && extensions.is_none() && pending_leaves.is_empty());

        let all_removed: BTreeSet<u32> = remove_leaves.iter().chain(pending_leaves.iter()).copied().collect();
        let expected = if extensions.is_some() {
            Some(Refusal::ProposalNotAllowed)
        } else if added.iter().any(|i| self.peers[*i].is_evil()) {
            Some(Refusal::BannedAccount)
        } else if members.len() + added.len() - all_removed.len() > CAP {
            Some(Refusal::InvariantBroken)
        } else {
            None
        };
        if expected.is_some() && self.peers.iter().any(|p| p.pending) {
            return;
        }
        println!(
            "  commit by {d}: add {added:?} remove {removes:?} leavers {pending_leaves:?} ext {} path {update_path} expected {expected:?}",
            extensions.is_some()
        );

        let mut key_packages = vec![];
        for j in &added {
            let packages = match self.peers[*j].device.key_packages(1) {
                Ok(packages) => packages,
                Err(e) => self.fail(format!("key package of {j}: {e:?}")),
            };
            self.peers[*j].write(packages.changes.clone());
            key_packages.push(packages.key_packages.into_iter().next().unwrap());
        }
        let epoch = match self.peers[d].device.epoch(Self::gid()) {
            Ok(epoch) => epoch,
            Err(e) => self.fail(format!("epoch of {d}: {e:?}")),
        };
        let tag = (self.step as u32).to_be_bytes().to_vec();
        let intent = CommitIntent { add: key_packages, remove: remove_leaves, extensions, update_path };
        let commit = match self.peers[d].device.commit(Self::gid(), intent, tag.clone()) {
            Ok(commit) => commit,
            Err(e) => self.fail(format!("commit on {d}: {e:?}")),
        };
        if self.rng.chance(6) {
            self.peers[d].reopen();
            return;
        }
        self.peers[d].write(commit.changes.clone());
        self.peers[d].pending = true;
        let landed = epoch == self.head;
        if landed {
            let removed: Vec<usize> = members
                .iter()
                .filter(|m| all_removed.contains(&m.index))
                .map(|m| self.peer_of(&m.account))
                .collect();
            self.log.push(Entry {
                wire: commit.commit.clone(),
                epoch,
                kind: Kind::Commit { committer: d, tag, refused: expected, removed: removed.clone() },
            });
            if expected.is_none() {
                let mut next = self.model[&epoch].clone();
                for r in &removed {
                    next.remove(r);
                }
                next.extend(added.iter().copied());
                self.head = epoch + 1;
                self.model.insert(self.head, next);
                let seq = self.log.len() as u64;
                if let Some(welcome) = &commit.welcome {
                    for j in &added {
                        if let Err(e) = self.peers[*j].device.join(welcome.clone(), seq, &Table) {
                            self.fail(format!("join of {j} at seq {seq}: {e:?}"));
                        }
                        self.peers[*j].persist();
                        self.peers[*j].member = true;
                        self.peers[*j].pending = false;
                        self.peers[*j].next = seq + 1;
                    }
                }
            } else {
                for i in self.actors() {
                    self.catch_up(i);
                }
                return;
            }
        }
        if self.rng.chance(70) {
            if landed {
                self.catch_up(d);
            } else {
                if let Err(e) = self.peers[d].device.clear_pending_commit(Self::gid()) {
                    self.fail(format!("clear pending of {d}: {e:?}"));
                }
                self.peers[d].persist();
                self.peers[d].pending = false;
            }
        }
    }

    fn check(&self) {
        let mut by_epoch: HashMap<u64, (Vec<u8>, Vec<u8>)> = HashMap::new();
        for (i, peer) in self.peers.iter().enumerate() {
            if !peer.member {
                if peer.device.epoch(Self::gid()).is_ok() {
                    self.fail(format!("device {i} left the room but still holds the group"));
                }
                continue;
            }
            let epoch = peer.device.epoch(Self::gid()).unwrap_or_else(|e| self.fail(format!("epoch of {i}: {e:?}")));
            let Some(expected) = self.model.get(&epoch) else {
                self.fail(format!("device {i} is at epoch {epoch}, the log never reached it (head {})", self.head))
            };
            let members = self.members_of(i);
            let accounts: BTreeSet<usize> = members.iter().map(|m| self.peer_of(&m.account)).collect();
            if &accounts != expected {
                self.fail(format!("device {i} at epoch {epoch} has members {accounts:?}, the log gives {expected:?}"));
            }
            if members.len() > CAP || members.iter().any(|m| m.account.starts_with(EVIL_PREFIX)) {
                self.fail(format!("device {i} at epoch {epoch} merged a commit the rule table refuses: {accounts:?}"));
            }
            for member in &members {
                if member.key != self.peers[self.peer_of(&member.account)].key.0.public() {
                    self.fail(format!("device {i} holds a wrong key for {}", self.peer_of(&member.account)));
                }
            }
            let group = MlsGroup::load(peer.device.provider().storage(), &GroupId::from_slice(&GROUP)).unwrap().unwrap();
            let state = (group.export_ratchet_tree().tls_serialize_detached().unwrap(), group.epoch_authenticator().as_slice().to_vec());
            match by_epoch.get(&epoch) {
                Some(seen) if *seen != state => self.fail(format!("device {i} disagrees on the tree or transcript hash at epoch {epoch}")),
                _ => {
                    by_epoch.insert(epoch, state);
                }
            }
            if peer.device.cursor(Self::gid()) != Some(peer.next - 1) {
                self.fail(format!("device {i} cursor {:?}, expected {}", peer.device.cursor(Self::gid()), peer.next - 1));
            }
        }
    }

    fn finish(&mut self) {
        for i in 0..self.peers.len() {
            self.catch_up(i);
        }
        self.step += 1;
        self.check();
        for (i, peer) in self.peers.iter().enumerate() {
            if peer.pending {
                self.fail(format!("device {i} still has a pending commit after the drain"));
            }
            if peer.member && peer.device.epoch(Self::gid()).unwrap() != self.head {
                self.fail(format!("device {i} did not reach head epoch {}", self.head));
            }
        }
        let live: BTreeSet<usize> = self.actors().into_iter().collect();
        if live != self.model[&self.head] {
            self.fail(format!("devices holding the group {live:?}, the log says {:?}", self.model[&self.head]));
        }
    }
}

fn env_number(name: &str, default: u64) -> u64 {
    std::env::var(name).ok().and_then(|value| value.parse().ok()).unwrap_or(default)
}

#[test]
#[ignore]
fn random_ops() {
    let steps = env_number("RANDOM_OPS_STEPS", 80);
    let seeds: Vec<u64> = match std::env::var("RANDOM_OPS_SEED").ok().and_then(|value| value.parse().ok()) {
        Some(seed) => vec![seed],
        None => (1..=env_number("RANDOM_OPS_SEEDS", 100)).collect(),
    };
    let mut total: HashMap<String, usize> = HashMap::new();
    let many = seeds.len() >= 20;
    for seed in seeds {
        println!("random_ops seed={seed}");
        let mut world = World::new(seed);
        for _ in 0..steps {
            world.step();
        }
        world.finish();
        println!("random_ops seed={seed} epochs={} log={}", world.head, world.log.len());
        for (name, count) in world.tally {
            *total.entry(name).or_insert(0usize) += count;
        }
    }
    println!("random_ops outcomes {total:?}");
    if many {
        for name in ["Refused", "CommitLostOwn", "OwnCommitMerged", "EpochTooOld", "Application", "Proposal"] {
            assert!(total.get(name).copied().unwrap_or(0) > 0, "no seed produced {name}");
        }
    }
}
