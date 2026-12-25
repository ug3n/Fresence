-- +goose Up
CREATE SCHEMA IF NOT EXISTS identity;

CREATE TABLE identity.accounts (
    id bytea PRIMARY KEY,
    created_at timestamptz NOT NULL,
    erased_at timestamptz,
    head_seq bigint NOT NULL DEFAULT 0,
    closed boolean NOT NULL DEFAULT false
);

CREATE TABLE identity.links (
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    seq bigint NOT NULL,
    link bytea NOT NULL,
    signer bytea NOT NULL,
    sig bytea NOT NULL,
    verifier_sig bytea,
    PRIMARY KEY (account_id, seq)
);

CREATE TABLE identity.device_owners (
    device_id bytea PRIMARY KEY,
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    revoked boolean NOT NULL DEFAULT false
);

CREATE INDEX device_owners_account ON identity.device_owners (account_id);

CREATE TABLE identity.sessions (
    token_hash bytea PRIMARY KEY,
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    device_id bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    platform text NOT NULL DEFAULT '',
    app_version text NOT NULL DEFAULT ''
);

CREATE INDEX sessions_device ON identity.sessions (account_id, device_id);
CREATE INDEX sessions_expires ON identity.sessions (expires_at);

CREATE TABLE identity.auth_nonces (
    nonce bytea PRIMARY KEY,
    expires_at timestamptz NOT NULL
);

CREATE INDEX auth_nonces_expires ON identity.auth_nonces (expires_at);

CREATE TABLE identity.account_data (
    account_id bytea PRIMARY KEY REFERENCES identity.accounts (id) ON DELETE CASCADE,
    seq bigint NOT NULL,
    blob bytea NOT NULL
);

CREATE TABLE identity.registrations (
    id bigserial PRIMARY KEY,
    network text NOT NULL,
    account_id bytea NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE INDEX registrations_network ON identity.registrations (network, created_at);

-- +goose Down
DROP SCHEMA identity CASCADE;
