-- +goose Up
CREATE INDEX inbox_handled ON platform.inbox (consumer, handled_at);

-- +goose Down
DROP INDEX platform.inbox_handled;
