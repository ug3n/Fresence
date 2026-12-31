-- name: InsertUpload :exec
INSERT INTO media.uploads (id, owner_account, owner_device, kind, size, rooms, ttl_seconds, created_at, touched_at, token, opens_for, answers)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $8, $9, $10, $11);

-- name: GetUpload :one
SELECT id, owner_account, owner_device, kind, size, rooms, ttl_seconds, created_at, touched_at, finished_at, token, opens_for, answers
FROM media.uploads WHERE id = $1;

-- name: GetUploadByToken :one
SELECT id, owner_account, owner_device, kind, size, rooms, ttl_seconds, created_at, touched_at, finished_at, token, opens_for, answers
FROM media.uploads WHERE owner_account = $1 AND token = $2;

-- name: DeleteUpload :execrows
DELETE FROM media.uploads WHERE id = $1;

-- name: TouchUpload :exec
UPDATE media.uploads SET touched_at = $2 WHERE id = $1;

-- name: FinishUpload :execrows
UPDATE media.uploads SET finished_at = $2, touched_at = $2 WHERE id = $1 AND finished_at IS NULL;

-- name: ListStaleUploads :many
SELECT id, owner_account FROM media.uploads
WHERE finished_at IS NULL AND touched_at <= $1 AND id > $3 ORDER BY id LIMIT $2;

-- name: ListFinishedUploads :many
SELECT id, owner_account FROM media.uploads
WHERE finished_at <= $1 AND id > $3 ORDER BY id LIMIT $2;

-- name: CloseUpload :exec
UPDATE media.uploads SET finished_at = to_timestamp(0), token = NULL WHERE id = $1 AND finished_at IS NULL;

-- name: CloseUploadsCreatedBefore :exec
UPDATE media.uploads SET finished_at = to_timestamp(0), token = NULL WHERE finished_at IS NULL AND created_at <= $1;

-- name: CloseUploadsOf :exec
UPDATE media.uploads SET finished_at = to_timestamp(0) WHERE owner_account = $1;

-- name: UsedBytesTotal :one
-- A closed reservation, dated at the epoch, keeps its bytes in the storage until it is released.
SELECT (
    coalesce((SELECT sum(greatest(o.size, @min_charge::bigint)) FROM media.objects o), 0)
    + coalesce((SELECT sum(greatest(u.size, @min_charge::bigint)) FROM media.uploads u WHERE u.finished_at IS NULL OR u.finished_at = to_timestamp(0)), 0)
)::bigint;

-- name: UsedBytesOf :one
-- One statement: Finish moves bytes from uploads to objects and Close from live to closed, and two reads can
-- miss them in both.
SELECT
    (
        coalesce((SELECT sum(greatest(o.size, @min_charge::bigint)) FROM media.objects o WHERE o.owner_account = @account AND o.kind <> @picture_kind), 0)
        + coalesce((SELECT sum(greatest(u.size, @min_charge::bigint)) FROM media.uploads u WHERE u.owner_account = @account AND u.finished_at IS NULL AND u.kind <> @picture_kind), 0)
    )::bigint AS expiring,
    (
        coalesce((SELECT sum(greatest(o.size, @min_charge::bigint)) FROM media.objects o WHERE o.owner_account = @account AND o.kind = @picture_kind), 0)
        + coalesce((SELECT sum(greatest(u.size, @min_charge::bigint)) FROM media.uploads u WHERE u.owner_account = @account AND u.finished_at IS NULL AND u.kind = @picture_kind), 0)
    )::bigint AS pictures,
    coalesce((SELECT sum(greatest(c.size, @min_charge::bigint)) FROM media.uploads c WHERE c.owner_account = @account AND c.finished_at = to_timestamp(0)), 0)::bigint AS closed;

-- name: CountOpenUploads :one
SELECT count(*)::bigint FROM media.uploads WHERE owner_account = $1 AND finished_at IS NULL;
