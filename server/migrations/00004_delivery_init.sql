-- +goose Up
CREATE SCHEMA IF NOT EXISTS delivery;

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
    PRIMARY KEY (account_id, device_id, seq),
    FOREIGN KEY (account_id, device_id) REFERENCES delivery.mailboxes (account_id, device_id) ON DELETE CASCADE
);

CREATE TABLE delivery.last_seen (
    account_id bytea PRIMARY KEY,
    seen_at timestamptz NOT NULL
);

-- +goose Down
DROP SCHEMA delivery CASCADE;
