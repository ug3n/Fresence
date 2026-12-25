-- +goose Up
CREATE SCHEMA IF NOT EXISTS platform;

CREATE TABLE platform.outbox (
    id bigserial PRIMARY KEY,
    subject text NOT NULL,
    payload bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);

CREATE INDEX outbox_unpublished ON platform.outbox (id) WHERE published_at IS NULL;

CREATE TABLE platform.inbox (
    consumer text NOT NULL,
    msg_id text NOT NULL,
    handled_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, msg_id)
);

-- +goose Down
-- The schema stays: it holds goose_db_version.
DROP TABLE platform.inbox;
DROP TABLE platform.outbox;
