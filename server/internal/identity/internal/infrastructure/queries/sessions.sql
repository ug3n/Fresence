-- name: AddNonce :exec
INSERT INTO identity.auth_nonces (nonce, expires_at) VALUES ($1, $2);

-- name: ConsumeNonce :execrows
DELETE FROM identity.auth_nonces WHERE nonce = $1 AND expires_at > @now;

-- name: DeleteExpiredNonces :execrows
DELETE FROM identity.auth_nonces WHERE expires_at <= @now;

-- name: AddSession :exec
INSERT INTO identity.sessions (token_hash, account_id, device_id, expires_at, platform, app_version) VALUES ($1, $2, $3, $4, $5, $6);

-- name: SessionByTokenHash :one
SELECT account_id, device_id, expires_at FROM identity.sessions WHERE token_hash = $1 AND expires_at > @now;

-- name: TrimDeviceSessions :exec
DELETE FROM identity.sessions WHERE token_hash IN (
    SELECT s.token_hash FROM identity.sessions s WHERE s.account_id = @account_id AND s.device_id = @device_id
    ORDER BY s.expires_at DESC OFFSET @keep
);

-- name: DeleteDeviceSessions :exec
DELETE FROM identity.sessions WHERE account_id = $1 AND device_id = $2;

-- name: DeleteAccountSessions :exec
DELETE FROM identity.sessions WHERE account_id = $1;

-- name: DeleteExpiredSessions :execrows
DELETE FROM identity.sessions WHERE expires_at <= @now;
