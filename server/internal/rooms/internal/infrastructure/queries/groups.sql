-- name: InsertGroup :exec
INSERT INTO rooms.groups (id, epoch, head_seq, created_at, creator_account) VALUES ($1, 0, 0, $2, $3);

-- name: ReserveAccountGroup :exec
INSERT INTO rooms.account_groups (group_id, account_id) VALUES ($1, $2);

-- name: AccountGroupOwner :one
SELECT account_id FROM rooms.account_groups WHERE group_id = $1;

-- name: LockGroup :one
SELECT epoch, head_seq, last_commit_at, log_bytes, log_count, creator_account FROM rooms.groups WHERE id = $1 FOR UPDATE;

-- name: AdvanceMessage :exec
UPDATE rooms.groups SET head_seq = head_seq + 1, log_count = log_count + 1, log_bytes = log_bytes + sqlc.arg(size)::bigint WHERE id = sqlc.arg(id);

-- name: AdvanceCommit :exec
UPDATE rooms.groups SET head_seq = head_seq + 1, epoch = epoch + 1, last_commit_at = sqlc.arg(last_commit_at), log_count = log_count + 1, log_bytes = log_bytes + sqlc.arg(size)::bigint
WHERE id = sqlc.arg(id);

-- name: GroupHead :one
SELECT epoch, head_seq, expired_seq FROM rooms.groups WHERE id = $1;

-- name: CountRooms :one
SELECT count(*) FROM rooms.groups g WHERE NOT EXISTS (SELECT 1 FROM rooms.account_groups a WHERE a.group_id = g.id);

-- name: RoomCreator :one
SELECT g.creator_account FROM rooms.groups g
WHERE g.id = $1 AND NOT EXISTS (SELECT 1 FROM rooms.account_groups a WHERE a.group_id = g.id);

-- name: AddLogEntry :exec
WITH share AS (
    INSERT INTO rooms.log_shares (group_id, sender_device, log_bytes)
    VALUES (sqlc.arg(group_id), sqlc.arg(sender_device), octet_length(sqlc.arg(message)::bytea))
    ON CONFLICT (group_id, sender_device) DO UPDATE SET log_bytes = rooms.log_shares.log_bytes + EXCLUDED.log_bytes
)
INSERT INTO rooms.log (group_id, seq, epoch, kind, sender_device, message, created_at, slot)
VALUES (sqlc.arg(group_id), sqlc.arg(seq), sqlc.arg(epoch), sqlc.arg(kind), sqlc.arg(sender_device), sqlc.arg(message), sqlc.arg(created_at), sqlc.narg(slot));

-- name: DropSlot :one
WITH gone AS (
    DELETE FROM rooms.log l
    WHERE l.group_id = sqlc.arg(group_id) AND l.sender_device = sqlc.arg(sender_device) AND l.slot = sqlc.arg(slot)::bytea
    RETURNING l.group_id, l.sender_device, octet_length(l.message)::bigint AS size
), freed AS (
    UPDATE rooms.groups g SET log_bytes = greatest(g.log_bytes - gone.size, 0), log_count = greatest(g.log_count - 1, 0)
    FROM gone WHERE g.id = gone.group_id
), share AS (
    UPDATE rooms.log_shares s SET log_bytes = greatest(s.log_bytes - gone.size, 0)
    FROM gone WHERE s.group_id = gone.group_id AND s.sender_device = gone.sender_device
)
SELECT size FROM gone;

-- name: DeviceLogBytes :one
SELECT coalesce(sum(log_bytes), 0)::bigint FROM rooms.log_shares WHERE group_id = $1 AND sender_device = $2;

-- name: LogPageBytes :one
-- The payload bytes of what ListLogAfter returns, without reading a payload. Keep the two page rules the same.
SELECT coalesce(sum(length), 0)::bigint AS bytes FROM (
    SELECT page.length, sum(page.length) OVER (ORDER BY page.seq) AS bytes_through, row_number() OVER (ORDER BY page.seq) AS position
    FROM (
        SELECT l.seq, octet_length(l.message) AS length FROM rooms.log l
        WHERE l.group_id = sqlc.arg(group_id) AND l.seq > sqlc.arg(after)
        ORDER BY l.seq
        LIMIT sqlc.arg(max_entries)
    ) page
) sized
WHERE position = 1 OR bytes_through <= sqlc.arg(max_bytes)::bigint;

