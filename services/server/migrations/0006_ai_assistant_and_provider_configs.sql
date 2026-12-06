-- +goose Up
ALTER TABLE schedule_items ADD COLUMN idempotency_key TEXT;
ALTER TABLE schedule_items ADD COLUMN idempotency_fingerprint BYTEA;
ALTER TABLE schedule_items ADD CONSTRAINT schedule_create_idempotency_pair CHECK (
 (idempotency_key IS NULL AND idempotency_fingerprint IS NULL) OR
 (idempotency_key IS NOT NULL AND idempotency_fingerprint IS NOT NULL AND length(idempotency_key) BETWEEN 1 AND 200 AND octet_length(idempotency_fingerprint)=32)
);
CREATE UNIQUE INDEX uq_schedule_create_idempotency ON schedule_items(user_id,idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE TABLE user_ai_provider_configs (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 name TEXT NOT NULL CHECK(length(btrim(name)) BETWEEN 1 AND 100),
 is_active BOOLEAN NOT NULL DEFAULT FALSE,
 provider_kind TEXT NOT NULL CHECK(provider_kind IN ('gemini','openai_compat')),
 base_url TEXT NOT NULL, model TEXT NOT NULL,
 api_key_ciphertext BYTEA NOT NULL, api_key_nonce BYTEA NOT NULL, api_key_mask TEXT NOT NULL,
 supports_vision BOOLEAN NOT NULL DEFAULT TRUE, supports_audio BOOLEAN NOT NULL DEFAULT FALSE,
 asr_base_url TEXT NOT NULL DEFAULT '', asr_model TEXT NOT NULL DEFAULT '',
 asr_api_key_ciphertext BYTEA, asr_api_key_nonce BYTEA, asr_api_key_mask TEXT NOT NULL DEFAULT '',
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_user_ai_active ON user_ai_provider_configs(user_id) WHERE is_active=TRUE;
CREATE INDEX idx_user_ai_providers ON user_ai_provider_configs(user_id,created_at,id);
CREATE TRIGGER user_ai_provider_configs_updated_at BEFORE UPDATE ON user_ai_provider_configs FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TABLE ai_assistant_sessions (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(), user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 title TEXT NOT NULL DEFAULT '新对话' CHECK(length(title) BETWEEN 1 AND 100),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(id,user_id)
);
CREATE INDEX idx_ai_sessions_user_updated ON ai_assistant_sessions(user_id,updated_at DESC,id);
CREATE TRIGGER ai_assistant_sessions_updated_at BEFORE UPDATE ON ai_assistant_sessions FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TABLE ai_assistant_messages (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
 session_id UUID NOT NULL REFERENCES ai_assistant_sessions(id) ON DELETE CASCADE,
 user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 role TEXT NOT NULL CHECK(role IN ('user','assistant')),
 content TEXT NOT NULL DEFAULT '', transcript TEXT NOT NULL DEFAULT '',
 attachments_meta JSONB NOT NULL DEFAULT '[]'::jsonb CHECK(jsonb_typeof(attachments_meta)='array'),
 tool_traces JSONB NOT NULL DEFAULT '[]'::jsonb CHECK(jsonb_typeof(tool_traces)='array'),
 action_proposals JSONB NOT NULL DEFAULT '[]'::jsonb CHECK(jsonb_typeof(action_proposals)='array'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY(session_id,user_id) REFERENCES ai_assistant_sessions(id,user_id) ON DELETE CASCADE
);
CREATE INDEX idx_ai_messages_session ON ai_assistant_messages(session_id,user_id,created_at,id);

-- +goose Down
DROP TABLE IF EXISTS ai_assistant_messages;
DROP TABLE IF EXISTS ai_assistant_sessions;
DROP TABLE IF EXISTS user_ai_provider_configs;
DROP INDEX IF EXISTS uq_schedule_create_idempotency;
ALTER TABLE schedule_items DROP CONSTRAINT IF EXISTS schedule_create_idempotency_pair;
ALTER TABLE schedule_items DROP COLUMN IF EXISTS idempotency_fingerprint;
ALTER TABLE schedule_items DROP COLUMN IF EXISTS idempotency_key;
