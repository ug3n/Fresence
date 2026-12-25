-- +goose Up
ALTER TABLE delivery.push_targets DROP CONSTRAINT push_targets_token_key;
CREATE UNIQUE INDEX push_targets_token ON delivery.push_targets (token) WHERE token <> '';

-- +goose Down
DELETE FROM delivery.push_targets WHERE token = '';
DROP INDEX delivery.push_targets_token;
ALTER TABLE delivery.push_targets ADD CONSTRAINT push_targets_token_key UNIQUE (token);