-- name: ListLogAfter :many
-- The first entry passes whatever its size: an empty page tells the client the log has ended.
SELECT seq, epoch, kind, message, created_at FROM (
    SELECT page.*, sum(octet_length(page.message)) OVER (ORDER BY page.seq) AS bytes_through, row_number() OVER (ORDER BY page.seq) AS position
    FROM (
        SELECT l.seq, l.epoch, l.kind, l.message, l.created_at FROM rooms.log l
        WHERE l.group_id = sqlc.arg(group_id) AND l.seq > sqlc.arg(after)
        ORDER BY l.seq
        LIMIT sqlc.arg(max_entries)
    ) page
) sized
WHERE position = 1 OR bytes_through <= sqlc.arg(max_bytes)::bigint
ORDER BY seq;

-- name: CountProposals :one
SELECT count(*) FROM rooms.log WHERE group_id = $1 AND epoch = $2 AND sender_device = $3 AND kind = 2;

-- name: HasMessageOfOthersAfter :one
SELECT EXISTS (
    SELECT 1 FROM rooms.log WHERE group_id = sqlc.arg(group_id) AND seq > sqlc.arg(after_seq) AND sender_device <> sqlc.arg(sender_device) AND kind = 1
);

-- name: CommitAt :one
SELECT seq, sender_device, message FROM rooms.log WHERE group_id = $1 AND epoch = $2 AND kind = 3;

-- name: ExpireLog :one
-- The group rows are locked before their entries: DropSlot deletes entries under that lock, the other order deadlocks.
WITH old AS (
    SELECT e.group_id, e.seq FROM rooms.log e WHERE e.created_at < sqlc.arg(before) ORDER BY e.created_at, e.seq LIMIT sqlc.arg(chunk)
), locked AS (
    SELECT g.id FROM rooms.groups g WHERE g.id IN (SELECT old.group_id FROM old) ORDER BY g.id FOR UPDATE
), gone AS (
    DELETE FROM rooms.log l USING old, locked
    WHERE locked.id = old.group_id AND l.group_id = old.group_id AND l.seq = old.seq
    RETURNING l.group_id, l.sender_device, l.seq, octet_length(l.message) AS size
), freed AS (
    UPDATE rooms.groups g SET log_bytes = greatest(g.log_bytes - f.bytes, 0), log_count = greatest(g.log_count - f.entries, 0), expired_seq = greatest(g.expired_seq, f.last_seq)
    FROM (SELECT group_id, sum(size)::bigint AS bytes, count(*) AS entries, max(seq)::bigint AS last_seq FROM gone GROUP BY group_id) f
    WHERE g.id = f.group_id
), shares AS (
    UPDATE rooms.log_shares s SET log_bytes = greatest(s.log_bytes - d.bytes, 0)
    FROM (SELECT group_id, sender_device, sum(size)::bigint AS bytes FROM gone GROUP BY group_id, sender_device) d
    WHERE s.group_id = d.group_id AND s.sender_device = d.sender_device
)
SELECT count(*) FROM gone;

-- name: AccountLogShare :one
SELECT
    (SELECT coalesce(sum(log_bytes), 0) FROM rooms.groups g WHERE g.creator_account = sqlc.arg(account) OR g.id = sqlc.arg(account_group))::bigint AS logs,
    (SELECT coalesce(sum(octet_length(welcome)), 0) FROM rooms.welcomes WHERE sender_account = sqlc.arg(account))::bigint AS welcomes,
    (SELECT coalesce(sum(bytes), 0) FROM rooms.log_total)::bigint AS total;

-- name: TotalLogBytes :one
SELECT coalesce(sum(bytes), 0)::bigint FROM rooms.log_total;

