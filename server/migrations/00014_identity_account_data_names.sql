-- +goose Up
ALTER TABLE identity.account_data ADD COLUMN name bytea NOT NULL DEFAULT '\x636f6e74656e74';
ALTER TABLE identity.account_data DROP CONSTRAINT account_data_pkey;
ALTER TABLE identity.account_data ADD PRIMARY KEY (account_id, name);

-- +goose Down
DELETE FROM identity.account_data WHERE name <> '\x636f6e74656e74';
ALTER TABLE identity.account_data DROP CONSTRAINT account_data_pkey;
ALTER TABLE identity.account_data ADD PRIMARY KEY (account_id);
ALTER TABLE identity.account_data DROP COLUMN name;
