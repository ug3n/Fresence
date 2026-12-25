-- +goose Up
CREATE TABLE rooms.account_groups (
    group_id bytea PRIMARY KEY,
    account_id bytea NOT NULL
);

-- +goose Down
DROP TABLE rooms.account_groups;
