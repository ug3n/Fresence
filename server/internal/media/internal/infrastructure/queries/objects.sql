-- name: InsertObject :exec
INSERT INTO media.objects (id, owner_account, owner_device, kind, size, rooms, created_at, expires_at, opens_for)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9);

-- name: GetObject :one
SELECT id, owner_account, owner_device, kind, size, rooms, created_at, expires_at, opens_for, opened_at
FROM media.objects WHERE id = $1;

-- name: LockObject :one
SELECT id, owner_account, owner_device, kind, size, rooms, created_at, expires_at, opens_for, opened_at
FROM media.objects WHERE id = $1 FOR UPDATE;

-- name: SetObjectExpiry :exec
UPDATE media.objects SET expires_at = $2 WHERE id = $1;

-- name: SetObjectRooms :exec
UPDATE media.objects SET rooms = $2 WHERE id = $1;

-- name: OpenObject :exec
UPDATE media.objects SET opened_at = @opened_at WHERE id = @id AND opens_for = @answerer AND opened_at IS NULL;

-- name: DeleteObject :one
DELETE FROM media.objects WHERE id = $1 RETURNING size;

-- name: ListExpiredObjects :many
SELECT id, owner_account FROM media.objects WHERE expires_at <= $1 AND id > $3 ORDER BY id LIMIT $2;

-- name: ExpireObjectsOf :exec
UPDATE media.objects SET expires_at = @now WHERE owner_account = @account AND expires_at > @now;

-- name: ListObjectsInRoomOf :many
SELECT id, owner_account, owner_device, kind, size, rooms, created_at, expires_at, opens_for, opened_at
FROM media.objects
WHERE owner_account = @account AND rooms @> ARRAY[@room::bytea] AND created_at <= @posted_by
ORDER BY created_at, id
FOR UPDATE;

-- name: StoredBytesTotal :one
SELECT coalesce(sum(size), 0)::bigint FROM media.objects;
