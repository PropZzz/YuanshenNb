-- +goose Up
-- Review filters by the scheduled local day, independently of application time.
CREATE INDEX idx_rescue_snapshots_period ON rescue_snapshots (user_id, local_day);

-- +goose Down
DROP INDEX idx_rescue_snapshots_period;
