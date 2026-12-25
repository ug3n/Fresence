-- +goose Up
CREATE SCHEMA IF NOT EXISTS catalog;

CREATE TABLE catalog.packs (
    id bytea PRIMARY KEY,
    owner_account bytea NOT NULL,
    ciphertext bytea NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE INDEX packs_owner_account ON catalog.packs (owner_account);

-- +goose Down
DROP SCHEMA catalog CASCADE;
