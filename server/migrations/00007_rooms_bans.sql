-- +goose Up
CREATE TABLE rooms.bans (
    room_id bytea NOT NULL REFERENCES rooms.rooms (id) ON DELETE CASCADE,
    account_id bytea NOT NULL,
    kick_seq bigint NOT NULL,
    PRIMARY KEY (room_id, account_id)
);

-- +goose Down
DROP TABLE rooms.bans;
