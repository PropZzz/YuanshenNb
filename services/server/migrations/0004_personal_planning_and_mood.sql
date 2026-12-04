-- +goose Up
-- +goose StatementBegin
CREATE FUNCTION valid_goal_steps(value JSONB) RETURNS BOOLEAN
LANGUAGE SQL IMMUTABLE STRICT AS $$
    SELECT CASE WHEN jsonb_typeof(value) <> 'array' THEN FALSE
    ELSE jsonb_array_length(value) <= 100
    AND jsonb_array_length(value) = (SELECT count(DISTINCT btrim(step->>'id')) FROM jsonb_array_elements(value) AS step)
    AND NOT EXISTS (
        SELECT 1 FROM jsonb_array_elements(value) AS step
        WHERE jsonb_typeof(step) <> 'object'
           OR jsonb_typeof(step->'id') IS DISTINCT FROM 'string'
           OR char_length(btrim(step->>'id')) NOT BETWEEN 1 AND 128
           OR jsonb_typeof(step->'title') IS DISTINCT FROM 'string'
           OR char_length(btrim(step->>'title')) NOT BETWEEN 1 AND 240
           OR jsonb_typeof(step->'completed') IS DISTINCT FROM 'boolean'
    ) END;
$$;
-- +goose StatementEnd
-- +goose StatementBegin
CREATE FUNCTION valid_microtask_tags(value TEXT[]) RETURNS BOOLEAN
LANGUAGE SQL IMMUTABLE STRICT AS $$
    SELECT cardinality(value) <= 20
       AND NOT EXISTS (SELECT 1 FROM unnest(value) AS tag WHERE tag IS NULL OR tag <> btrim(tag) OR char_length(tag) NOT BETWEEN 1 AND 40)
       AND cardinality(value) = (SELECT count(DISTINCT tag) FROM unnest(value) AS tag);
$$;
-- +goose StatementEnd

CREATE TABLE goals (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title TEXT NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 240),
    description TEXT NOT NULL DEFAULT '' CHECK (char_length(description) <= 4000),
    deadline DATE,
    priority TEXT NOT NULL DEFAULT 'P1' CHECK (priority IN ('P0','P1','P2','P3')),
    steps JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (valid_goal_steps(steps)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_goals_user_created ON goals(user_id, created_at DESC, id DESC);
CREATE TRIGGER trg_goals_set_updated_at BEFORE UPDATE ON goals FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE microtasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    goal_id UUID REFERENCES goals(id) ON DELETE SET NULL,
    title TEXT NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 240),
    description TEXT NOT NULL DEFAULT '' CHECK (char_length(description) <= 4000),
    duration_minutes INTEGER NOT NULL DEFAULT 15 CHECK (duration_minutes BETWEEN 1 AND 1440),
    priority TEXT NOT NULL DEFAULT 'P1' CHECK (priority IN ('P0','P1','P2','P3')),
    cognitive_load TEXT NOT NULL DEFAULT 'medium' CHECK (cognitive_load IN ('low','medium','high')),
    tags TEXT[] NOT NULL DEFAULT '{}'::text[] CHECK (valid_microtask_tags(tags)),
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    completed_at TIMESTAMPTZ,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (completed = (completed_at IS NOT NULL))
);
CREATE INDEX idx_microtasks_user_state ON microtasks(user_id, archived, completed, created_at DESC, id DESC);
CREATE INDEX idx_microtasks_goal ON microtasks(goal_id) WHERE goal_id IS NOT NULL;
CREATE TRIGGER trg_microtasks_set_updated_at BEFORE UPDATE ON microtasks FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE mood_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    emotion TEXT NOT NULL CHECK (emotion IN ('Serene','Focused','Fatigued','Anxious','Exhausted')),
    note TEXT NOT NULL DEFAULT '' CHECK (char_length(note) <= 1000),
    kind TEXT NOT NULL DEFAULT 'checkin' CHECK (kind IN ('checkin','breathing')),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_mood_entries_user_recorded ON mood_entries(user_id, recorded_at DESC, id DESC);

-- +goose Down
DROP TABLE IF EXISTS mood_entries;
DROP TABLE IF EXISTS microtasks;
DROP TABLE IF EXISTS goals;
DROP FUNCTION IF EXISTS valid_microtask_tags(TEXT[]);
DROP FUNCTION IF EXISTS valid_goal_steps(JSONB);
