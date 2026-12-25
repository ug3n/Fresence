-- +goose Up
CREATE TABLE catalog.pack_usage (
    single boolean PRIMARY KEY DEFAULT true CHECK (single),
    bytes bigint NOT NULL
);

-- Statement triggers: they take the counter row after every row of the statement, so two deleting transactions cannot
-- deadlock over it, and they also count what the previous image writes.
-- +goose StatementBegin
CREATE FUNCTION catalog.count_pack_bytes() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    delta bigint;
BEGIN
    SELECT coalesce(sum(octet_length(ciphertext)), 0) INTO delta FROM changed;
    IF TG_OP = 'DELETE' THEN
        delta := -delta;
    END IF;
    IF delta <> 0 THEN
        UPDATE catalog.pack_usage SET bytes = bytes + delta;
    END IF;
    RETURN NULL;
END
$$;
-- +goose StatementEnd

CREATE TRIGGER packs_added AFTER INSERT ON catalog.packs
    REFERENCING NEW TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION catalog.count_pack_bytes();

CREATE TRIGGER packs_removed AFTER DELETE ON catalog.packs
    REFERENCING OLD TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION catalog.count_pack_bytes();

-- Creating the triggers locked the table against writes until commit, so the sum misses no row.
INSERT INTO catalog.pack_usage (bytes)
SELECT coalesce(sum(octet_length(ciphertext)), 0) FROM catalog.packs;

-- +goose Down
DROP TRIGGER packs_added ON catalog.packs;
DROP TRIGGER packs_removed ON catalog.packs;
DROP FUNCTION catalog.count_pack_bytes();
DROP TABLE catalog.pack_usage;
