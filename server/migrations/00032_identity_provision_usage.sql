-- +goose Up
CREATE TABLE identity.provision_usage (
    single boolean PRIMARY KEY DEFAULT true CHECK (single),
    bytes bigint NOT NULL
);

-- A row counts 256 bytes beside its message, as the budget of a sender does, so tiny messages reach the cap too.
-- +goose StatementBegin
CREATE FUNCTION identity.count_provision_bytes() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    delta bigint;
BEGIN
    SELECT coalesce(sum(octet_length(message) + 256), 0) INTO delta FROM changed;
    IF TG_OP = 'DELETE' THEN
        delta := -delta;
    END IF;
    IF delta <> 0 THEN
        UPDATE identity.provision_usage SET bytes = bytes + delta;
    END IF;
    RETURN NULL;
END
$$;
-- +goose StatementEnd

CREATE TRIGGER provision_messages_added AFTER INSERT ON identity.provision_messages
    REFERENCING NEW TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION identity.count_provision_bytes();

CREATE TRIGGER provision_messages_removed AFTER DELETE ON identity.provision_messages
    REFERENCING OLD TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION identity.count_provision_bytes();

INSERT INTO identity.provision_usage (bytes)
SELECT coalesce(sum(octet_length(message) + 256), 0) FROM identity.provision_messages;

-- +goose Down
DROP TRIGGER provision_messages_added ON identity.provision_messages;
DROP TRIGGER provision_messages_removed ON identity.provision_messages;
DROP FUNCTION identity.count_provision_bytes();
DROP TABLE identity.provision_usage;
