-- +goose Up
ALTER TABLE media.uploads ADD COLUMN token bytea;

CREATE UNIQUE INDEX uploads_owner_token ON media.uploads (owner_account, token) WHERE token IS NOT NULL;

-- +goose Down
DROP INDEX media.uploads_owner_token;
ALTER TABLE media.uploads DROP COLUMN token;
