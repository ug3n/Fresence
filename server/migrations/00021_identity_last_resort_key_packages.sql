-- +goose Up
CREATE TABLE identity.last_resort_key_packages (
    account_id bytea NOT NULL REFERENCES identity.accounts (id) ON DELETE CASCADE,
    device_id bytea NOT NULL,
    key_package bytea NOT NULL,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (account_id, device_id)
);

-- +goose Down
DROP TABLE identity.last_resort_key_packages;
