-- +goose Up
CREATE TABLE focus_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    schedule_item_id UUID REFERENCES schedule_items(id) ON DELETE SET NULL,
    goal_id UUID REFERENCES goals(id) ON DELETE SET NULL,
    title TEXT NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 240),
    mode TEXT NOT NULL CHECK (mode IN ('flow', 'countdown')),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ NOT NULL CHECK (ended_at > started_at),
    duration_seconds INTEGER NOT NULL CHECK (duration_seconds BETWEEN 1 AND 86400),
    completed_task BOOLEAN NOT NULL DEFAULT FALSE,
    idempotency_key TEXT CHECK (char_length(idempotency_key) BETWEEN 1 AND 200),
    -- Keep retry identity stable when linked objects are deleted (SET NULL).
    request_fingerprint TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (duration_seconds <= floor(extract(epoch FROM ended_at - started_at)))
);
CREATE UNIQUE INDEX idx_focus_sessions_user_idempotency ON focus_sessions(user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX idx_focus_sessions_user_started ON focus_sessions(user_id, started_at DESC);

CREATE TABLE user_preferences (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    default_focus_minutes INTEGER NOT NULL DEFAULT 25 CHECK (default_focus_minutes BETWEEN 15 AND 90),
    short_break_minutes INTEGER NOT NULL DEFAULT 5 CHECK (short_break_minutes BETWEEN 1 AND 30),
    long_break_minutes INTEGER NOT NULL DEFAULT 15 CHECK (long_break_minutes BETWEEN 5 AND 60),
    long_break_interval INTEGER NOT NULL DEFAULT 4 CHECK (long_break_interval BETWEEN 2 AND 8),
    auto_start_next_focus BOOLEAN NOT NULL DEFAULT FALSE,
    quiet_during_focus BOOLEAN NOT NULL DEFAULT FALSE,
    browser_notifications_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE TRIGGER trg_user_preferences_set_updated_at BEFORE UPDATE ON user_preferences FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- +goose Down
DROP TABLE IF EXISTS user_preferences;
DROP TABLE IF EXISTS focus_sessions;
