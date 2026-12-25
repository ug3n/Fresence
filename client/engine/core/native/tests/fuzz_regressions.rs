use fresence_mls::pairing::join_request_mac;

const FIELDS: usize = 6;
const MAC_LEN: usize = 32;

fn fields_of(data: &[u8]) -> Option<Vec<&[u8]>> {
    let (lengths, mut rest) = data.split_at_checked(FIELDS)?;
    let mut fields = Vec::with_capacity(FIELDS);
    for length in lengths {
        let (field, tail) = rest.split_at_checked(*length as usize)?;
        fields.push(field);
        rest = tail;
    }
    Some(fields)
}

#[test]
fn join_request_mac_of_a_seven_byte_invite_id_does_not_panic() {
    let input = hex::decode("00010700000000000eff0000000e").unwrap();
    let fields = fields_of(&input).unwrap();
    assert_eq!(fields[2].len(), 7);
    let mac = join_request_mac(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]);
    assert_eq!(mac.len(), MAC_LEN);
}
