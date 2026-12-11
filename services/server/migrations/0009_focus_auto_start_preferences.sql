-- +goose Up
ALTER TABLE user_preferences
    ADD COLUMN auto_start_scheduled_focus BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN focus_lead_notice_minutes INTEGER NOT NULL DEFAULT 5
        CHECK (focus_lead_notice_minutes BETWEEN 1 AND 30);

-- +goose Down
ALTER TABLE user_preferences
    DROP COLUMN focus_lead_notice_minutes,
    DROP COLUMN auto_start_scheduled_focus;
