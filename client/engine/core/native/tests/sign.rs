use fresence_mls::sign::{public_key, sign, verify};

struct Vector {
    seed: &'static str,
    public_key: &'static str,
    message: &'static str,
    signature: &'static str,
}

/// RFC 8032 section 7.1, TEST 1 to TEST 3.
const RFC_8032: [Vector; 3] = [
    Vector {
        seed: "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
        public_key: "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
        message: "",
        signature: "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
    },
    Vector {
        seed: "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
        public_key: "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
        message: "72",
        signature: "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00",
    },
    Vector {
        seed: "c5aa8df43f9f837bedb7442f31dcb7b166d38535076f094b85ce3a2e0b4458f7",
        public_key: "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025",
        message: "af82",
        signature: "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a",
    },
];

fn bytes(hex: &str) -> Vec<u8> {
    hex::decode(hex).unwrap()
}

#[test]
fn rfc_8032_vectors_derive_sign_and_verify() {
    for vector in RFC_8032 {
        let (seed, message, signature) = (bytes(vector.seed), bytes(vector.message), bytes(vector.signature));
        let key = public_key(&seed).unwrap();
        assert_eq!(key.to_vec(), bytes(vector.public_key));
        assert_eq!(sign(&seed, &message).unwrap().to_vec(), signature);
        assert!(verify(&key, &message, &signature));
    }
}

#[test]
fn a_changed_or_cut_input_does_not_verify() {
    let [_, vector, other] = RFC_8032;
    let (key, message, signature) = (bytes(vector.public_key), bytes(vector.message), bytes(vector.signature));
    let mut changed = signature.clone();
    changed[0] ^= 1;

    assert!(!verify(&key, &message, &changed));
    assert!(!verify(&key, b"another", &signature));
    assert!(!verify(&bytes(other.public_key), &message, &signature));
    assert!(!verify(&key[1..], &message, &signature));
    assert!(!verify(&key, &message, &signature[1..]));
    assert!(!verify(&key, &message, &[]));
}

#[test]
fn a_seed_of_another_length_is_refused() {
    assert!(public_key(&[7; 31]).is_err());
    assert!(sign(&[7; 33], b"message").is_err());
}
