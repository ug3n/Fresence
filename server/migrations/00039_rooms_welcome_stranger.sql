-- +goose Up
ALTER TABLE rooms.welcomes ADD COLUMN stranger boolean NOT NULL DEFAULT false;
ALTER TABLE rooms.welcomes ALTER COLUMN stranger DROP DEFAULT;

-- +goose Down
ALTER TABLE rooms.welcomes DROP COLUMN stranger;
