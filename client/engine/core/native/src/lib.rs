pub mod device;
pub mod ffi;
pub mod group;
pub mod pairing;
pub mod provider;
pub mod refusal;
pub mod sign;
pub mod store;

pub use hpke_rs;
pub use openmls;

uniffi::setup_scaffolding!();

pub const CIPHERSUITE: openmls::prelude::Ciphersuite =
    openmls::prelude::Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
