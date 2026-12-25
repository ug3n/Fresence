-- name: TakeUploadLease :execrows
INSERT INTO media.upload_locks (upload_id, holder, expires_at)
VALUES (@upload_id, @holder, now() + make_interval(secs => @ttl_seconds::float8))
ON CONFLICT (upload_id) DO UPDATE
SET holder = EXCLUDED.holder, expires_at = EXCLUDED.expires_at, release_requested = false
WHERE media.upload_locks.expires_at <= now();

-- name: RenewUploadLease :one
UPDATE media.upload_locks
SET expires_at = now() + make_interval(secs => @ttl_seconds::float8)
WHERE upload_id = @upload_id AND holder = @holder AND expires_at > now()
RETURNING release_requested;

-- name: RequestUploadLeaseRelease :exec
UPDATE media.upload_locks SET release_requested = true WHERE upload_id = $1 AND expires_at > now();

-- name: DropUploadLease :exec
DELETE FROM media.upload_locks WHERE upload_id = $1 AND holder = $2;

-- name: PurgeUploadLeases :exec
DELETE FROM media.upload_locks WHERE expires_at < now() - interval '1 hour';
