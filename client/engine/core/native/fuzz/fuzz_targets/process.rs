#![no_main]

use std::cell::RefCell;

use fresence_mls::device::{MlsError, Processed};
use fresence_mls_fuzz::{Capture, Peer, GROUP_ID};
use libfuzzer_sys::fuzz_target;

thread_local! {
    static PEER: RefCell<Option<Peer>> = const { RefCell::new(None) };
}

fuzz_target!(|data: &[u8]| {
    PEER.with(|peer| {
        let mut peer = peer.borrow_mut();
        let peer = peer.get_or_insert_with(|| {
            let peer = Peer::new(1, &[]);
            peer.device.create_group(GROUP_ID.to_vec(), vec![]).unwrap();
            peer
        });
        let result = peer.device.process(GROUP_ID.to_vec(), 1, data.to_vec(), &Capture::default());
        assert!(!matches!(result, Ok(Processed::Commit { .. } | Processed::Application { .. })), "{result:?}");
        if let Err(error) = result {
            assert!(
                matches!(error, MlsError::Decode | MlsError::NotPrivateMessage | MlsError::WrongGroup | MlsError::OpenMls(_)),
                "{error:?}"
            );
        }
    });
});
