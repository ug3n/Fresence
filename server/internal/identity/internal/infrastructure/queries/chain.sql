-- name: CreateAccount :execrows
INSERT INTO identity.accounts (id, created_at, registered_with) VALUES ($1, $2, $3)
ON CONFLICT (id) DO NOTHING;

-- name: AccountErased :one
SELECT (erased_at IS NOT NULL)::boolean AS erased FROM identity.accounts WHERE id = $1;

-- name: LockAccount :one
SELECT id FROM identity.accounts WHERE id = $1 AND erased_at IS NULL FOR UPDATE;

-- name: AccountState :one
SELECT head_seq, closed FROM identity.accounts WHERE id = $1 AND erased_at IS NULL;

-- name: SetAccountHead :exec
UPDATE identity.accounts SET head_seq = $2 WHERE id = $1;

-- name: MarkAccountClosed :exec
UPDATE identity.accounts SET closed = true WHERE id = $1;

-- name: ListAccountHeads :many
SELECT id, head_seq FROM identity.accounts WHERE id = ANY(@ids::bytea[]) AND erased_at IS NULL;

-- name: MarkDeviceRevoked :exec
UPDATE identity.device_owners SET revoked = true WHERE account_id = $1 AND device_id = $2;

-- name: DeviceLive :one
SELECT EXISTS (
    SELECT 1 FROM identity.device_owners WHERE device_id = $1 AND account_id = $2 AND NOT revoked
);

-- name: DeviceActive :one
SELECT EXISTS (
    SELECT 1 FROM identity.device_owners d JOIN identity.accounts a ON a.id = d.account_id
    WHERE d.device_id = $1 AND d.account_id = $2 AND NOT d.revoked AND NOT a.closed AND a.erased_at IS NULL
);

-- name: ActiveOwners :many
SELECT d.device_id, d.account_id FROM identity.device_owners d JOIN identity.accounts a ON a.id = d.account_id
WHERE d.device_id = ANY(@devices::bytea[]) AND NOT d.revoked AND NOT a.closed AND a.erased_at IS NULL;

-- name: EraseAccount :execrows
UPDATE identity.accounts SET erased_at = $2 WHERE id = $1 AND erased_at IS NULL;

-- name: AddLink :exec
INSERT INTO identity.links (account_id, seq, link, signer, sig, verifier_sig)
VALUES ($1, $2, $3, $4, $5, $6);

-- name: ListLinksAfter :many
SELECT seq, link, signer, sig, verifier_sig FROM identity.links
WHERE account_id = $1 AND seq > $2
ORDER BY seq;

-- name: ClaimDevice :one
INSERT INTO identity.device_owners (device_id, account_id) VALUES ($1, $2)
ON CONFLICT (device_id) DO UPDATE SET account_id = identity.device_owners.account_id
RETURNING account_id;

-- name: DeviceOwner :one
SELECT account_id FROM identity.device_owners WHERE device_id = $1;

-- name: DeleteDeviceOwners :exec
DELETE FROM identity.device_owners WHERE account_id = $1;

