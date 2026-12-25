use std::path::PathBuf;

use fresence_mls::openmls::prelude::*;
use serde_json::Value;
use tls_codec::Deserialize as _;

fn vectors() -> Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../../protocol/tests/testdata/vectors/mls/framing.json");
    serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap()
}

fn varint_cases(cases: &Value) -> Vec<&Value> {
    cases.as_array().unwrap().iter().filter(|c| c["name"].as_str().unwrap().starts_with("varint")).collect()
}

fn message(case: &Value) -> Vec<u8> {
    hex::decode(case["message"].as_str().unwrap()).unwrap()
}

#[test]
fn minimal_varints_parse() {
    let vectors = vectors();
    let accepted = varint_cases(&vectors["accepted"]);
    assert!(!accepted.is_empty());
    for case in accepted {
        let parsed = MlsMessageIn::tls_deserialize_exact(message(case)).unwrap().try_into_protocol_message().unwrap();
        assert_eq!(hex::encode(parsed.group_id().as_slice()), case["group_id"].as_str().unwrap(), "{}", case["name"]);
    }
}

#[test]
fn non_minimal_varints_are_refused() {
    let vectors = vectors();
    let refused = varint_cases(&vectors["refused"]);
    assert!(!refused.is_empty());
    for case in refused {
        assert!(MlsMessageIn::tls_deserialize_exact(message(case)).is_err(), "{} parsed", case["name"]);
    }
}
