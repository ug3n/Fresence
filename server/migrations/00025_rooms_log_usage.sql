-- +goose Up
ALTER TABLE rooms.groups
    ADD COLUMN creator_account bytea,
    ADD COLUMN log_bytes bigint NOT NULL DEFAULT 0,
    ADD COLUMN log_count bigint NOT NULL DEFAULT 0;

CREATE INDEX groups_creator ON rooms.groups (creator_account);

UPDATE rooms.groups g SET log_bytes = held.bytes, log_count = held.entries
FROM (SELECT group_id, sum(octet_length(message))::bigint AS bytes, count(*) AS entries FROM rooms.log GROUP BY group_id) held
WHERE g.id = held.group_id;

-- +goose Down
ALTER TABLE rooms.groups DROP COLUMN creator_account, DROP COLUMN log_bytes, DROP COLUMN log_count;
