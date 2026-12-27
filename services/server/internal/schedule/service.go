// Package schedule owns personal calendar persistence and transactional rescue.
package schedule

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/engine"
)

var (
	ErrNotFound       = errors.New("schedule not found")
	ErrOverlap        = errors.New("schedule overlap")
	ErrManaged        = errors.New("meeting managed by proposal")
	ErrTime           = errors.New("invalid time range")
	ErrRange          = errors.New("range exceeds 62 days")
	ErrPresentation   = errors.New("invalid schedule presentation")
	ErrIdempotency    = errors.New("schedule idempotency key conflicts with another request")
	ErrIdempotencyKey = errors.New("invalid schedule idempotency key")
)

type Service struct{ pool *pgxpool.Pool }

func NewService(pool *pgxpool.Pool) *Service { return &Service{pool} }

const columns = "id,user_id,workspace_id,meeting_proposal_id,title,notes,category,cognitive_load,flexibility,status,start_at,end_at,duration_minutes,deadline_at,reminder_minutes,created_at,updated_at,presentation"

func scan(row pgx.Row) (api.ScheduleItemDTO, error) {
	var it api.ScheduleItemDTO
	err := row.Scan(&it.ID, &it.UserID, &it.WorkspaceID, &it.MeetingProposalID, &it.Title, &it.Notes, &it.Category, &it.CognitiveLoad, &it.Flexibility, &it.Status, &it.StartAt, &it.EndAt, &it.DurationMinutes, &it.DeadlineAt, &it.ReminderMinutes, &it.CreatedAt, &it.UpdatedAt, &it.Presentation)
	if errors.Is(err, pgx.ErrNoRows) {
		return it, ErrNotFound
	}
	return it, err
}

type Querier interface {
	Query(context.Context, string, ...any) (pgx.Rows, error)
	QueryRow(context.Context, string, ...any) pgx.Row
}

