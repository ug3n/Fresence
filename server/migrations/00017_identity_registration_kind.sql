-- +goose Up
ALTER TABLE identity.registrations ADD COLUMN kind text NOT NULL DEFAULT 'none';

COMMENT ON COLUMN identity.registrations.kind IS
    'What the attempt proved: none (counted when the account was created), pow or integrity (counted when the proof reached verification).';

-- +goose Down
ALTER TABLE identity.registrations DROP COLUMN kind;
