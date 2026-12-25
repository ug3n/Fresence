-- +goose Up
ALTER TABLE rooms.log ADD COLUMN slot bytea CHECK (octet_length(slot) = 16);

CREATE UNIQUE INDEX log_slot ON rooms.log (group_id, sender_device, slot) WHERE slot IS NOT NULL;

ALTER TABLE rooms.groups ADD COLUMN expired_seq bigint NOT NULL DEFAULT 0;

-- Until now only age removed entries, so everything below the oldest one held has expired.
UPDATE rooms.groups g SET expired_seq = coalesce((SELECT min(l.seq) - 1 FROM rooms.log l WHERE l.group_id = g.id), g.head_seq);

CREATE TABLE rooms.log_shares (
    group_id bytea NOT NULL REFERENCES rooms.groups (id),
    sender_device bytea NOT NULL,
    log_bytes bigint NOT NULL,
    PRIMARY KEY (group_id, sender_device)
);

INSERT INTO rooms.log_shares (group_id, sender_device, log_bytes)
SELECT group_id, sender_device, sum(octet_length(message)) FROM rooms.log GROUP BY group_id, sender_device;

-- +goose Down
DROP TABLE rooms.log_shares;
ALTER TABLE rooms.groups DROP COLUMN expired_seq;
DROP INDEX rooms.log_slot;
ALTER TABLE rooms.log DROP COLUMN slot;
