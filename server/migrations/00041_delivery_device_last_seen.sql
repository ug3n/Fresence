-- +goose Up
CREATE TABLE delivery.device_last_seen (
    account_id bytea NOT NULL,
    device_id bytea NOT NULL,
    seen_at timestamptz NOT NULL,
    PRIMARY KEY (account_id, device_id)
);

-- +goose Down
DROP TABLE delivery.device_last_seen;
