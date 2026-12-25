mod common;

use std::path::PathBuf;

use common::{join_request_mac, JOIN_REQUEST_LABEL};
use fresence_mls::hpke_rs::hpke_types::{AeadAlgorithm, KdfAlgorithm, KemAlgorithm};
use fresence_mls::hpke_rs::{Hpke, HpkePublicKey, Mode};
use fresence_mls::openmls::prelude::*;
use fresence_mls::pairing::{info, Direction, CHANNEL_ID_LEN, PSK_ID};
use hpke_rs_libcrux::HpkeLibcrux;
use serde_json::{json, Value};
use tls_codec::{Deserialize as _, Serialize as _, VLBytes};

const MLS10: u16 = 1;
const PUBLIC_MESSAGE: u16 = 1;
const PRIVATE_MESSAGE: u16 = 2;
const WELCOME: u16 = 3;
const GROUP_INFO: u16 = 4;
const KEY_PACKAGE: u16 = 5;
const APPLICATION: u8 = 1;
const PROPOSAL: u8 = 2;
const COMMIT: u8 = 3;
const SEND_MESSAGE: &str = "SendMessage";
const SEND_COMMIT: &str = "SendCommit";

fn dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../../protocol/tests/testdata/vectors/mls")
}

fn files() -> Vec<(&'static str, String)> {
    [("framing.json", framing()), ("join_request.json", join_request()), ("provision.json", provision()), ("epoch_tag.json", epoch_tag())]
        .into_iter()
        .map(|(name, value)| (name, serde_json::to_string_pretty(&value).unwrap() + "\n"))
        .collect()
}

#[test]
#[ignore]
fn write_vectors() {
    std::fs::create_dir_all(dir()).unwrap();
    for (name, text) in files() {
        std::fs::write(dir().join(name), text).unwrap();
    }
}

#[test]
fn written_vectors_match_the_crate() {
    for (name, text) in files() {
        let written = std::fs::read_to_string(dir().join(name)).unwrap();
        assert!(written == text, "{name} is stale: cargo test -- --ignored write_vectors");
    }
}

fn pattern(len: usize, seed: u8) -> Vec<u8> {
    (0..len).map(|i| (i as u8).wrapping_mul(7).wrapping_add(seed)).collect()
}

fn vl(bytes: &[u8]) -> Vec<u8> {
    VLBytes::new(bytes.to_vec()).tls_serialize_detached().unwrap()
}

fn private_message(version: u16, group_id: &[u8], epoch: u64, content_type: u8) -> Vec<u8> {
    let prefix = vl(group_id);
    private_message_with_prefix(version, &prefix[..prefix.len() - group_id.len()], group_id, epoch, content_type)
}

fn private_message_with_prefix(version: u16, prefix: &[u8], group_id: &[u8], epoch: u64, content_type: u8) -> Vec<u8> {
    [
        version.to_be_bytes().as_slice(),
        &PRIVATE_MESSAGE.to_be_bytes(),
        prefix,
        group_id,
        &epoch.to_be_bytes(),
        &[content_type],
        &vl(&[]),
        &vl(&pattern(4, 0x50)),
        &vl(&pattern(24, 0x60)),
    ]
    .concat()
}

fn other_wire_format(wire_format: u16) -> Vec<u8> {
    [MLS10.to_be_bytes().as_slice(), &wire_format.to_be_bytes(), &pattern(16, 0x70)].concat()
}

fn content_type_name(content_type: u8) -> &'static str {
    match content_type {
        APPLICATION => "application",
        PROPOSAL => "proposal",
        COMMIT => "commit",
        _ => unreachable!(),
    }
}

fn openmls_reads(message: &[u8], group_id: &[u8], epoch: u64, content_type: u8) {
    let parsed = MlsMessageIn::tls_deserialize_exact(message).unwrap().try_into_protocol_message().unwrap();
    assert_eq!(parsed.wire_format(), WireFormat::PrivateMessage);
    assert_eq!(parsed.group_id().as_slice(), group_id);
    assert_eq!(parsed.epoch().as_u64(), epoch);
    let expected = match content_type {
        APPLICATION => ContentType::Application,
        PROPOSAL => ContentType::Proposal,
        _ => ContentType::Commit,
    };
    assert_eq!(parsed.content_type(), expected);
}