-- name: UpsertRoute :exec
INSERT INTO rooms.routes (group_id, account_id, device_id, state, removed_seq) VALUES ($1, $2, $3, $4, $5)
ON CONFLICT (group_id, account_id, device_id) DO UPDATE SET state = EXCLUDED.state, removed_seq = EXCLUDED.removed_seq;

-- name: RouteState :one
SELECT state FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND device_id = $3;

-- name: DeleteRoute :exec
DELETE FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND device_id = $3;

-- name: ConfirmRoute :execrows
UPDATE rooms.routes SET state = 1 WHERE group_id = $1 AND account_id = $2 AND device_id = $3 AND state = 0;

-- name: DeletePendingRoute :exec
DELETE FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND device_id = $3 AND state = 0;

-- name: HasRoute :one
SELECT EXISTS (SELECT 1 FROM rooms.routes WHERE group_id = $1 AND account_id = $2);

-- name: RemovedSeq :one
SELECT COALESCE(max(removed_seq), 0)::bigint FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND state = 2;

-- name: DeviceRemovedSeq :one
SELECT removed_seq FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND device_id = $3 AND state = 2;

-- name: RoomsOf :many
SELECT DISTINCT g.id, g.epoch, g.head_seq FROM rooms.groups g
JOIN rooms.routes r ON r.group_id = g.id
WHERE r.account_id = $1
ORDER BY g.id;

-- name: ActiveRoomsOf :many
SELECT DISTINCT g.id, g.epoch, g.head_seq FROM rooms.groups g
JOIN rooms.routes r ON r.group_id = g.id
WHERE r.account_id = $1 AND r.state = 1
ORDER BY g.id;

-- name: CountActiveRooms :one
SELECT count(DISTINCT group_id) FROM rooms.routes WHERE account_id = sqlc.arg(account) AND state = 1 AND group_id <> sqlc.arg(account_group);

-- name: DeleteAccountRoutes :exec
DELETE FROM rooms.routes WHERE account_id = $1;

-- name: ActiveAccounts :many
SELECT DISTINCT account_id FROM rooms.routes WHERE group_id = $1 AND state = 1;

-- name: Peers :many
SELECT DISTINCT other.account_id FROM rooms.routes mine
JOIN rooms.routes other ON other.group_id = mine.group_id AND other.state = 1
WHERE mine.account_id = $1 AND mine.state = 1;

-- name: RemoveAccountRoutes :exec
UPDATE rooms.routes SET state = 2, removed_seq = sqlc.arg(removed_seq) WHERE group_id = sqlc.arg(group_id) AND account_id = sqlc.arg(account_id) AND state <> 2;

-- name: SharesGroup :one
SELECT EXISTS (
    SELECT 1 FROM rooms.routes a JOIN rooms.routes b ON a.group_id = b.group_id
    WHERE a.account_id = $1 AND b.account_id = $2 AND a.state = 1 AND b.state = 1
);

-- name: IsActiveAccount :one
SELECT EXISTS (SELECT 1 FROM rooms.routes WHERE group_id = $1 AND account_id = $2 AND state = 1);

-- name: AddWelcome :exec
INSERT INTO rooms.welcomes (group_id, account_id, device_id, key_package_ref, welcome, created_at, sender_account, stranger) VALUES ($1, $2, $3, $4, $5, $6, $7, $8);

-- name: WelcomeLoads :many
SELECT account_id, device_id, count(*) AS total, coalesce(sum(octet_length(welcome)), 0)::bigint AS bytes,
    (count(*) FILTER (WHERE sender_account = sqlc.arg(sender)))::bigint AS from_sender,
    (count(*) FILTER (WHERE stranger))::bigint AS from_strangers,
    coalesce(sum(octet_length(welcome)) FILTER (WHERE stranger), 0)::bigint AS stranger_bytes
FROM rooms.welcomes
WHERE account_id = ANY(sqlc.arg(accounts)::bytea[]) AND device_id = ANY(sqlc.arg(devices)::bytea[])
GROUP BY account_id, device_id;

-- name: AccountsSharingRoom :many
SELECT DISTINCT theirs.account_id FROM rooms.routes mine JOIN rooms.routes theirs ON theirs.group_id = mine.group_id
WHERE mine.account_id = sqlc.arg(account) AND mine.state = 1 AND theirs.state = 1 AND theirs.account_id = ANY(sqlc.arg(others)::bytea[]);

