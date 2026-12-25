-- +goose Up
ALTER TABLE rooms.welcomes ADD COLUMN sender_account bytea NOT NULL DEFAULT '\x';
ALTER TABLE rooms.welcomes ALTER COLUMN sender_account DROP DEFAULT;

-- +goose Down
ALTER TABLE rooms.welcomes DROP COLUMN sender_account;
