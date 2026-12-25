-- name: BlockingRegistration :many
SELECT created_at FROM identity.registrations
WHERE network = $1 AND kind = $2 AND created_at > $3
ORDER BY created_at DESC
OFFSET sqlc.arg(skip)::bigint LIMIT 1;

-- name: AddRegistration :exec
INSERT INTO identity.registrations (network, kind, account_id, created_at) VALUES ($1, $2, $3, $4);

-- name: DeleteRegistrationsBefore :execrows
DELETE FROM identity.registrations WHERE created_at < $1;
