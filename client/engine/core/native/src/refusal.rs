macro_rules! refusals {
    ($($variant:ident => $name:literal,)*) => {
        /// Why a message, commit or Welcome was refused or a room broke.
        /// The names are stored in the encrypted state and sent in `local/v1`:
        /// never rename or remove one, only add.
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
        pub enum Refusal {
            $($variant,)*
        }

        impl Refusal {
            pub const ALL: &'static [Refusal] = &[$(Refusal::$variant,)*];

            pub fn name(self) -> &'static str {
                match self {
                    $(Refusal::$variant => $name,)*
                }
            }

            pub fn from_name(name: &str) -> Option<Refusal> {
                match name {
                    $($name => Some(Refusal::$variant),)*
                    _ => None,
                }
            }
        }
    };
}

refusals! {
    ProposalNotAllowed => "proposal_not_allowed",
    UnsupportedProposal => "unsupported_proposal",
    AuthorNotAllowed => "author_not_allowed",
    PolicyMismatch => "policy_mismatch",
    InvariantBroken => "invariant_broken",
    BannedAccount => "banned_account",
    UnknownDevice => "unknown_device",
    GroupKindMismatch => "group_kind_mismatch",
    WelcomeSignerMismatch => "welcome_signer_mismatch",
    OwnLeafMismatch => "own_leaf_mismatch",
    MalformedView => "malformed_view",
    OpenMlsRejected => "openmls_rejected",
    EpochTagMismatch => "epoch_tag_mismatch",
    EpochTagMissing => "epoch_tag_missing",
    EpochTagMalformed => "epoch_tag_malformed",
    BehindLog => "behind_log",
    StateUnreadable => "state_unreadable",
    CommitUnprocessable => "commit_unprocessable",
    StalledNoProgress => "stalled_no_progress",
}

#[uniffi::export]
pub fn refusal_name(refusal: Refusal) -> String {
    refusal.name().to_string()
}

#[uniffi::export]
pub fn refusal_from_name(name: String) -> Option<Refusal> {
    Refusal::from_name(&name)
}
