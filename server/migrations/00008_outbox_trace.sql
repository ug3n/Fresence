-- +goose Up
ALTER TABLE platform.outbox ADD COLUMN traceparent text NOT NULL DEFAULT '';

-- +goose Down
ALTER TABLE platform.outbox DROP COLUMN traceparent;
