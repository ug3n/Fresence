#![no_main]

use fresence_mls::pairing::join_request_mac;
use libfuzzer_sys::fuzz_target;

const FIELDS: usize = 6;
const MAC_LEN: usize = 32;

fuzz_target!(|data: &[u8]| {
    let Some((lengths, mut rest)) = data.split_at_checked(FIELDS) else { return };
    let mut fields: Vec<&[u8]> = Vec::with_capacity(FIELDS);
    for length in lengths {
        let Some((field, tail)) = rest.split_at_checked(*length as usize) else { return };
        fields.push(field);
        rest = tail;
    }
    let mac = join_request_mac(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]);
    assert_eq!(mac.len(), MAC_LEN);
    assert_eq!(mac, join_request_mac(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]));
});
