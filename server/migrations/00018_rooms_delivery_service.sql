-- +goose Up
DROP TABLE rooms.gone_accounts;
DROP TABLE rooms.deleted_rooms;
DROP TABLE rooms.bans;
DROP TABLE rooms.invites;
DROP TABLE rooms.members;
DROP TABLE rooms.events;
DROP TABLE rooms.rooms;

CREATE TABLE rooms.groups (
    id bytea PRIMARY KEY,
    epoch bigint NOT NULL,
    head_seq bigint NOT NULL,
    last_commit_at timestamptz,
    created_at timestamptz NOT NULL
);

CREATE TABLE rooms.log (
    group_id bytea NOT NULL REFERENCES rooms.groups (id),
    seq bigint NOT NULL,
    epoch bigint NOT NULL,
    kind smallint NOT NULL,
    sender_device bytea NOT NULL,
    message bytea NOT NULL,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (group_id, seq)
);

CREATE INDEX log_created ON rooms.log (created_at);
CREATE INDEX log_proposals ON rooms.log (group_id, epoch, sender_device) WHERE kind = 2;

CREATE TABLE rooms.welcomes (
    id bigserial PRIMARY KEY,
    group_id bytea NOT NULL REFERENCES rooms.groups (id),
    account_id bytea NOT NULL,
    device_id bytea NOT NULL,
    key_package_ref bytea NOT NULL,
    welcome bytea NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE INDEX welcomes_device ON rooms.welcomes (account_id, device_id);
CREATE INDEX welcomes_created ON rooms.welcomes (created_at);

CREATE TABLE rooms.routes (
    group_id bytea NOT NULL REFERENCES rooms.groups (id),
    account_id bytea NOT NULL,
    device_id bytea NOT NULL,
    active boolean NOT NULL,
    PRIMARY KEY (group_id, account_id, device_id)
);

CREATE INDEX routes_account ON rooms.routes (account_id);

CREATE TABLE rooms.invites (
    group_id bytea NOT NULL REFERENCES rooms.groups (id),
    invite_id bytea NOT NULL,
    account_id bytea NOT NULL,
    device_id bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (group_id, invite_id)
);

CREATE INDEX invites_device ON rooms.invites (account_id, device_id);

CREATE TABLE rooms.join_requests (
    group_id bytea NOT NULL,
    invite_id bytea NOT NULL,
    request_id bytea NOT NULL,
    joiner_account_id bytea NOT NULL,
    joiner_device_key bytea NOT NULL,
    mac bytea NOT NULL,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (group_id, invite_id, request_id),
    FOREIGN KEY (group_id, invite_id) REFERENCES rooms.invites (group_id, invite_id) ON DELETE CASCADE
);

CREATE INDEX join_requests_created ON rooms.join_requests (created_at);

-- +goose Down
DROP TABLE rooms.join_requests;
DROP TABLE rooms.invites;
DROP TABLE rooms.routes;
DROP TABLE rooms.welcomes;
DROP TABLE rooms.log;
DROP TABLE rooms.groups;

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

CREATE TABLE rooms.bans (
    room_id bytea NOT NULL REFERENCES rooms.rooms (id) ON DELETE CASCADE,
    account_id bytea NOT NULL,
    kick_seq bigint NOT NULL,
    PRIMARY KEY (room_id, account_id)
);
