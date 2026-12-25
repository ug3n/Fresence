-- +goose Up
CREATE TABLE delivery.push_targets (
    device_id bytea PRIMARY KEY,
    account_id bytea NOT NULL,
    provider text NOT NULL,
    token text NOT NULL UNIQUE,
    window_start timestamptz NOT NULL,
    window_count integer NOT NULL DEFAULT 0,
    last_push_at timestamptz
);

CREATE INDEX push_targets_account ON delivery.push_targets (account_id);

-- +goose Down
DROP TABLE delivery.push_targets;
