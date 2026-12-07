-- +goose Up
-- +goose StatementBegin
-- 数据保留策略：用户可设置原始生理样本的保留天数。
-- 0 表示永久保留（默认），刻意选择"默认不删"以免用户被静默删除吓到。
-- 非零值下限 30 天：防止误设为极短周期导致数据瞬间清空。
ALTER TABLE user_preferences
    ADD COLUMN biometric_retention_days INTEGER NOT NULL DEFAULT 0
        CHECK (biometric_retention_days = 0 OR biometric_retention_days BETWEEN 30 AND 3650);
-- +goose StatementEnd

-- +goose StatementBegin
-- 清理审计：每次自动或手动清理都留痕，用户与运维都可追溯。
CREATE TABLE retention_runs (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    retention_days  INTEGER NOT NULL CHECK (retention_days BETWEEN 30 AND 3650),
    deleted_samples INTEGER NOT NULL DEFAULT 0 CHECK (deleted_samples >= 0),
    cutoff_at       TIMESTAMPTZ NOT NULL,
    trigger_source  TEXT NOT NULL CHECK (trigger_source IN ('scheduled', 'manual')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_retention_runs_user_created ON retention_runs(user_id, created_at DESC);
-- +goose StatementEnd

-- +goose Down
DROP TABLE retention_runs;
ALTER TABLE user_preferences DROP COLUMN biometric_retention_days;
