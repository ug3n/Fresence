-- +goose Up
ALTER TABLE rooms.join_requests ADD COLUMN copy_broken boolean NOT NULL DEFAULT false;

-- +goose Down
ALTER TABLE rooms.join_requests DROP COLUMN copy_broken;