fn refused(name: &str, call: &str, message: Vec<u8>, reason: &str) -> Value {
    json!({ "name": name, "call": call, "message": hex::encode(message), "reason": reason })
}

fn framing() -> Value {
    let group_id = pattern(32, 0x11);
    let epoch = 0x0102_0304_0506_0708u64;
    let mut accepted = vec![];
    for (content_type, call) in [(APPLICATION, SEND_MESSAGE), (PROPOSAL, SEND_MESSAGE), (COMMIT, SEND_COMMIT)] {
        let message = private_message(MLS10, &group_id, epoch, content_type);
        openmls_reads(&message, &group_id, epoch, content_type);
        accepted.push(json!({
            "name": format!("private {}", content_type_name(content_type)),
            "call": call,
            "message": hex::encode(&message),
            "group_id": hex::encode(&group_id),
            "epoch": epoch.to_string(),
            "content_type": content_type,
        }));
    }
    let epoch_zero = private_message(MLS10, &pattern(16, 0x22), 0, COMMIT);
    openmls_reads(&epoch_zero, &pattern(16, 0x22), 0, COMMIT);
    accepted.push(json!({
        "name": "private commit, 16-byte group id, epoch 0",
        "call": SEND_COMMIT,
        "message": hex::encode(&epoch_zero),
        "group_id": hex::encode(pattern(16, 0x22)),
        "epoch": "0",
        "content_type": COMMIT,
    }));

    let mut refused_cases = vec![];
    for (wire_format, name) in [
        (PUBLIC_MESSAGE, "public message"),
        (WELCOME, "welcome"),
        (GROUP_INFO, "group info"),
        (KEY_PACKAGE, "key package"),
        (0, "wire format 0"),
        (6, "wire format 6"),
        (0xF000, "wire format 0xf000"),
    ] {
        for call in [SEND_MESSAGE, SEND_COMMIT] {
            refused_cases.push(refused(name, call, other_wire_format(wire_format), "wire_format"));
        }
    }
    for version in [0u16, 2] {
        refused_cases.push(refused(
            &format!("version {version}"),
            SEND_COMMIT,
            private_message(version, &group_id, epoch, COMMIT),
            "version",
        ));
    }
    for content_type in [0u8, 4, 0xFF] {
        for call in [SEND_MESSAGE, SEND_COMMIT] {
            refused_cases.push(refused(
                &format!("content type {content_type}"),
                call,
                private_message(MLS10, &group_id, epoch, content_type),
                "content_type",
            ));
        }
    }
    for (content_type, call) in [(APPLICATION, SEND_COMMIT), (PROPOSAL, SEND_COMMIT), (COMMIT, SEND_MESSAGE)] {
        refused_cases.push(refused(
            &format!("{} through {call}", content_type_name(content_type)),
            call,
            private_message(MLS10, &group_id, epoch, content_type),
            "call",
        ));
    }
    let whole = private_message(MLS10, &group_id, epoch, COMMIT);
    let header = 2 + 2 + 1 + group_id.len();
    refused_cases.push(refused("truncated in the epoch", SEND_COMMIT, whole[..header + 4].to_vec(), "decode"));
    refused_cases.push(refused("truncated in the group id", SEND_COMMIT, whole[..header - 8].to_vec(), "decode"));

    let varint_message = |prefix: &[u8], len: usize| private_message_with_prefix(MLS10, prefix, &pattern(len, 0x22), epoch, COMMIT);
    for (len, prefix) in [(63usize, vec![0x3F]), (64, vec![0x40, 0x40])] {
        let message = varint_message(&prefix, len);
        openmls_reads(&message, &pattern(len, 0x22), epoch, COMMIT);
        accepted.push(json!({
            "name": format!("varint {}-byte form, length {len}", prefix.len()),
            "call": SEND_COMMIT,
            "message": hex::encode(&message),
            "group_id": hex::encode(pattern(len, 0x22)),
            "epoch": epoch.to_string(),
            "content_type": COMMIT,
        }));
    }
    for (len, prefix, form) in [
        (0usize, vec![0x40, 0x00], "2-byte"),
        (16, vec![0x40, 0x10], "2-byte"),
        (63, vec![0x40, 0x3F], "2-byte"),
        (0, vec![0x80, 0, 0, 0], "4-byte"),
        (16, vec![0x80, 0, 0, 0x10], "4-byte"),
        (64, vec![0x80, 0, 0, 0x40], "4-byte"),
    ] {
        refused_cases.push(refused(&format!("varint {form} form of length {len}"), SEND_COMMIT, varint_message(&prefix, len), "decode"));
    }
    refused_cases.push(refused("varint prefix 0b11", SEND_COMMIT, varint_message(&[0xC0, 0, 0, 0, 0, 0, 0, 0x10], 16), "decode"));
    refused_cases.push(refused("varint prefix 0b11, 0xff", SEND_COMMIT, varint_message(&[0xFF], 16), "decode"));

    json!({
        "description": "MLSMessage headers (RFC 9420 section 6): version, wire_format and, for a PrivateMessage, group_id, epoch and content_type. A message is accepted only as a PrivateMessage of version 1 (mls10) whose content_type matches the call: SendMessage takes application (1) or proposal (2), SendCommit takes commit (3). Bytes after the header are opaque. The group_id length prefix is a varint (RFC 9420 section 2.1.2) and must use the shortest encoding: 1 byte for 0-63, 2 bytes for 64-16383, 4 bytes for 16384-2^30-1; prefix 0b11 is invalid.",
        "accepted": accepted,
        "refused": refused_cases,
    })
}