-- name: DevicesAskingToJoin :many
SELECT DISTINCT joiner_account_id, joiner_device_key FROM rooms.join_requests
WHERE group_id = $1 AND joiner_account_id = ANY(sqlc.arg(accounts)::bytea[]) AND joiner_device_key = ANY(sqlc.arg(devices)::bytea[]);

-- name: PendingWelcomeSizes :one
SELECT coalesce(array_agg(id), '{}')::bigint[] AS ids, coalesce(sum(octet_length(welcome)), 0)::bigint AS bytes
FROM rooms.welcomes WHERE account_id = $1 AND device_id = $2;

-- name: ListWelcomes :many
SELECT id, group_id, key_package_ref, welcome FROM rooms.welcomes
WHERE account_id = $1 AND device_id = $2 AND id = ANY(sqlc.arg(ids)::bigint[])
ORDER BY id;

-- name: DeleteAccountWelcomes :exec
DELETE FROM rooms.welcomes WHERE account_id = $1;

-- name: PendingWelcomeGroups :many
SELECT id, group_id FROM rooms.welcomes WHERE account_id = sqlc.arg(account) AND device_id = sqlc.arg(device) AND id = ANY(sqlc.arg(ids)::bigint[]) ORDER BY id;

-- name: AckWelcomes :many
DELETE FROM rooms.welcomes WHERE account_id = $1 AND device_id = $2 AND id = ANY($3::bigint[]) RETURNING group_id;

-- name: ExpireWelcomes :one
-- The pending route of an expired Welcome goes with it: nothing can confirm it any more.
WITH gone AS (
    DELETE FROM rooms.welcomes WHERE id IN (
        SELECT e.id FROM rooms.welcomes e WHERE e.created_at < sqlc.arg(before) LIMIT sqlc.arg(chunk)
    )
    RETURNING id, group_id, account_id, device_id
), unrouted AS (
    DELETE FROM rooms.routes r USING gone
    WHERE r.state = 0 AND r.group_id = gone.group_id AND r.account_id = gone.account_id AND r.device_id = gone.device_id
        AND NOT EXISTS (
            SELECT 1 FROM rooms.welcomes w
            WHERE w.account_id = r.account_id AND w.device_id = r.device_id AND w.group_id = r.group_id
                AND w.id NOT IN (SELECT gone.id FROM gone)
        )
)
SELECT count(*) FROM gone;

-- name: CountCreatedSince :one
SELECT count(*) FROM rooms.groups WHERE creator_account = sqlc.arg(account) AND created_at > sqlc.arg(since);

-- name: InsertInvite :execrows
INSERT INTO rooms.invites (group_id, invite_id, account_id, device_id, expires_at, created_at) VALUES ($1, $2, $3, $4, $5, $6)
ON CONFLICT DO NOTHING;

-- name: CountLiveInvites :one
SELECT count(*) FROM rooms.invites WHERE account_id = $1 AND device_id = $2 AND expires_at > $3;

-- name: LockInvite :one
SELECT account_id, device_id, expires_at FROM rooms.invites WHERE group_id = $1 AND invite_id = $2 FOR UPDATE;

-- name: LockInvitesOf :many
SELECT group_id, invite_id FROM rooms.invites
WHERE account_id = sqlc.arg(account_id) AND (sqlc.narg(device_id)::bytea IS NULL OR device_id = sqlc.narg(device_id))
ORDER BY group_id, invite_id FOR UPDATE;

-- name: DeleteAccountRequests :exec
DELETE FROM rooms.join_requests WHERE joiner_account_id = $1;

-- name: DeleteAccountRefusals :exec
DELETE FROM rooms.join_refusals WHERE account_id = $1;

-- name: DeleteInvite :exec
DELETE FROM rooms.invites WHERE group_id = $1 AND invite_id = $2;

-- name: DropRequestsOf :exec
DELETE FROM rooms.join_requests WHERE group_id = $1 AND joiner_account_id = $2 AND joiner_device_key = $3;

