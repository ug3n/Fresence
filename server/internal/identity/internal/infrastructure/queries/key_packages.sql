-- name: AddKeyPackages :exec
INSERT INTO identity.key_packages (account_id, device_id, key_package, created_at)
SELECT @account_id, @device_id, batch.key_package, @created_at
FROM unnest(@key_packages::bytea[]) WITH ORDINALITY AS batch (key_package, position)
ORDER BY batch.position;

-- name: KeyPackageUsage :one
SELECT
    (SELECT count(*) FROM identity.device_owners o WHERE o.account_id = @account_id AND NOT o.revoked)::bigint AS devices,
    (SELECT coalesce(sum(octet_length(k.key_package)), 0) FROM identity.key_packages k WHERE k.account_id = @account_id)::bigint AS account_bytes,
    u.bytes AS total_bytes
FROM identity.key_package_usage u;

-- name: CountKeyPackages :one
SELECT count(*)::bigint FROM identity.key_packages WHERE account_id = $1 AND device_id = $2;

-- name: TakeKeyPackage :one
DELETE FROM identity.key_packages WHERE id = (
    SELECT k.id FROM identity.key_packages k
    WHERE k.account_id = $1 AND k.device_id = $2 AND k.created_at > $3
    ORDER BY k.id LIMIT 1 FOR UPDATE SKIP LOCKED
) RETURNING key_package;

-- name: DeleteDeviceKeyPackagesBefore :execrows
DELETE FROM identity.key_packages WHERE account_id = $1 AND device_id = $2 AND created_at < $3;

-- name: DeleteDeviceKeyPackages :exec
DELETE FROM identity.key_packages WHERE account_id = $1 AND device_id = $2;

-- name: DeleteAccountKeyPackages :exec
DELETE FROM identity.key_packages WHERE account_id = $1;

-- name: UpsertLastResortKeyPackage :exec
INSERT INTO identity.last_resort_key_packages (account_id, device_id, key_package, created_at) VALUES ($1, $2, $3, $4)
ON CONFLICT (account_id, device_id) DO UPDATE SET key_package = excluded.key_package, created_at = excluded.created_at;

-- name: GetLastResortKeyPackage :one
SELECT key_package FROM identity.last_resort_key_packages WHERE account_id = $1 AND device_id = $2;

-- name: DeleteDeviceLastResortKeyPackage :exec
DELETE FROM identity.last_resort_key_packages WHERE account_id = $1 AND device_id = $2;

-- name: DeleteAccountLastResortKeyPackages :exec
DELETE FROM identity.last_resort_key_packages WHERE account_id = $1;

-- name: DeleteKeyPackagesBefore :execrows
DELETE FROM identity.key_packages WHERE id IN (
    SELECT old.id FROM identity.key_packages old WHERE old.created_at <= sqlc.arg(before)
    ORDER BY old.created_at LIMIT sqlc.arg(chunk) FOR UPDATE SKIP LOCKED
);
