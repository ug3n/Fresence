-- +goose Up
CREATE TABLE rooms.join_refusals (
    group_id bytea NOT NULL,
    account_id bytea NOT NULL,
    device_id bytea NOT NULL,
    request_id bytea NOT NULL,
    created_at timestamptz NOT NULL,
    PRIMARY KEY (group_id, account_id, device_id)
);

CREATE INDEX join_refusals_device ON rooms.join_refusals (account_id, device_id);
CREATE INDEX join_refusals_created ON rooms.join_refusals (created_at);

-- +goose Down
DROP TABLE rooms.join_refusals;
