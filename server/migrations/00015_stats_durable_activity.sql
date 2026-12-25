-- +goose Up
CREATE TABLE stats.accounts (
    account_id bytea PRIMARY KEY,
    erased_at timestamptz
);
INSERT INTO stats.accounts (account_id) SELECT DISTINCT account_id FROM stats.activity;

CREATE TABLE stats.first_activation (
    account_id bytea NOT NULL,
    kind text NOT NULL,
    day date NOT NULL,
    PRIMARY KEY (account_id, kind)
);
INSERT INTO stats.first_activation (account_id, kind, day)
SELECT account_id, CASE WHEN kind IN ('room_created', 'room_joined') THEN 'room' ELSE kind END, min(day)
FROM stats.activity WHERE kind IN ('device_paired', 'room_created', 'room_joined', 'card_updated')
GROUP BY account_id, CASE WHEN kind IN ('room_created', 'room_joined') THEN 'room' ELSE kind END;

ALTER TABLE stats.daily_stats ADD COLUMN finalized boolean NOT NULL DEFAULT false;
ALTER TABLE stats.cohorts ADD COLUMN finalized boolean NOT NULL DEFAULT false;

-- +goose Down
ALTER TABLE stats.cohorts DROP COLUMN finalized;
ALTER TABLE stats.daily_stats DROP COLUMN finalized;
DROP TABLE stats.first_activation;
DROP TABLE stats.accounts;
