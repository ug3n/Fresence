-- +goose Up
DROP TABLE delivery.feed_epoch;
DROP TABLE delivery.feed_ops;
DROP TABLE delivery.feed_members;
DROP TABLE delivery.feed_heads;
DROP TABLE delivery.mail;
DROP TABLE delivery.mailboxes;

-- +goose Down
CREATE TABLE delivery.mailboxes (
    device_id bytea NOT NULL,
    account_id bytea NOT NULL,
    last_seq bigint NOT NULL,
    PRIMARY KEY (account_id, device_id)
);

CREATE TABLE delivery.mail (
    device_id bytea NOT NULL,
    seq bigint NOT NULL,
    sealed bytea NOT NULL,
    account_id bytea NOT NULL,
    sender_device bytea NOT NULL DEFAULT ''::bytea,
    sender_account bytea,
    PRIMARY KEY (account_id, device_id, seq),
    FOREIGN KEY (account_id, device_id) REFERENCES delivery.mailboxes (account_id, device_id) ON DELETE CASCADE
);

CREATE TABLE delivery.feed_heads (
    room_id bytea PRIMARY KEY,
    seq bigint NOT NULL
);

CREATE TABLE delivery.feed_members (
    room_id bytea NOT NULL,
    account_id bytea NOT NULL,
    PRIMARY KEY (room_id, account_id)
);

CREATE TABLE delivery.feed_ops (
    room_id bytea NOT NULL,
    account_id bytea NOT NULL,
    slot bytea NOT NULL,
    rev bigint NOT NULL,
    seq bigint NOT NULL,
    change_seq bigint NOT NULL,
    received_at timestamptz NOT NULL,
    first_seq bigint NOT NULL,
    first_received_at timestamptz NOT NULL,
    expires_at timestamptz,
    deleted boolean NOT NULL,
    signer bytea NOT NULL,
    op bytea NOT NULL,
    ct_bytes integer NOT NULL,
    PRIMARY KEY (room_id, account_id, slot)
);

CREATE UNIQUE INDEX feed_ops_room_change_seq ON delivery.feed_ops (room_id, change_seq);
CREATE INDEX feed_ops_expiry ON delivery.feed_ops (expires_at) WHERE expires_at IS NOT NULL;
CREATE INDEX feed_ops_tombstones ON delivery.feed_ops (room_id, account_id, seq) WHERE deleted;

CREATE TABLE delivery.feed_epoch (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    epoch bigint NOT NULL CHECK (epoch > 0)
);

INSERT INTO delivery.feed_epoch (epoch)
VALUES (GREATEST(1, ('x' || left(replace(gen_random_uuid()::text, '-', ''), 15))::bit(60)::bigint));
