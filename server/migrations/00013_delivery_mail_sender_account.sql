-- +goose Up
ALTER TABLE delivery.mail ADD COLUMN sender_account bytea;

-- +goose Down
ALTER TABLE delivery.mail DROP COLUMN sender_account;
