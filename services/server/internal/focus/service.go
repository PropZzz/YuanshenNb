// Package focus persists measured segments and current-user workbench preferences.
package focus

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
)

var (
	ErrValidation  = errors.New("invalid measured focus or preferences input")
	ErrLink        = errors.New("focus link is unavailable for current user")
	ErrIdempotency = errors.New("idempotency key was reused with a different payload")
)

type Service struct{ pool *pgxpool.Pool }

func NewService(pool *pgxpool.Pool) *Service { return &Service{pool: pool} }

const sessionColumns = "id,user_id,schedule_item_id,goal_id,title,mode,started_at,ended_at,duration_seconds,completed_task,created_at"

func scanSession(row pgx.Row) (api.FocusSessionDTO, error) {
	var out api.FocusSessionDTO
	err := row.Scan(&out.ID, &out.UserID, &out.ScheduleItemID, &out.GoalID, &out.Title, &out.Mode, &out.StartedAt, &out.EndedAt, &out.DurationSeconds, &out.CompletedTask, &out.CreatedAt)
	out.StartedAt, out.EndedAt, out.CreatedAt = out.StartedAt.UTC(), out.EndedAt.UTC(), out.CreatedAt.UTC()
	return out, err
}

func (s *Service) List(ctx context.Context, user uuid.UUID, from, to time.Time, limit int) ([]api.FocusSessionDTO, error) {
	if limit == 0 {
		limit = 100
	}
	if limit < 1 || limit > 500 || (!from.IsZero() && !to.IsZero() && !to.After(from)) {
		return nil, ErrValidation
	}
	var lower, upper *time.Time
	if !from.IsZero() {
		lower = &from
	}
	if !to.IsZero() {
		upper = &to
	}
	rows, err := s.pool.Query(ctx, "SELECT "+sessionColumns+" FROM focus_sessions WHERE user_id=$1 AND ($2::timestamptz IS NULL OR started_at >= $2) AND ($3::timestamptz IS NULL OR started_at < $3) ORDER BY started_at DESC,id DESC LIMIT $4", user, lower, upper, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []api.FocusSessionDTO{}
	for rows.Next() {
		item, e := scanSession(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, item)
	}
	return out, rows.Err()
}

// Record serializes a user's writes with calendar mutations. Link locks retain
// ownership until commit; a retry never revalidates now-deleted linked objects.
func (s *Service) Record(ctx context.Context, user uuid.UUID, in api.RecordFocusSessionRequest, key string) (api.FocusSessionDTO, bool, error) {
	var empty api.FocusSessionDTO
	title := strings.TrimSpace(in.Title)
	if utf8.RuneCountInString(title) < 1 || utf8.RuneCountInString(title) > 240 || (in.Mode != "flow" && in.Mode != "countdown") || in.StartedAt.IsZero() || in.EndedAt.IsZero() || !in.EndedAt.After(in.StartedAt) || in.DurationSeconds < 1 || in.DurationSeconds > 86400 || float64(in.DurationSeconds) > in.EndedAt.Sub(in.StartedAt).Seconds() || utf8.RuneCountInString(key) > 200 || (key != "" && strings.TrimSpace(key) == "") {
		return empty, false, ErrValidation
	}
	in.StartedAt, in.EndedAt = in.StartedAt.UTC(), in.EndedAt.UTC()
	raw, err := json.Marshal(in)
	if err != nil {
		return empty, false, err
	}
	hash := sha256.Sum256(raw)
	fingerprint := hex.EncodeToString(hash[:])
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return empty, false, err
	}
	defer tx.Rollback(ctx)
	var locked uuid.UUID
	if err = tx.QueryRow(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", user).Scan(&locked); err != nil {
		return empty, false, err
	}
	if key != "" {
		var existingFingerprint string
		err = tx.QueryRow(ctx, "SELECT request_fingerprint FROM focus_sessions WHERE user_id=$1 AND idempotency_key=$2", user, key).Scan(&existingFingerprint)
		if err == nil {
			if existingFingerprint != fingerprint {
				return empty, false, ErrIdempotency
			}
			out, e := scanSession(tx.QueryRow(ctx, "SELECT "+sessionColumns+" FROM focus_sessions WHERE user_id=$1 AND idempotency_key=$2", user, key))
			if e != nil {
				return empty, false, e
			}
			if e = tx.Commit(ctx); e != nil {
				return empty, false, e
			}
			return out, false, nil
		}
		if !errors.Is(err, pgx.ErrNoRows) {
			return empty, false, err
		}
	}
	for _, link := range []struct {
		table string
		id    *uuid.UUID
	}{{"schedule_items", in.ScheduleItemID}, {"goals", in.GoalID}} {
		if link.id == nil {
			continue
		}
		if err = tx.QueryRow(ctx, "SELECT id FROM "+link.table+" WHERE id=$1 AND user_id=$2 FOR KEY SHARE", *link.id, user).Scan(&locked); err != nil {
			if errors.Is(err, pgx.ErrNoRows) {
				return empty, false, ErrLink
			}
			return empty, false, err
		}
	}
	var nullableKey *string
	if key != "" {
		nullableKey = &key
	}
	out, err := scanSession(tx.QueryRow(ctx, "INSERT INTO focus_sessions(user_id,schedule_item_id,goal_id,title,mode,started_at,ended_at,duration_seconds,completed_task,idempotency_key,request_fingerprint) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11) RETURNING "+sessionColumns, user, in.ScheduleItemID, in.GoalID, title, in.Mode, in.StartedAt, in.EndedAt, in.DurationSeconds, in.CompletedTask, nullableKey, fingerprint))
	if err != nil {
		return empty, false, err
	}
	if err = tx.Commit(ctx); err != nil {
		return empty, false, err
	}
	return out, true, nil
}