-- name: CountRequests :one
SELECT count(*) AS total, (count(*) FILTER (WHERE joiner_account_id = sqlc.arg(account)))::bigint AS of_account
FROM rooms.join_requests WHERE group_id = sqlc.arg(group_id) AND invite_id = sqlc.arg(invite_id);

-- name: HoldsRequest :one
SELECT EXISTS (
    SELECT 1 FROM rooms.join_requests
    WHERE group_id = $1 AND invite_id = $2 AND request_id = $3 AND joiner_account_id = $4 AND joiner_device_key = $5 AND mac = $6
);

-- name: InsertRequest :execrows
INSERT INTO rooms.join_requests (group_id, invite_id, request_id, joiner_account_id, joiner_device_key, mac, copy_broken, created_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
ON CONFLICT DO NOTHING;

-- name: ListRequests :many
SELECT r.group_id, r.invite_id, r.request_id, r.joiner_account_id, r.joiner_device_key, r.mac, r.copy_broken
FROM rooms.join_requests r JOIN rooms.invites i ON i.group_id = r.group_id AND i.invite_id = r.invite_id
WHERE i.account_id = $1 AND i.device_id = $2 AND i.expires_at > $3
ORDER BY r.created_at, r.request_id;

-- name: ExpireRequests :execrows
DELETE FROM rooms.join_requests r USING (
    SELECT e.group_id, e.invite_id, e.request_id FROM rooms.join_requests e WHERE e.created_at < sqlc.arg(before) LIMIT sqlc.arg(chunk)
) old
WHERE r.group_id = old.group_id AND r.invite_id = old.invite_id AND r.request_id = old.request_id;

-- name: LockExpiredInvites :many
SELECT group_id, invite_id FROM rooms.invites WHERE expires_at < sqlc.arg(before) LIMIT sqlc.arg(chunk) FOR UPDATE SKIP LOCKED;

-- name: RefuseRequest :many
WITH refused AS (
    DELETE FROM rooms.join_requests r WHERE r.group_id = sqlc.arg(group_id) AND r.invite_id = sqlc.arg(invite_id) AND r.request_id = sqlc.arg(request_id)
    RETURNING r.group_id, r.joiner_account_id, r.joiner_device_key, r.request_id
)
INSERT INTO rooms.join_refusals (group_id, account_id, device_id, request_id, created_at)
SELECT group_id, joiner_account_id, joiner_device_key, request_id, sqlc.arg(created_at)::timestamptz FROM refused
ON CONFLICT (group_id, account_id, device_id) DO UPDATE SET request_id = excluded.request_id, created_at = excluded.created_at
RETURNING account_id;

-- name: RefuseRequestsOfInvite :many
WITH refused AS (
    DELETE FROM rooms.join_requests r WHERE r.group_id = sqlc.arg(group_id) AND r.invite_id = sqlc.arg(invite_id)
    RETURNING r.group_id, r.joiner_account_id, r.joiner_device_key, r.request_id
)
INSERT INTO rooms.join_refusals (group_id, account_id, device_id, request_id, created_at)
SELECT group_id, joiner_account_id, joiner_device_key, request_id, sqlc.arg(created_at)::timestamptz FROM refused
ON CONFLICT (group_id, account_id, device_id) DO UPDATE SET request_id = excluded.request_id, created_at = excluded.created_at
RETURNING account_id;

-- name: DropRefusal :exec
DELETE FROM rooms.join_refusals WHERE group_id = $1 AND account_id = $2 AND device_id = $3;

-- name: ListRefusals :many
SELECT group_id, request_id FROM rooms.join_refusals
WHERE account_id = $1 AND device_id = $2
ORDER BY created_at, group_id;

-- name: ExpireRefusals :execrows
DELETE FROM rooms.join_refusals r USING (
    SELECT e.group_id, e.account_id, e.device_id FROM rooms.join_refusals e WHERE e.created_at < sqlc.arg(before) LIMIT sqlc.arg(chunk)
) old
WHERE r.group_id = old.group_id AND r.account_id = old.account_id AND r.device_id = old.device_id;
