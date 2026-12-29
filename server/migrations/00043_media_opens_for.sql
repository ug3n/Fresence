-- +goose Up
ALTER TABLE media.objects ADD COLUMN opens_for bytea, ADD COLUMN opened_at timestamptz;
ALTER TABLE media.uploads ADD COLUMN opens_for bytea, ADD COLUMN answers bytea;

-- +goose Down
ALTER TABLE media.uploads DROP COLUMN answers, DROP COLUMN opens_for;
ALTER TABLE media.objects DROP COLUMN opened_at, DROP COLUMN opens_for;