func List(ctx context.Context, q Querier, user uuid.UUID, from, to time.Time, cancelled bool) ([]api.ScheduleItemDTO, error) {
	if !to.After(from) {
		return nil, ErrTime
	}
	if to.Sub(from) > 62*24*time.Hour {
		return nil, ErrRange
	}
	rows, err := q.Query(ctx, "SELECT "+columns+" FROM schedule_items WHERE user_id=$1 AND ($4::boolean OR status<>'cancelled') AND time_range && tstzrange($2,$3,'[)') ORDER BY start_at,id", user, from, to, cancelled)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []api.ScheduleItemDTO{}
	for rows.Next() {
		it, e := scan(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, it)
	}
	return out, rows.Err()
}
func (s *Service) List(ctx context.Context, id uuid.UUID, from, to time.Time, cancelled bool) ([]api.ScheduleItemDTO, error) {
	return List(ctx, s.pool, id, from, to, cancelled)
}
func (s *Service) Get(ctx context.Context, user, id uuid.UUID) (api.ScheduleItemDTO, error) {
	return scan(s.pool.QueryRow(ctx, "SELECT "+columns+" FROM schedule_items WHERE id=$1 AND user_id=$2", id, user))
}
func lock(ctx context.Context, tx pgx.Tx, id uuid.UUID) error {
	var got uuid.UUID
	err := tx.QueryRow(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", id).Scan(&got)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	return err
}
func checkConflict(ctx context.Context, q Querier, user, id uuid.UUID, start, end time.Time) error {
	return checkConflictWithMode(ctx, q, user, id, start, end, false)
}

func checkConflictWithMode(ctx context.Context, q Querier, user, id uuid.UUID, start, end time.Time, requireConflictFree bool) error {
	var exists bool
	err := q.QueryRow(ctx, "SELECT EXISTS(SELECT 1 FROM schedule_items WHERE user_id=$1 AND id<>$2 AND status<>'cancelled' AND ($5::boolean OR flexibility='hard_locked' OR category='meeting') AND time_range && tstzrange($3,$4,'[)'))", user, id, start, end, requireConflictFree).Scan(&exists)
	if err != nil {
		return err
	}
	if exists {
		return ErrOverlap
	}
	return nil
}
func (s *Service) Create(ctx context.Context, user uuid.UUID, in api.CreateScheduleItemRequest) (api.ScheduleItemDTO, error) {
	item, _, err := s.CreateWithKey(ctx, user, "", in)
	return item, err
}

// CreateWithKey serializes the receipt with the calendar write under the same
// owner lock. Replays return the same resource without recomputing or writing.
func (s *Service) CreateWithKey(ctx context.Context, user uuid.UUID, key string, in api.CreateScheduleItemRequest) (api.ScheduleItemDTO, bool, error) {
	return s.createWithKey(ctx, user, key, in, false)
}

// CreateConflictFreeWithKey rejects any active overlap while holding the owner
// lock. The transport guard is not part of the payload fingerprint: successful
// replays must still resolve to the original resource before revalidation.
func (s *Service) CreateConflictFreeWithKey(ctx context.Context, user uuid.UUID, key string, in api.CreateScheduleItemRequest) (api.ScheduleItemDTO, bool, error) {
	return s.createWithKey(ctx, user, key, in, true)
}

func (s *Service) createWithKey(ctx context.Context, user uuid.UUID, key string, in api.CreateScheduleItemRequest, requireConflictFree bool) (api.ScheduleItemDTO, bool, error) {
	if len(key) > 200 || strings.TrimSpace(key) != key || strings.ContainsAny(key, "\r\n\t") {
		return api.ScheduleItemDTO{}, false, ErrIdempotencyKey
	}
	if !validPresentation(in.Presentation) {
		return api.ScheduleItemDTO{}, false, ErrPresentation
	}
	if !in.EndAt.After(in.StartAt) || strings.TrimSpace(in.Title) == "" {
		return api.ScheduleItemDTO{}, false, ErrTime
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return api.ScheduleItemDTO{}, false, err
	}
	defer tx.Rollback(ctx)
	if err = lock(ctx, tx, user); err != nil {
		return api.ScheduleItemDTO{}, false, err
	}
	var keyValue *string
	var fingerprint []byte
	if key != "" {
		keyValue = &key
		fingerprint = scheduleCreateFingerprint(in)
		var id uuid.UUID
		var previous []byte
		err = tx.QueryRow(ctx, "SELECT id,idempotency_fingerprint FROM schedule_items WHERE user_id=$1 AND idempotency_key=$2", user, key).Scan(&id, &previous)
		if err == nil {
			if !bytes.Equal(previous, fingerprint) {
				return api.ScheduleItemDTO{}, false, ErrIdempotency
			}
			item, err := scan(tx.QueryRow(ctx, "SELECT "+columns+" FROM schedule_items WHERE id=$1 AND user_id=$2", id, user))
			return item, false, err
		}
		if !errors.Is(err, pgx.ErrNoRows) {
			return api.ScheduleItemDTO{}, false, err
		}
	}
	if requireConflictFree || !in.AllowOverlap {
		if err = checkConflictWithMode(ctx, tx, user, uuid.Nil, in.StartAt, in.EndAt, requireConflictFree); err != nil {
			return api.ScheduleItemDTO{}, false, err
		}
	}
	reminder := 10
	if in.ReminderMinutes != nil {
		reminder = *in.ReminderMinutes
	}
	it, err := scan(tx.QueryRow(ctx, "INSERT INTO schedule_items(user_id,title,notes,category,cognitive_load,flexibility,start_at,end_at,deadline_at,reminder_minutes,presentation,idempotency_key,idempotency_fingerprint) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13) RETURNING "+columns, user, in.Title, in.Notes, in.Category, in.CognitiveLoad, in.Flexibility, in.StartAt, in.EndAt, in.DeadlineAt, reminder, presentationValue(in.Presentation), keyValue, fingerprint))
	if err != nil {
		return it, false, err
	}
	err = tx.Commit(ctx)
	return it, err == nil, err
}

func scheduleCreateFingerprint(in api.CreateScheduleItemRequest) []byte {
	in.StartAt = in.StartAt.UTC()
	in.EndAt = in.EndAt.UTC()
	if in.DeadlineAt != nil {
		value := in.DeadlineAt.UTC()
		in.DeadlineAt = &value
	}
	if in.ReminderMinutes == nil {
		value := 10
		in.ReminderMinutes = &value
	}
	in.Presentation = presentationValue(in.Presentation)
	raw, _ := json.Marshal(in)
	hash := sha256.Sum256(raw)
	return hash[:]
}
func managedChange(item api.ScheduleItemDTO, in api.UpdateScheduleItemRequest) bool {
	return item.MeetingProposalID != nil && (in.Title != nil || in.Category != nil || in.CognitiveLoad != nil || in.Flexibility != nil || in.StartAt != nil || in.EndAt != nil || in.DeadlineAt.Set || in.ClearDeadline != nil || (in.Status != nil && *in.Status != "completed"))
}
func (s *Service) Update(ctx context.Context, user, id uuid.UUID, in api.UpdateScheduleItemRequest) (api.ScheduleItemDTO, error) {
	return s.UpdateIfUnmodified(ctx, user, id, nil, in)
}

func (s *Service) UpdateIfUnmodified(ctx context.Context, user, id uuid.UUID, expected *time.Time, in api.UpdateScheduleItemRequest) (api.ScheduleItemDTO, error) {
	return s.updateIfUnmodified(ctx, user, id, expected, in, false)
}

// UpdateConflictFreeIfUnmodified combines the exact version check and any-overlap
// guard in the same owner-locked transaction as the update.
func (s *Service) UpdateConflictFreeIfUnmodified(ctx context.Context, user, id uuid.UUID, expected *time.Time, in api.UpdateScheduleItemRequest) (api.ScheduleItemDTO, error) {
	return s.updateIfUnmodified(ctx, user, id, expected, in, true)
}

func (s *Service) updateIfUnmodified(ctx context.Context, user, id uuid.UUID, expected *time.Time, in api.UpdateScheduleItemRequest, requireConflictFree bool) (api.ScheduleItemDTO, error) {
	if !validPresentation(in.Presentation) {
		return api.ScheduleItemDTO{}, ErrPresentation
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return api.ScheduleItemDTO{}, err
	}
	defer tx.Rollback(ctx)
	if err = lock(ctx, tx, user); err != nil {
		return api.ScheduleItemDTO{}, err
	}
	it, err := scan(tx.QueryRow(ctx, "SELECT "+columns+" FROM schedule_items WHERE id=$1 AND user_id=$2 FOR UPDATE", id, user))
	if err != nil {
		return it, err
	}
	if expected != nil && !it.UpdatedAt.Equal(*expected) {
		return it, ErrStale
	}
	if managedChange(it, in) {
		return it, ErrManaged
	}
	if in.Title != nil {
		it.Title = *in.Title
	}
	if in.Notes != nil {
		it.Notes = *in.Notes
	}
	if in.Presentation != nil {
		it.Presentation = in.Presentation
	}
	if in.Category != nil {
		it.Category = *in.Category
	}
	if in.CognitiveLoad != nil {
		it.CognitiveLoad = *in.CognitiveLoad
	}
	if in.Flexibility != nil {
		it.Flexibility = *in.Flexibility
	}
	if in.Status != nil {
		it.Status = *in.Status
	}
	if in.StartAt != nil {
		it.StartAt = *in.StartAt
	}
	if in.EndAt != nil {
		it.EndAt = *in.EndAt
	}
	if in.ReminderMinutes != nil {
		it.ReminderMinutes = *in.ReminderMinutes
	}
	if in.ShouldClearDeadline() {
		it.DeadlineAt = nil
	} else if in.DeadlineAt.Set {
		it.DeadlineAt = &in.DeadlineAt.Value
	}
	if !it.EndAt.After(it.StartAt) || strings.TrimSpace(it.Title) == "" {
		return it, ErrTime
	}
	if it.Status != "cancelled" && (requireConflictFree || in.AllowOverlap == nil || !*in.AllowOverlap) {
		if err = checkConflictWithMode(ctx, tx, user, id, it.StartAt, it.EndAt, requireConflictFree); err != nil {
			return it, err
		}
	}
	it, err = scan(tx.QueryRow(ctx, "UPDATE schedule_items SET title=$3,notes=$4,category=$5,cognitive_load=$6,flexibility=$7,status=$8,start_at=$9,end_at=$10,deadline_at=$11,reminder_minutes=$12,presentation=$13 WHERE id=$1 AND user_id=$2 RETURNING "+columns, id, user, it.Title, it.Notes, it.Category, it.CognitiveLoad, it.Flexibility, it.Status, it.StartAt, it.EndAt, it.DeadlineAt, it.ReminderMinutes, presentationValue(it.Presentation)))
	if err != nil {
		return it, err
	}
	return it, tx.Commit(ctx)
}

func presentationValue(value *api.SchedulePresentation) *api.SchedulePresentation {
	if value == nil {
		return &api.SchedulePresentation{}
	}
	return value
}
func validPresentation(value *api.SchedulePresentation) bool {
	if value == nil {
		return true
	}
	switch value.AttributeTag {
	case "", "review", "collaboration", "coding", "research", "routine", "study", "homework", "exam", "meeting", "project", "recovery":
	default:
		return false
	}
	return utf8.RuneCountInString(value.GoalID) <= 128 && utf8.RuneCountInString(value.GoalTitle) <= 240 && ((strings.TrimSpace(value.GoalID) == "") == (strings.TrimSpace(value.GoalTitle) == ""))
}
func (s *Service) Delete(ctx context.Context, user, id uuid.UUID) error {
	return s.DeleteIfUnmodified(ctx, user, id, nil)
}

func (s *Service) DeleteIfUnmodified(ctx context.Context, user, id uuid.UUID, expected *time.Time) error {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	if err = lock(ctx, tx, user); err != nil {
		return err
	}
	it, err := scan(tx.QueryRow(ctx, "SELECT "+columns+" FROM schedule_items WHERE id=$1 AND user_id=$2 FOR UPDATE", id, user))
	if err != nil {
		return err
	}
	if expected != nil && !it.UpdatedAt.Equal(*expected) {
		return ErrStale
	}
	if it.MeetingProposalID != nil {
		return ErrManaged
	}
	if _, err = tx.Exec(ctx, "UPDATE schedule_items SET status='cancelled' WHERE id=$1 AND user_id=$2", id, user); err != nil {
		return err
	}
	return tx.Commit(ctx)
}
func ToEngine(items []api.ScheduleItemDTO) []engine.ScheduleItemSnapshot {
	out := make([]engine.ScheduleItemSnapshot, len(items))
	for i, it := range items {
		goalID := ""
		if it.Presentation != nil {
			goalID = it.Presentation.GoalID
		}
		out[i] = engine.ScheduleItemSnapshot{ID: it.ID, UserID: it.UserID, WorkspaceID: it.WorkspaceID, ProposalID: it.MeetingProposalID, Title: it.Title, Notes: it.Notes, Category: engine.ScheduleCategory(it.Category), CognitiveLoad: engine.CognitiveLoad(it.CognitiveLoad), Flexibility: engine.Flexibility(it.Flexibility), Status: engine.ScheduleStatus(it.Status), StartAt: it.StartAt, EndAt: it.EndAt, DurationMinutes: it.DurationMinutes, DeadlineAt: it.DeadlineAt, ReminderMinutes: it.ReminderMinutes, GoalID: goalID, UpdatedAt: it.UpdatedAt}
	}
	return out
}

// ListWithBaseline keeps the visible items and the 48-hour rescue version on
// one database snapshot, even when a concurrent edit commits between reads.
func (s *Service) ListWithBaseline(ctx context.Context, user uuid.UUID, from, to time.Time, cancelled bool) (api.ScheduleItemListResponse, error) {
	var out api.ScheduleItemListResponse
	opts := pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly}
	err := pgx.BeginTxFunc(ctx, s.pool, opts, func(tx pgx.Tx) error {
		items, err := List(ctx, tx, user, from, to, cancelled)
		if err != nil {
			return err
		}
		day, version, err := baseline(ctx, tx, user, from)
		if err != nil {
			return err
		}
		out = api.ScheduleItemListResponse{Items: items, BaselineLocalDay: day, BaselineVersion: version}
		return nil
	})
	if err != nil {
		return api.ScheduleItemListResponse{}, err
	}
	return out, nil
}

func (s *Service) Baseline(ctx context.Context, user uuid.UUID, at time.Time) (string, string, error) {
	return baseline(ctx, s.pool, user, at)
}

func baseline(ctx context.Context, q Querier, user uuid.UUID, at time.Time) (string, string, error) {
	var zone string
	if err := q.QueryRow(ctx, "SELECT timezone FROM users WHERE id=$1", user).Scan(&zone); err != nil {
		return "", "", err
	}
	loc, err := time.LoadLocation(zone)
	if err != nil {
		return "", "", err
	}
	day := at.In(loc).Format("2006-01-02")
	from, to, err := engine.RescueWindowUTC(day, zone)
	if err != nil {
		return "", "", err
	}
	items, err := List(ctx, q, user, from, to, false)
	return day, engine.ComputeBaselineVersion(day, ToEngine(items)), err
}
