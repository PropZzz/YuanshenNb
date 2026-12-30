-- +goose Up
-- Retain keys after a goal is deleted so delayed retries cannot recreate it.
CREATE TABLE goal_create_receipts (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    request_key TEXT NOT NULL CHECK (length(request_key) BETWEEN 1 AND 200),
    fingerprint BYTEA NOT NULL CHECK (octet_length(fingerprint) = 32),
    goal_id UUID NOT NULL,
    PRIMARY KEY (user_id, request_key)
);

-- +goose Down
DROP TABLE goal_create_receipts;
