-- +goose Up
CREATE TABLE delivery.notice (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    id bytea NOT NULL,
    body text NOT NULL,
    sent_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL
);

-- +goose Down
DROP TABLE delivery.notice;
