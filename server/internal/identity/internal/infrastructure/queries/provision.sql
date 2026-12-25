-- name: ProvisionChannelState :one
SELECT count(*)::bigint AS messages, COALESCE(max(seq), 0)::int AS last_seq, min(expires_at)::timestamptz AS expires_at
FROM identity.provision_messages WHERE channel_id = $1;

-- name: DeleteProvisionChannel :exec
DELETE FROM identity.provision_messages WHERE channel_id = $1;

-- name: AddProvisionMessage :exec
INSERT INTO identity.provision_messages (channel_id, seq, message, expires_at) VALUES ($1, $2, $3, $4);

-- name: ListProvisionMessages :many
SELECT seq, message FROM identity.provision_messages
WHERE channel_id = $1 AND seq > $2 AND expires_at > $3
ORDER BY seq;

-- name: DeleteExpiredProvisionMessages :execrows
DELETE FROM identity.provision_messages WHERE expires_at <= $1;

-- name: ProvisionUsage :one
SELECT bytes FROM identity.provision_usage;
