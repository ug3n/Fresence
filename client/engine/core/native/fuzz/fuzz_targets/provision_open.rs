#![no_main]

use std::cell::RefCell;

use fresence_mls::pairing::{seal, PairingKey, Sealed};
use libfuzzer_sys::fuzz_target;

const HEADER: usize = 3;

thread_local! {
    static KEY: RefCell<Option<PairingKey>> = const { RefCell::new(None) };
}

fuzz_target!(|data: &[u8]| {
    let Some((lengths, rest)) = data.split_at_checked(HEADER) else { return };
    let (enc_len, info_len, psk_len) = (lengths[0] as usize, lengths[1] as usize, lengths[2] as usize);
    if rest.len() < enc_len + info_len + psk_len {
        return;
    }
    let (enc, rest) = rest.split_at(enc_len);
    let (info, rest) = rest.split_at(info_len);
    let (psk, ct) = rest.split_at(psk_len);
    KEY.with(|key| {
        let mut key = key.borrow_mut();
        let key = key.get_or_insert_with(|| PairingKey::generate().unwrap());
        let sealed = Sealed { enc: enc.to_vec(), ct: ct.to_vec() };
        let _ = key.open(&sealed, info, psk);
        if let Ok(sealed) = seal(key.public_key(), info, psk, ct) {
            assert_eq!(key.open(&sealed, info, psk).unwrap(), ct);
        }
    });
});