func DefaultPreferences(user uuid.UUID) api.UserPreferencesDTO {
	return api.UserPreferencesDTO{UserID: user, UpdateUserPreferencesRequest: api.UpdateUserPreferencesRequest{AutoStartScheduledFocus: true, FocusLeadNoticeMinutes: 5, DefaultFocusMinutes: 25, ShortBreakMinutes: 5, LongBreakMinutes: 15, LongBreakInterval: 4}}
}

const preferenceColumns = "user_id,default_focus_minutes,short_break_minutes,long_break_minutes,long_break_interval,auto_start_next_focus,quiet_during_focus,browser_notifications_enabled,auto_start_scheduled_focus,focus_lead_notice_minutes,updated_at"

func scanPreferences(row pgx.Row) (api.UserPreferencesDTO, error) {
	var out api.UserPreferencesDTO
	var updated time.Time
	err := row.Scan(&out.UserID, &out.DefaultFocusMinutes, &out.ShortBreakMinutes, &out.LongBreakMinutes, &out.LongBreakInterval, &out.AutoStartNextFocus, &out.QuietDuringFocus, &out.BrowserNotificationsEnabled, &out.AutoStartScheduledFocus, &out.FocusLeadNoticeMinutes, &updated)
	if err == nil {
		updated = updated.UTC()
		out.UpdatedAt = &updated
	}
	return out, err
}
func (s *Service) Preferences(ctx context.Context, user uuid.UUID) (api.UserPreferencesDTO, error) {
	out, err := scanPreferences(s.pool.QueryRow(ctx, "SELECT "+preferenceColumns+" FROM user_preferences WHERE user_id=$1", user))
	if errors.Is(err, pgx.ErrNoRows) {
		return DefaultPreferences(user), nil
	}
	return out, err
}
func (s *Service) UpdatePreferences(ctx context.Context, user uuid.UUID, in api.UpdateUserPreferencesRequest) (api.UserPreferencesDTO, bool, error) {
	var empty api.UserPreferencesDTO
	if in.FocusLeadNoticeMinutes < 1 || in.FocusLeadNoticeMinutes > 30 || in.DefaultFocusMinutes < 15 || in.DefaultFocusMinutes > 90 || in.ShortBreakMinutes < 1 || in.ShortBreakMinutes > 30 || in.LongBreakMinutes < 5 || in.LongBreakMinutes > 60 || in.LongBreakInterval < 2 || in.LongBreakInterval > 8 {
		return empty, false, ErrValidation
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return empty, false, err
	}
	defer tx.Rollback(ctx)
	var locked uuid.UUID
	if err = tx.QueryRow(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", user).Scan(&locked); err != nil {
		return empty, false, err
	}
	out, err := scanPreferences(tx.QueryRow(ctx, `INSERT INTO user_preferences(user_id,default_focus_minutes,short_break_minutes,long_break_minutes,long_break_interval,auto_start_next_focus,quiet_during_focus,browser_notifications_enabled,auto_start_scheduled_focus,focus_lead_notice_minutes) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10)
	ON CONFLICT(user_id) DO UPDATE SET default_focus_minutes=EXCLUDED.default_focus_minutes,short_break_minutes=EXCLUDED.short_break_minutes,long_break_minutes=EXCLUDED.long_break_minutes,long_break_interval=EXCLUDED.long_break_interval,auto_start_next_focus=EXCLUDED.auto_start_next_focus,quiet_during_focus=EXCLUDED.quiet_during_focus,browser_notifications_enabled=EXCLUDED.browser_notifications_enabled,auto_start_scheduled_focus=EXCLUDED.auto_start_scheduled_focus,focus_lead_notice_minutes=EXCLUDED.focus_lead_notice_minutes
	WHERE (user_preferences.default_focus_minutes,user_preferences.short_break_minutes,user_preferences.long_break_minutes,user_preferences.long_break_interval,user_preferences.auto_start_next_focus,user_preferences.quiet_during_focus,user_preferences.browser_notifications_enabled,user_preferences.auto_start_scheduled_focus,user_preferences.focus_lead_notice_minutes) IS DISTINCT FROM (EXCLUDED.default_focus_minutes,EXCLUDED.short_break_minutes,EXCLUDED.long_break_minutes,EXCLUDED.long_break_interval,EXCLUDED.auto_start_next_focus,EXCLUDED.quiet_during_focus,EXCLUDED.browser_notifications_enabled,EXCLUDED.auto_start_scheduled_focus,EXCLUDED.focus_lead_notice_minutes)
	RETURNING `+preferenceColumns, user, in.DefaultFocusMinutes, in.ShortBreakMinutes, in.LongBreakMinutes, in.LongBreakInterval, in.AutoStartNextFocus, in.QuietDuringFocus, in.BrowserNotificationsEnabled, in.AutoStartScheduledFocus, in.FocusLeadNoticeMinutes))
	changed := true
	if errors.Is(err, pgx.ErrNoRows) {
		changed = false
		out, err = scanPreferences(tx.QueryRow(ctx, "SELECT "+preferenceColumns+" FROM user_preferences WHERE user_id=$1", user))
	}
	if err != nil {
		return empty, false, err
	}
	if err = tx.Commit(ctx); err != nil {
		return empty, false, err
	}
	return out, changed, nil
}