#[derive(Clone)]
struct Request {
    secret: Vec<u8>,
    group_id: Vec<u8>,
    invite_id: Vec<u8>,
    request_id: Vec<u8>,
    joiner_account_id: Vec<u8>,
    joiner_device_key: Vec<u8>,
}

impl Request {
    fn mac(&self) -> Vec<u8> {
        join_request_mac(
            &self.secret,
            &self.group_id,
            &self.invite_id,
            &self.request_id,
            &self.joiner_account_id,
            &self.joiner_device_key,
        )
    }

    fn case(&self, name: &str, mac: &[u8], valid: bool) -> Value {
        json!({
            "name": name,
            "secret": hex::encode(&self.secret),
            "group_id": hex::encode(&self.group_id),
            "invite_id": hex::encode(&self.invite_id),
            "request_id": hex::encode(&self.request_id),
            "joiner_account_id": hex::encode(&self.joiner_account_id),
            "joiner_device_key": hex::encode(&self.joiner_device_key),
            "mac": hex::encode(mac),
            "valid": valid,
        })
    }
}

fn join_request() -> Value {
    let first = Request {
        secret: pattern(32, 0x01),
        group_id: pattern(32, 0x02),
        invite_id: pattern(16, 0x03),
        request_id: pattern(16, 0x04),
        joiner_account_id: pattern(32, 0x05),
        joiner_device_key: pattern(32, 0x06),
    };
    let second = Request {
        secret: vec![0xA5; 32],
        group_id: vec![0; 32],
        invite_id: vec![0xFF; 16],
        request_id: vec![0x10; 16],
        joiner_account_id: vec![0x20; 32],
        joiner_device_key: vec![0x30; 32],
    };
    let mac = first.mac();
    let mut other_device = first.joiner_device_key.clone();
    other_device[31] ^= 1;
    let swapped = Request { joiner_device_key: other_device, ..first.clone() };
    assert_ne!(swapped.mac(), mac);
    let other_secret = Request { secret: pattern(32, 0x09), ..first.clone() };
    assert_ne!(other_secret.mac(), mac);

    json!({
        "description": "RequestJoin MAC: HMAC-SHA256(secret, label || group_id (32) || invite_id (16) || request_id (16) || joiner_account_id (32) || joiner_device_key (32)). An invalid case carries the mac of the first case over changed inputs.",
        "label": hex::encode(JOIN_REQUEST_LABEL),
        "cases": [
            first.case("valid", &mac, true),
            second.case("valid, other inputs", &second.mac(), true),
            swapped.case("joiner_device_key changed in its last bit", &mac, false),
            other_secret.case("another invite secret", &mac, false),
        ],
    })
}

fn hpke() -> Hpke<HpkeLibcrux> {
    Hpke::new(Mode::Psk, KemAlgorithm::DhKem25519, KdfAlgorithm::HkdfSha256, AeadAlgorithm::Aes128Gcm)
}

