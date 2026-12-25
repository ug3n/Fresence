use fresence_mls::hpke_rs::hpke_types::{AeadAlgorithm, KdfAlgorithm, KemAlgorithm};
use fresence_mls::hpke_rs::{Hpke, Mode};
use fresence_mls::pairing::{seal, PairingKey};
use hpke_rs_libcrux::HpkeLibcrux;
use serde::Deserialize;

/// RFC 9180 test-vectors.json (cfrg/draft-irtf-cfrg-hpke), mode_psk with
/// DHKEM(X25519), first 16 encryptions of each suite.
const VECTORS: &str = include_str!("vectors/rfc9180_mode_psk_x25519.json");

#[derive(Deserialize)]
struct Vector {
    mode: u8,
    kdf_id: u16,
    aead_id: u16,
    info: String,
    #[serde(rename = "ikmR")]
    ikm_r: String,
    #[serde(rename = "pkRm")]
    pk_rm: String,
    #[serde(rename = "skRm")]
    sk_rm: String,
    enc: String,
    psk: String,
    psk_id: String,
    encryptions: Vec<Encryption>,
    exports: Vec<Export>,
}

#[derive(Deserialize)]
struct Encryption {
    aad: String,
    ct: String,
    pt: String,
}

#[derive(Deserialize)]
struct Export {
    exporter_context: String,
    #[serde(rename = "L")]
    length: usize,
    exported_value: String,
}

fn bytes(text: &str) -> Vec<u8> {
    hex::decode(text).unwrap()
}

fn suite(vector: &Vector) -> Hpke<HpkeLibcrux> {
    let kdf = KdfAlgorithm::try_from(vector.kdf_id).unwrap();
    let aead = AeadAlgorithm::try_from(vector.aead_id).unwrap();
    Hpke::new(Mode::Psk, KemAlgorithm::DhKem25519, kdf, aead)
}

#[test]
fn rfc9180_mode_psk_vectors_open_and_export() {
    let vectors: Vec<Vector> = serde_json::from_str(VECTORS).unwrap();
    assert_eq!(vectors.len(), 8);
    for vector in &vectors {
        assert_eq!(vector.mode, 1);
        let hpke = suite(vector);
        let key_pair = hpke.derive_key_pair(&bytes(&vector.ikm_r)).unwrap();
        assert_eq!(key_pair.public_key().as_slice(), bytes(&vector.pk_rm));
        let private_key = fresence_mls::hpke_rs::HpkePrivateKey::new(bytes(&vector.sk_rm));
        let (psk, psk_id) = (bytes(&vector.psk), bytes(&vector.psk_id));
        let mut receiver = hpke
            .setup_receiver(&bytes(&vector.enc), &private_key, &bytes(&vector.info), Some(&psk), Some(&psk_id), None)
            .unwrap();
        for export in &vector.exports {
            let exported = receiver.export(&bytes(&export.exporter_context), export.length).unwrap();
            assert_eq!(exported, bytes(&export.exported_value));
        }
        if vector.aead_id == 0xffff {
            continue;
        }
        let first = &vector.encryptions[0];
        let single_shot = hpke
            .open(
                &bytes(&vector.enc),
                &private_key,
                &bytes(&vector.info),
                &bytes(&first.aad),
                &bytes(&first.ct),
                Some(&psk),
                Some(&psk_id),
                None,
            )
            .unwrap();
        assert_eq!(single_shot, bytes(&first.pt));
        for encryption in &vector.encryptions {
            let opened = receiver.open(&bytes(&encryption.aad), &bytes(&encryption.ct)).unwrap();
            assert_eq!(opened, bytes(&encryption.pt));
        }
    }
}

#[test]
fn single_shot_mode_psk_round_trip() {
    let receiver = PairingKey::generate().unwrap();
    let info = b"fresence/provision/v1\x00channel\x01";
    let psk = [7u8; 32];
    let sealed = seal(receiver.public_key(), info, &psk, b"join").unwrap();
    assert_eq!(receiver.open(&sealed, info, &psk).unwrap(), b"join");
}

#[test]
fn single_shot_mode_psk_refuses_another_psk_or_info() {
    let receiver = PairingKey::generate().unwrap();
    let info = b"fresence/provision/v1\x00channel\x01";
    let sealed = seal(receiver.public_key(), info, &[7u8; 32], b"join").unwrap();
    assert!(receiver.open(&sealed, info, &[8u8; 32]).is_err());
    assert!(receiver.open(&sealed, b"fresence/provision/v1\x00channel\x02", &[7u8; 32]).is_err());
}
