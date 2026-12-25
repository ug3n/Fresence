-- +goose Up
DROP TABLE identity.account_data;

CREATE TABLE identity.key_packages (
    id bigserial PRIMARY KEY,
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    device_id bytea NOT NULL,
    key_package bytea NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE INDEX key_packages_device ON identity.key_packages (account_id, device_id, id);
CREATE INDEX key_packages_created ON identity.key_packages (created_at);

CREATE TABLE identity.provision_messages (
    channel_id bytea NOT NULL,
    seq integer NOT NULL,
    message bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (channel_id, seq)
);

CREATE INDEX provision_messages_expires ON identity.provision_messages (expires_at);

-- +goose Down
DROP TABLE identity.provision_messages;
DROP TABLE identity.key_packages;

CREATE TABLE identity.account_data (
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    name bytea NOT NULL,
    seq bigint NOT NULL,
    blob bytea NOT NULL,
    PRIMARY KEY (account_id, name)
);
