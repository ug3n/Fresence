-- +goose Up
ALTER TABLE identity.accounts ADD COLUMN linked_at timestamptz;
ALTER TABLE identity.accounts ADD COLUMN registered_with text NOT NULL DEFAULT 'legacy';

COMMENT ON COLUMN identity.accounts.linked_at IS
    'Set once, when the account is a member of a room with another live member; never cleared. Null means unlinked.';
COMMENT ON COLUMN identity.accounts.registered_with IS
    'How the account proved itself at registration: legacy (no proof), later pow or integrity.';

UPDATE identity.accounts a SET linked_at = now()
WHERE EXISTS (
    SELECT 1 FROM rooms.members m
    JOIN rooms.members o ON o.room_id = m.room_id AND o.account_id <> m.account_id
    WHERE m.account_id = a.id
      AND NOT EXISTS (SELECT 1 FROM rooms.gone_accounts g WHERE g.account_id = o.account_id)
);

-- +goose Down
ALTER TABLE identity.accounts DROP COLUMN registered_with;
ALTER TABLE identity.accounts DROP COLUMN linked_at;
