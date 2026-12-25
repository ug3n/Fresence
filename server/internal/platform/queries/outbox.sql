-- name: AddOutbox :exec
INSERT INTO platform.outbox (subject, payload, traceparent, created_at) VALUES ($1, $2, $3, $4);

-- name: NotifyOutbox :exec
SELECT pg_notify('outbox', '');

-- name: UnpublishedOutbox :many
SELECT id, subject, payload, traceparent, created_at FROM platform.outbox
WHERE published_at IS NULL
ORDER BY id
LIMIT $1;

-- name: LastUnpublishedOutbox :one
SELECT COALESCE(max(id), 0)::bigint FROM platform.outbox WHERE published_at IS NULL;

-- name: DeleteRelayedOutbox :exec
DELETE FROM platform.outbox WHERE id = ANY(@ids::bigint[]);

-- name: DeletePublishedOutbox :execrows
DELETE FROM platform.outbox WHERE id IN (
    SELECT o.id FROM platform.outbox o WHERE o.published_at IS NOT NULL LIMIT @chunk::int);

-- name: OutboxBacklog :one
SELECT count(*) AS pending, min(created_at)::timestamptz AS oldest FROM platform.outbox
WHERE published_at IS NULL;

-- name: OutboxSpan :one
SELECT COALESCE(max(id) - min(id) + 1, 0)::bigint FROM platform.outbox;

-- name: AddInbox :execrows
INSERT INTO platform.inbox (consumer, msg_id) VALUES ($1, $2) ON CONFLICT DO NOTHING;

-- name: DeleteHandledInbox :execrows
DELETE FROM platform.inbox WHERE (consumer, msg_id) IN (
    SELECT i.consumer, i.msg_id FROM platform.inbox i
    WHERE i.consumer = @consumer AND i.handled_at < @before LIMIT @chunk::int);

-- name: DeleteExpiredInbox :execrows
DELETE FROM platform.inbox WHERE (consumer, msg_id) IN (
    SELECT i.consumer, i.msg_id FROM platform.inbox i WHERE i.handled_at < @before LIMIT @chunk::int);

-- name: DatabaseNow :one
SELECT now()::timestamptz;
