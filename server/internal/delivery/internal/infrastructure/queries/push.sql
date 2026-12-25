-- name: ForgetPushTokenOfOthers :exec
UPDATE delivery.push_targets SET token = '' WHERE token = @token AND token <> '' AND device_id <> @device_id;

-- name: UpsertPushTarget :exec
INSERT INTO delivery.push_targets (device_id, account_id, provider, token, window_start)
VALUES (@device_id, @account_id, @provider, @token, @now)
ON CONFLICT (device_id) DO UPDATE SET account_id = excluded.account_id, provider = excluded.provider, token = excluded.token;

-- name: ForgetPushToken :exec
UPDATE delivery.push_targets SET token = '' WHERE device_id = $1;

-- name: ForgetPushTokenIf :exec
UPDATE delivery.push_targets SET token = '' WHERE device_id = $1 AND token = $2;

-- name: DeletePushTarget :exec
DELETE FROM delivery.push_targets WHERE device_id = $1;

-- name: DeleteAccountPushTargets :exec
DELETE FROM delivery.push_targets WHERE account_id = $1;

-- name: ListPushDevices :many
SELECT device_id, account_id FROM delivery.push_targets WHERE account_id = ANY(@accounts::bytea[]) AND token <> '';

-- name: ClaimPushes :many
WITH due AS (
    SELECT p.device_id FROM delivery.push_targets AS p
    WHERE p.device_id = ANY($2::bytea[])
      AND p.token <> ''
      AND (p.last_push_at IS NULL OR p.last_push_at <= $1::timestamptz - interval '30 seconds')
      AND (p.window_start <= $1::timestamptz - interval '1 hour' OR p.window_count < 30)
    ORDER BY p.device_id
    FOR UPDATE
)
UPDATE delivery.push_targets AS t SET
    window_start = CASE WHEN t.window_start <= $1::timestamptz - interval '1 hour' THEN $1::timestamptz ELSE t.window_start END,
    window_count = CASE WHEN t.window_start <= $1::timestamptz - interval '1 hour' THEN 1 ELSE t.window_count + 1 END,
    last_push_at = $1::timestamptz
FROM due
WHERE t.device_id = due.device_id
RETURNING t.device_id, t.token;
