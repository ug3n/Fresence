-- +goose Up
CREATE TABLE rooms.log_total (
    shard int PRIMARY KEY,
    bytes bigint NOT NULL
);

-- Statement triggers also count what the previous image writes. A writer keeps its row until it commits, so there are
-- many rows; a transaction stays on one of them, two of its statements cannot deadlock with another transaction's.
-- +goose StatementBegin
CREATE FUNCTION rooms.count_log_total() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    delta bigint;
BEGIN
    IF TG_TABLE_NAME = 'log' THEN
        SELECT coalesce(sum(octet_length(message)), 0) INTO delta FROM changed;
    ELSE
        SELECT coalesce(sum(octet_length(welcome)), 0) INTO delta FROM changed;
    END IF;
    IF TG_OP = 'DELETE' THEN
        delta := -delta;
    END IF;
    IF delta <> 0 THEN
        UPDATE rooms.log_total SET bytes = bytes + delta WHERE shard = (txid_current() % 64)::int;
    END IF;
    RETURN NULL;
END
$$;
-- +goose StatementEnd

CREATE TRIGGER log_total_added AFTER INSERT ON rooms.log
    REFERENCING NEW TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION rooms.count_log_total();

CREATE TRIGGER log_total_removed AFTER DELETE ON rooms.log
    REFERENCING OLD TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION rooms.count_log_total();

CREATE TRIGGER log_total_added AFTER INSERT ON rooms.welcomes
    REFERENCING NEW TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION rooms.count_log_total();

CREATE TRIGGER log_total_removed AFTER DELETE ON rooms.welcomes
    REFERENCING OLD TABLE AS changed FOR EACH STATEMENT EXECUTE FUNCTION rooms.count_log_total();

-- Creating the triggers locked the tables against writes until commit, so the sum misses no row.
INSERT INTO rooms.log_total (shard, bytes)
SELECT shard, CASE shard WHEN 0 THEN
    (SELECT coalesce(sum(octet_length(message)), 0) FROM rooms.log)
    + (SELECT coalesce(sum(octet_length(welcome)), 0) FROM rooms.welcomes)
    ELSE 0 END
FROM generate_series(0, 63) AS shard;

-- +goose Down
DROP TRIGGER log_total_added ON rooms.log;
DROP TRIGGER log_total_removed ON rooms.log;
DROP TRIGGER log_total_added ON rooms.welcomes;
DROP TRIGGER log_total_removed ON rooms.welcomes;
DROP FUNCTION rooms.count_log_total();
DROP TABLE rooms.log_total;
