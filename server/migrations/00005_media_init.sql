-- +goose Up
CREATE SCHEMA IF NOT EXISTS media;

CREATE TABLE media.objects (
    id bytea PRIMARY KEY,
    owner_account bytea NOT NULL,
    owner_device bytea NOT NULL,
    kind integer NOT NULL,
    size bigint NOT NULL,
    rooms bytea[] NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL
);

CREATE INDEX objects_owner_account ON media.objects (owner_account);
CREATE INDEX objects_expires_at ON media.objects (expires_at);

CREATE TABLE media.uploads (
    id bytea PRIMARY KEY,
    owner_account bytea NOT NULL,
    owner_device bytea NOT NULL,
    kind integer NOT NULL,
    size bigint NOT NULL,
    rooms bytea[] NOT NULL,
    ttl_seconds bigint NOT NULL,
    created_at timestamptz NOT NULL,
    touched_at timestamptz NOT NULL,
    finished_at timestamptz
);

CREATE INDEX uploads_owner_account ON media.uploads (owner_account);
CREATE INDEX uploads_touched_at ON media.uploads (touched_at);
CREATE INDEX uploads_finished_at ON media.uploads (finished_at) WHERE finished_at IS NOT NULL;

CREATE TABLE media.upload_locks (
    upload_id text PRIMARY KEY,
    holder text NOT NULL,
    expires_at timestamptz NOT NULL,
    release_requested boolean NOT NULL DEFAULT false
);

-- +goose Down
DROP SCHEMA media CASCADE;
