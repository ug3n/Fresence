-- +goose Up
ALTER TABLE rooms.routes ADD COLUMN state smallint NOT NULL DEFAULT 1;
ALTER TABLE rooms.routes ADD COLUMN removed_seq bigint NOT NULL DEFAULT 0;
UPDATE rooms.routes SET state = 2 WHERE NOT active;
ALTER TABLE rooms.routes DROP COLUMN active;
ALTER TABLE rooms.routes ALTER COLUMN state DROP DEFAULT;

-- +goose Down
ALTER TABLE rooms.routes ADD COLUMN active boolean NOT NULL DEFAULT true;
UPDATE rooms.routes SET active = (state = 1);
ALTER TABLE rooms.routes ALTER COLUMN active DROP DEFAULT;
ALTER TABLE rooms.routes DROP COLUMN removed_seq;
ALTER TABLE rooms.routes DROP COLUMN state;
