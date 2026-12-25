-- name: GetPack :one
SELECT id, owner_account, ciphertext, created_at FROM catalog.packs WHERE id = $1;

-- name: InsertPack :execrows
INSERT INTO catalog.packs (id, owner_account, ciphertext, created_at)
VALUES ($1, $2, $3, $4)
ON CONFLICT (id) DO NOTHING;

-- name: PackUsage :one
SELECT
    (SELECT coalesce(sum(octet_length(p.ciphertext)), 0) FROM catalog.packs p WHERE p.owner_account = @owner_account)::bigint AS account_bytes,
    u.bytes AS total_bytes
FROM catalog.pack_usage u;

-- name: CountPacksOf :one
SELECT count(*) FROM catalog.packs WHERE owner_account = $1;

-- name: DeletePacksOf :execrows
DELETE FROM catalog.packs WHERE owner_account = $1;
