#![no_main]

use std::cell::RefCell;

use fresence_mls::device::MlsError;
use fresence_mls_fuzz::Peer;
use libfuzzer_sys::fuzz_target;

thread_local! {
    static PEER: RefCell<Option<Peer>> = const { RefCell::new(None) };
}

fuzz_target!(|data: &[u8]| {
    PEER.with(|peer| {
        let mut peer = peer.borrow_mut();
        let peer = peer.get_or_insert_with(|| Peer::new(1, &[]));
        if let Err(error) = peer.device.key_package_leaf(data.to_vec()) {
            assert!(matches!(error, MlsError::Decode | MlsError::InvalidKeyPackage), "{error:?}");
        }
    });
});
