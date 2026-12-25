-- name: CountAccounts :one
SELECT count(*) FROM identity.accounts WHERE erased_at IS NULL;

-- name: CountActiveDevicesByClient :many
SELECT platform, app_version, count(*)::bigint AS devices
FROM (
    SELECT DISTINCT ON (account_id, device_id) platform, app_version
    FROM identity.sessions
    WHERE expires_at > @now
    ORDER BY account_id, device_id, expires_at DESC
) latest
GROUP BY platform, app_version
ORDER BY platform, app_version;
