-- name: GetNotice :one
SELECT id, body, sent_at, ends_at FROM delivery.notice;

-- name: PutNotice :exec
INSERT INTO delivery.notice (id, body, sent_at, ends_at)
VALUES ($1, $2, $3, $4)
ON CONFLICT (singleton) DO UPDATE SET id = excluded.id, body = excluded.body, sent_at = excluded.sent_at, ends_at = excluded.ends_at;

-- name: DeleteNotice :exec
DELETE FROM delivery.notice;
