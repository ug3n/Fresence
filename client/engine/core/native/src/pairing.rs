use hpke_rs::hpke_types::{AeadAlgorithm, KdfAlgorithm, KemAlgorithm};
use hpke_rs::{Hpke, HpkeError, HpkeKeyPair, HpkePublicKey, Mode};
use hpke_rs_libcrux::HpkeLibcrux;

pub const PSK_ID: &[u8] = b"fresence/provision/v1";
pub const JOIN_REQUEST_LABEL: &[u8] = b"fresence/join-request/v1";
pub const CHANNEL_ID_LEN: usize = 16;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum Direction {
    ToLiveDevice = 1,
    ToNewDevice = 2,
}

pub fn info(channel_id: &[u8; CHANNEL_ID_LEN], direction: Direction) -> Vec<u8> {
    [PSK_ID, channel_id.as_slice(), &[direction as u8]].concat()
}

fn hpke() -> Hpke<HpkeLibcrux> {
    Hpke::new(
        Mode::Psk,
        KemAlgorithm::DhKem25519,
        KdfAlgorithm::HkdfSha256,
        AeadAlgorithm::Aes128Gcm,
    )
}

pub struct PairingKey(HpkeKeyPair);

impl PairingKey {
    pub fn generate() -> Result<Self, HpkeError> {
        hpke().generate_key_pair().map(Self)
    }

    pub fn public_key(&self) -> &[u8] {
        self.0.public_key().as_slice()
    }

    pub fn open(&self, sealed: &Sealed, info: &[u8], psk: &[u8]) -> Result<Vec<u8>, HpkeError> {
        hpke().open(
            &sealed.enc,
            self.0.private_key(),
            info,
            &[],
            &sealed.ct,
            Some(psk),
            Some(PSK_ID),
            None,
        )
    }
}

pub fn join_request_mac(
    secret: &[u8],
    group_id: &[u8],
    invite_id: &[u8],
    request_id: &[u8],
    joiner_account_id: &[u8],
    joiner_device_key: &[u8],
) -> Vec<u8> {
    let message = [JOIN_REQUEST_LABEL, group_id, invite_id, request_id, joiner_account_id, joiner_device_key].concat();
    libcrux_hmac::hmac(libcrux_hmac::Algorithm::Sha256, secret, &message, None)
}

pub struct Sealed {
    pub enc: Vec<u8>,
    pub ct: Vec<u8>,
}

pub fn seal(public_key: &[u8], info: &[u8], psk: &[u8], plaintext: &[u8]) -> Result<Sealed, HpkeError> {
    let (enc, ct) = hpke().seal(
        &HpkePublicKey::new(public_key.to_vec()),
        info,
        &[],
        plaintext,
        Some(psk),
        Some(PSK_ID),
        None,
    )?;
    Ok(Sealed { enc, ct })
}
