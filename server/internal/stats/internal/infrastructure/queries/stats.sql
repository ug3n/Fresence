-- name: AddActivity :exec
WITH guard AS (
    INSERT INTO stats.accounts (account_id) VALUES (@account_id::bytea)
    ON CONFLICT (account_id) DO UPDATE SET account_id = EXCLUDED.account_id
    RETURNING erased_at
), added AS (
    INSERT INTO stats.activity (account_id, day, kind)
    SELECT @account_id::bytea, @day::date, @kind::text FROM guard WHERE erased_at IS NULL
    ON CONFLICT DO NOTHING
    RETURNING account_id, day, kind
)
INSERT INTO stats.first_activation (account_id, kind, day)
SELECT account_id, CASE WHEN kind IN ('room_created', 'room_joined') THEN 'room' ELSE kind END, day
FROM added WHERE kind IN ('device_paired', 'room_created', 'room_joined', 'card_updated')
ON CONFLICT (account_id, kind) DO UPDATE SET day = LEAST(stats.first_activation.day, EXCLUDED.day);

-- name: MarkErased :exec
INSERT INTO stats.accounts (account_id, erased_at) VALUES (@account_id, @erased_at)
ON CONFLICT (account_id) DO UPDATE SET erased_at = coalesce(stats.accounts.erased_at, EXCLUDED.erased_at);

-- name: FinalizeDaysOf :exec
UPDATE stats.daily_stats d SET finalized = true
WHERE EXISTS (SELECT 1 FROM stats.activity a WHERE a.account_id = $1 AND a.day BETWEEN d.day - 29 AND d.day)
   OR EXISTS (SELECT 1 FROM stats.first_activation a WHERE a.account_id = $1 AND a.day = d.day);

-- name: FinalizeCohortsOf :exec
UPDATE stats.cohorts c SET finalized = true
WHERE EXISTS (SELECT 1 FROM stats.activity a WHERE a.account_id = $1 AND a.kind = 'account_created' AND a.day = c.signup_day);

-- name: DeleteActivationOf :exec
DELETE FROM stats.first_activation WHERE account_id = $1;

-- name: LockRollup :exec
SELECT pg_advisory_xact_lock(@key::bigint);

-- name: DeleteActivityOf :exec
DELETE FROM stats.activity WHERE account_id = $1;

-- name: PruneActivity :execrows
DELETE FROM stats.activity WHERE day < @before;

-- name: PruneErased :execrows
DELETE FROM stats.accounts WHERE erased_at < @before;

-- name: TryRollupLock :one
SELECT pg_try_advisory_xact_lock(@key::bigint);

-- name: FirstActivityDay :one
SELECT min(day)::date AS first_day FROM (SELECT min(day) AS day FROM stats.activity UNION ALL SELECT min(day) FROM stats.daily_stats) history;

-- name: ComputedDays :many
SELECT day FROM stats.daily_stats WHERE day BETWEEN @from_day AND @to_day;

-- name: UpsertDay :exec
INSERT INTO stats.daily_stats (
    day, dau, wau, mau, new_accounts, accounts_total, rooms_total, media_bytes,
    activated_device, activated_room, activated_card, computed_at
)
SELECT
    $1::date,
    (SELECT count(DISTINCT w.account_id) FROM stats.activity w WHERE w.day = $1::date),
    (SELECT count(DISTINCT w.account_id) FROM stats.activity w WHERE w.day BETWEEN $1::date - 6 AND $1::date),
    (SELECT count(DISTINCT w.account_id) FROM stats.activity w WHERE w.day BETWEEN $1::date - 29 AND $1::date),
    (SELECT count(*) FROM stats.activity w WHERE w.day = $1::date AND w.kind = 'account_created'),
    $2::bigint,
    $3::bigint,
    $4::bigint,
    (SELECT count(*) FROM stats.first_activation a WHERE a.day = $1::date AND a.kind = 'device_paired'),
    (SELECT count(*) FROM stats.first_activation a WHERE a.day = $1::date AND a.kind = 'room'),
    (SELECT count(*) FROM stats.first_activation a WHERE a.day = $1::date AND a.kind = 'card_updated'),
    $5::timestamptz
ON CONFLICT (day) DO UPDATE SET
    dau = EXCLUDED.dau,
    wau = EXCLUDED.wau,
    mau = EXCLUDED.mau,
    new_accounts = EXCLUDED.new_accounts,
    activated_device = EXCLUDED.activated_device,
    activated_room = EXCLUDED.activated_room,
    activated_card = EXCLUDED.activated_card,
    computed_at = EXCLUDED.computed_at WHERE NOT stats.daily_stats.finalized;

-- name: UpsertCohorts :exec
INSERT INTO stats.cohorts (signup_day, day_offset, active)
SELECT
    $1::date - cohort_offset.day_offset,
    cohort_offset.day_offset,
    (SELECT count(DISTINCT cur.account_id)
        FROM stats.activity signup
        JOIN stats.activity cur ON cur.account_id = signup.account_id AND cur.day = $1::date
        WHERE signup.kind = 'account_created' AND signup.day = $1::date - cohort_offset.day_offset)
FROM unnest($2::int[]) AS cohort_offset (day_offset)
ON CONFLICT (signup_day, day_offset) DO UPDATE SET active = EXCLUDED.active WHERE NOT stats.cohorts.finalized;