fn provision_case(name: &str, direction: Direction, seed: u8, plaintext: &[u8]) -> Value {
    let ikm_r = pattern(32, seed);
    let ikm_e = pattern(32, seed.wrapping_add(0x40));
    let psk = pattern(32, seed.wrapping_add(0x80));
    let channel_id: [u8; CHANNEL_ID_LEN] = pattern(CHANNEL_ID_LEN, seed.wrapping_add(0xC0)).try_into().unwrap();
    let info = info(&channel_id, direction);
    let receiver = hpke().derive_key_pair(&ikm_r).unwrap();
    let mut sender = hpke();
    sender.seed(&ikm_e).unwrap();
    let (enc, ct) = sender
        .seal(&HpkePublicKey::new(receiver.public_key().as_slice().to_vec()), &info, &[], plaintext, Some(&psk), Some(PSK_ID), None)
        .unwrap();
    assert_eq!(enc, hpke().derive_key_pair(&ikm_e).unwrap().public_key().as_slice());
    let open = |info: &[u8], psk: &[u8]| {
        hpke().open(&enc, receiver.private_key(), info, &[], &ct, Some(psk), Some(PSK_ID), None)
    };
    assert_eq!(open(&info, &psk).unwrap(), plaintext);
    let other_direction = match direction {
        Direction::ToLiveDevice => Direction::ToNewDevice,
        Direction::ToNewDevice => Direction::ToLiveDevice,
    };
    assert!(open(&fresence_mls::pairing::info(&channel_id, other_direction), &psk).is_err());
    let mut other_psk = psk.clone();
    other_psk[0] ^= 1;
    assert!(open(&info, &other_psk).is_err());

    json!({
        "name": name,
        "direction": direction as u8,
        "ikm_r": hex::encode(&ikm_r),
        "pk_r": hex::encode(receiver.public_key().as_slice()),
        "sk_r": hex::encode(receiver.private_key().as_slice()),
        "ikm_e": hex::encode(&ikm_e),
        "psk": hex::encode(&psk),
        "channel_id": hex::encode(channel_id),
        "info": hex::encode(&info),
        "plaintext": hex::encode(plaintext),
        "enc": hex::encode(&enc),
        "ct": hex::encode(&ct),
        "refused": {
            "info_other_direction": hex::encode(fresence_mls::pairing::info(&channel_id, other_direction)),
            "psk_changed": hex::encode(&other_psk),
        },
    })
}

fn provision() -> Value {
    json!({
        "description": "Provisioning messages: RFC 9180 mode_psk, DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-128-GCM, empty aad. psk_id = label, info = label || channel_id (16) || direction (1 Join sealed to the live device, 2 Offer sealed to the new device). The ephemeral key is DeriveKeyPair(ikm_e), the receiver key DeriveKeyPair(ikm_r). The plaintexts are opaque bytes until the Offer and Join messages exist; opening with refused.info_other_direction or refused.psk_changed fails.",
        "psk_id": hex::encode(PSK_ID),
        "cases": [
            provision_case("join to the live device", Direction::ToLiveDevice, 0x21, &pattern(80, 0x31)),
            provision_case("offer to the new device", Direction::ToNewDevice, 0x22, &pattern(64, 0x32)),
            provision_case("empty plaintext", Direction::ToLiveDevice, 0x23, &[]),
        ],
    })
}

fn epoch_tag_case(name: &str, epoch: u64, authenticator: &[u8]) -> Value {
    let provider = fresence_mls::provider::Provider::new().unwrap();
    json!({
        "name": name,
        "epoch": epoch,
        "epoch_authenticator": hex::encode(authenticator),
        "tag": hex::encode(fresence_mls::group::epoch_tag(&provider, epoch, authenticator)),
    })
}

fn epoch_tag() -> Value {
    json!({
        "description": "Epoch tag carried in the authenticated data of every application message and commit: the first 4 bytes of SHA-256(label || epoch as 8 bytes big endian || epoch_authenticator). The authenticator is 32 bytes for the ciphersuite. An empty authenticated data is a missing tag, any other length than 4 a malformed one.",
        "label": hex::encode(fresence_mls::group::EPOCH_TAG_LABEL),
        "tag_len": fresence_mls::group::EPOCH_TAG_LEN,
        "cases": [
            epoch_tag_case("epoch 0", 0, &pattern(32, 0x41)),
            epoch_tag_case("epoch 1", 1, &pattern(32, 0x41)),
            epoch_tag_case("same epoch, other authenticator", 1, &pattern(32, 0x42)),
            epoch_tag_case("large epoch", 0x0102030405060708, &pattern(32, 0x43)),
        ],
    })
}
