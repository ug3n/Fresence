-- +goose Up
CREATE TABLE identity.key_package_usage (
    single boolean PRIMARY KEY DEFAULT true CHECK (single),
    bytes bigint NOT NULL
);

-- Statement triggers: they take the counter row after every row of the statement, so two deleting transactions cannot
-- deadlock over it, and they also count what the previous image writes.
-- +goose StatementBegin
CREATE FUNCTION identity.count_key_package_bytes() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    delta bigint;
BEGIN
    SELECT coalesce(sum(octet_length(key_package)), 0) INTO delta FROM changed;
    IF TG_OP = 'DELETE' THEN
        delta := -delta;
    END IF;
    IF delta <> 0 THEN
        UPDATE identity.key_package_usage SET bytes = bytes + delta;
    END IF;
    RETURN NULL;
END
$$;
-- +goose StatementEnd

CREATE TRIGGER key_packages_added AFTER INSERT ON identity.key_packages
    REFERENCING NEW TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION identity.count_key_package_bytes();

CREATE TRIGGER key_packages_removed AFTER DELETE ON identity.key_packages
    REFERENCING OLD TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION identity.count_key_package_bytes();

-- Creating the triggers locked the table against writes until commit, so the sum misses no row.
INSERT INTO identity.key_package_usage (bytes)
SELECT coalesce(sum(octet_length(key_package)), 0) FROM identity.key_packages;

-- +goose Down
DROP TRIGGER key_packages_added ON identity.key_packages;
DROP TRIGGER key_packages_removed ON identity.key_packages;
DROP FUNCTION identity.count_key_package_bytes();
DROP TABLE identity.key_package_usage;
