-- +goose Up
CREATE TABLE registration_codes (
    recipient bytea PRIMARY KEY,
    digest bytea NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    attempts smallint NOT NULL DEFAULT 0,
    delivered boolean NOT NULL DEFAULT false
);
CREATE TABLE registration_sends (
    recipient bytea NOT NULL,
    sent_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX registration_sends_time ON registration_sends(sent_at);
-- +goose Down
DROP TABLE registration_sends;
DROP TABLE registration_codes;
