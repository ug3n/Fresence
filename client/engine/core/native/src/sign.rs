use libcrux_ed25519 as ed25519;

use crate::device::MlsError;

pub const KEY_LEN: usize = 32;
pub const SIGNATURE_LEN: usize = 64;

pub fn public_key(seed: &[u8]) -> Result<[u8; KEY_LEN], MlsError> {
    let mut public = [0; KEY_LEN];
    ed25519::secret_to_public(&mut public, key(seed)?);
    Ok(public)
}

pub fn sign(seed: &[u8], message: &[u8]) -> Result<[u8; SIGNATURE_LEN], MlsError> {
    ed25519::sign(message, key(seed)?).map_err(|_| MlsError::Decode)
}

pub fn verify(public_key: &[u8], message: &[u8], signature: &[u8]) -> bool {
    let (Ok(public_key), Ok(signature)) = (key(public_key), <&[u8; SIGNATURE_LEN]>::try_from(signature)) else {
        return false;
    };
    ed25519::verify(message, public_key, signature).is_ok()
}

fn key(bytes: &[u8]) -> Result<&[u8; KEY_LEN], MlsError> {
    bytes.try_into().map_err(|_| MlsError::Decode)
}
