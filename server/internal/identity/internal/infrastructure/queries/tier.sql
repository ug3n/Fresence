-- name: MarkLinked :execrows
UPDATE identity.accounts SET linked_at = @now
WHERE id = ANY(@ids::bytea[]) AND linked_at IS NULL AND erased_at IS NULL;

-- name: AccountLinked :one
SELECT (linked_at IS NOT NULL)::boolean AS linked FROM identity.accounts WHERE id = $1 AND erased_at IS NULL;
