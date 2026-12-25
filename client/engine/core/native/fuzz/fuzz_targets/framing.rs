#![no_main]

use fresence_mls::openmls::prelude::*;
use libfuzzer_sys::fuzz_target;
use tls_codec::Deserialize as _;

fuzz_target!(|data: &[u8]| {
    let Ok(message) = MlsMessageIn::tls_deserialize_exact(data) else { return };
    if let Ok(protocol) = message.try_into_protocol_message() {
        let _ = (protocol.group_id(), protocol.epoch(), protocol.content_type());
    }
});
