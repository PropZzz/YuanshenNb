-- +goose Up
-- Keep assistant habits independent of measured-focus preferences.
-- +goose StatementBegin
CREATE FUNCTION assistant_scheduling_habits_valid(habits JSONB) RETURNS BOOLEAN
LANGUAGE SQL IMMUTABLE STRICT AS $$
 SELECT CASE WHEN jsonb_typeof(habits) = 'array' THEN
  jsonb_array_length(habits) <= 8 AND NOT EXISTS (
   SELECT 1 FROM jsonb_array_elements(habits) AS habit
   WHERE jsonb_typeof(habit) <> 'string'
    OR char_length(btrim(habit #>> '{}')) NOT BETWEEN 1 AND 80
  )
 ELSE FALSE END;
$$;
-- +goose StatementEnd
CREATE TABLE user_assistant_preferences (
 user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
 scheduling_habits JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (assistant_scheduling_habits_valid(scheduling_habits)),
 voice_auto_send BOOLEAN NOT NULL DEFAULT FALSE,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE TRIGGER user_assistant_preferences_updated_at BEFORE UPDATE ON user_assistant_preferences FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- +goose Down
DROP TABLE IF EXISTS user_assistant_preferences;
DROP FUNCTION IF EXISTS assistant_scheduling_habits_valid(JSONB);
