-- name: TouchLastSeen :exec
INSERT INTO delivery.last_seen (account_id, seen_at) VALUES ($1, $2)
ON CONFLICT (account_id) DO UPDATE SET seen_at = GREATEST(delivery.last_seen.seen_at, $2);

-- name: ListLastSeen :many
SELECT account_id, seen_at FROM delivery.last_seen WHERE account_id = ANY(@accounts::bytea[]);

-- name: DeleteLastSeen :exec
DELETE FROM delivery.last_seen WHERE account_id = $1;

-- name: TouchDeviceLastSeen :exec
INSERT INTO delivery.device_last_seen (account_id, device_id, seen_at) VALUES ($1, $2, $3)
ON CONFLICT (account_id, device_id) DO UPDATE SET seen_at = GREATEST(delivery.device_last_seen.seen_at, $3);

-- name: ListDeviceLastSeen :many
SELECT device_id, seen_at FROM delivery.device_last_seen WHERE account_id = $1;

-- name: DeleteDeviceLastSeen :exec
DELETE FROM delivery.device_last_seen WHERE account_id = $1 AND device_id = $2;

-- name: DeleteAccountDeviceLastSeen :exec
DELETE FROM delivery.device_last_seen WHERE account_id = $1;
