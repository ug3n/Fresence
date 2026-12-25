-- +goose Up
CREATE SCHEMA IF NOT EXISTS stats;

CREATE TABLE stats.activity (
    account_id bytea NOT NULL,
    day date NOT NULL,
    kind text NOT NULL,
    PRIMARY KEY (account_id, day, kind)
);

CREATE INDEX activity_day ON stats.activity (day, account_id);

CREATE TABLE stats.daily_stats (
    day date PRIMARY KEY,
    dau bigint NOT NULL,
    wau bigint NOT NULL,
    mau bigint NOT NULL,
    new_accounts bigint NOT NULL,
    accounts_total bigint NOT NULL,
    rooms_total bigint NOT NULL,
    media_bytes bigint NOT NULL,
    activated_device bigint NOT NULL,
    activated_room bigint NOT NULL,
    activated_card bigint NOT NULL,
    computed_at timestamptz NOT NULL
);

CREATE TABLE stats.cohorts (
    signup_day date NOT NULL,
    day_offset integer NOT NULL,
    active bigint NOT NULL,
    PRIMARY KEY (signup_day, day_offset)
);

-- Roles are cluster-wide: the role may already exist, and creating it needs CREATEROLE, so a migrating user
-- without it fails here instead of leaving the dashboards without access.
-- +goose StatementBegin
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'fresence_stats') THEN
        CREATE ROLE fresence_stats NOLOGIN;
    END IF;
END
$$;
-- +goose StatementEnd

GRANT USAGE ON SCHEMA stats TO fresence_stats;
GRANT SELECT ON stats.daily_stats, stats.cohorts TO fresence_stats;

-- +goose Down
DROP SCHEMA stats CASCADE;
