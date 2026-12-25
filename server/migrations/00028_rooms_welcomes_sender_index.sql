-- +goose Up
CREATE INDEX welcomes_sender ON rooms.welcomes (sender_account);

-- +goose Down
DROP INDEX rooms.welcomes_sender;
