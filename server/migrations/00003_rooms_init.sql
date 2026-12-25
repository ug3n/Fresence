-- +goose Up
CREATE SCHEMA IF NOT EXISTS rooms;

CREATE TABLE rooms.rooms (
    id bytea PRIMARY KEY,
    head_seq bigint NOT NULL,
    head_hash bytea NOT NULL,
    invite_policy integer NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE TABLE rooms.events (
    room_id bytea NOT NULL REFERENCES rooms.rooms (id) ON DELETE CASCADE,
    seq bigint NOT NULL,
    event bytea NOT NULL,
    signer bytea NOT NULL,
    sig bytea NOT NULL,
    verifier_sig bytea,
    PRIMARY KEY (room_id, seq)
);

CREATE TABLE rooms.members (
    room_id bytea NOT NULL REFERENCES rooms.rooms (id) ON DELETE CASCADE,
    account_id bytea NOT NULL,
    role integer NOT NULL,
    admin_since bigint NOT NULL,
    joined_seq bigint NOT NULL,
    chain_seq bigint NOT NULL,
    PRIMARY KEY (room_id, account_id)
);

CREATE INDEX members_account ON rooms.members (account_id);

CREATE TABLE rooms.invites (
    room_id bytea NOT NULL REFERENCES rooms.rooms (id) ON DELETE CASCADE,
    seq bigint NOT NULL,
    author bytea NOT NULL,
    verifier bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    max_uses integer NOT NULL,
    uses integer NOT NULL,
    revoked boolean NOT NULL,
    PRIMARY KEY (room_id, seq)
);

CREATE TABLE rooms.deleted_rooms (
    id bytea PRIMARY KEY,
    deleted_at timestamptz NOT NULL
);

CREATE TABLE rooms.gone_accounts (
    account_id bytea PRIMARY KEY,
    gone_at timestamptz NOT NULL
);

-- +goose Down
DROP SCHEMA rooms CASCADE;
