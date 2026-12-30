// Package planning persists personal planning and mood independently of energy inference.
package planning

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
	"github.com/shixu-app/server/internal/db"
)

var (
	ErrNotFound         = errors.New("planning item not found")
	ErrCreateConflict   = errors.New("goal creation key already used")
	ErrMicrotaskChanged = errors.New("microtask was updated")
	ErrGoalChanged      = errors.New("goal was updated")
	ErrValidation       = errors.New("invalid planning input")
	ErrGoal             = errors.New("goal is unavailable for current user")
)

type Service struct{ pool *pgxpool.Pool }

func NewService(pool *pgxpool.Pool) *Service { return &Service{pool: pool} }

const goalColumns = "id,user_id,title,description,deadline::text,priority,steps,created_at,updated_at"
const taskColumns = "id,user_id,goal_id,title,description,duration_minutes,priority,cognitive_load,tags,completed,completed_at,archived,created_at,updated_at"
const moodColumns = "id,user_id,emotion,note,kind,recorded_at,created_at"

func notFound(err error) error {
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	return err
}
func scanGoal(row pgx.Row) (api.GoalDTO, error) {
	var g api.GoalDTO
	err := row.Scan(&g.ID, &g.UserID, &g.Title, &g.Description, &g.Deadline, &g.Priority, &g.Steps, &g.CreatedAt, &g.UpdatedAt)
	g.CreatedAt, g.UpdatedAt = g.CreatedAt.UTC(), g.UpdatedAt.UTC()
	return g, notFound(err)
}
func scanTask(row pgx.Row) (api.MicrotaskDTO, error) {
	var g api.MicrotaskDTO
	err := row.Scan(&g.ID, &g.UserID, &g.GoalID, &g.Title, &g.Description, &g.DurationMinutes, &g.Priority, &g.CognitiveLoad, &g.Tags, &g.Completed, &g.CompletedAt, &g.Archived, &g.CreatedAt, &g.UpdatedAt)
	g.CreatedAt, g.UpdatedAt = g.CreatedAt.UTC(), g.UpdatedAt.UTC()
	if g.CompletedAt != nil {
		utc := g.CompletedAt.UTC()
		g.CompletedAt = &utc
	}
	return g, notFound(err)
}
func scanMood(row pgx.Row) (api.MoodEntryDTO, error) {
	var g api.MoodEntryDTO
	err := row.Scan(&g.ID, &g.UserID, &g.Emotion, &g.Note, &g.Kind, &g.RecordedAt, &g.CreatedAt)
	g.RecordedAt, g.CreatedAt = g.RecordedAt.UTC(), g.CreatedAt.UTC()
	return g, notFound(err)
}
func textLength(s string, min, max int) bool {
	n := utf8.RuneCountInString(s)
	return n >= min && n <= max
}
func validPriority(p api.Priority) bool { return p == "P0" || p == "P1" || p == "P2" || p == "P3" }
func normalizeGoal(g *api.GoalDTO) error {
	g.Title = strings.TrimSpace(g.Title)
	if !textLength(g.Title, 1, 240) || !textLength(g.Description, 0, 4000) || !validPriority(g.Priority) || len(g.Steps) > 100 {
		return ErrValidation
	}
	if g.Deadline != nil {
		if _, err := time.Parse("2006-01-02", *g.Deadline); err != nil {
			return ErrValidation
		}
	}
	if g.Steps == nil {
		g.Steps = []api.GoalStep{}
	}
	ids := map[string]bool{}
	for i := range g.Steps {
		s := &g.Steps[i]
		s.ID = strings.TrimSpace(s.ID)
		s.Title = strings.TrimSpace(s.Title)
		if !textLength(s.ID, 1, 128) || !textLength(s.Title, 1, 240) || ids[s.ID] {
			return ErrValidation
		}
		ids[s.ID] = true
	}
	return nil
}
func normalizeTask(t *api.MicrotaskDTO) error {
	t.Title = strings.TrimSpace(t.Title)
	if !textLength(t.Title, 1, 240) || !textLength(t.Description, 0, 4000) || t.DurationMinutes < 1 || t.DurationMinutes > 1440 || !validPriority(t.Priority) || len(t.Tags) > 20 {
		return ErrValidation
	}
	if t.CognitiveLoad != "low" && t.CognitiveLoad != "medium" && t.CognitiveLoad != "high" {
		return ErrValidation
	}
	tags := make([]string, 0, len(t.Tags))
	seen := map[string]bool{}
	for _, tag := range t.Tags {
		tag = strings.TrimSpace(tag)
		if tag == "" {
			continue
		}
		if !textLength(tag, 1, 40) {
			return ErrValidation
		}
		if !seen[tag] {
			tags = append(tags, tag)
			seen[tag] = true
		}
	}
	t.Tags = tags
	return nil
}
func (s *Service) ListGoals(ctx context.Context, user uuid.UUID) ([]api.GoalDTO, error) {
	rows, err := s.pool.Query(ctx, "SELECT "+goalColumns+" FROM goals WHERE user_id=$1 ORDER BY created_at DESC,id DESC", user)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []api.GoalDTO{}
	for rows.Next() {
		g, e := scanGoal(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, g)
	}
	return out, rows.Err()
}
func (s *Service) CreateGoal(ctx context.Context, user uuid.UUID, in api.CreateGoalRequest) (api.GoalDTO, error) {
	goal, _, err := s.CreateGoalOnce(ctx, user, in, "")
	return goal, err
}

func (s *Service) CreateGoalOnce(ctx context.Context, user uuid.UUID, in api.CreateGoalRequest, key string) (api.GoalDTO, bool, error) {
	if strings.TrimSpace(key) != key || !textLength(key, 0, 200) {
		return api.GoalDTO{}, false, ErrValidation
	}
	g := api.GoalDTO{Title: in.Title, Description: in.Description, Deadline: in.Deadline, Priority: in.Priority, Steps: in.Steps}
	if g.Priority == "" {
		g.Priority = "P1"
	}
	if err := normalizeGoal(&g); err != nil {
		return g, false, err
	}
	const insert = "INSERT INTO goals(id,user_id,title,description,deadline,priority,steps) VALUES($1,$2,$3,$4,$5::date,$6,$7) RETURNING " + goalColumns
	id := uuid.New()
	if key == "" {
		out, err := scanGoal(s.pool.QueryRow(ctx, insert, id, user, g.Title, g.Description, g.Deadline, g.Priority, g.Steps))
		return out, err == nil, err
	}
	raw, err := json.Marshal(g)
	if err != nil {
		return g, false, err
	}
	hash := sha256.Sum256(raw)
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return g, false, err
	}
	defer tx.Rollback(ctx)
	tag, err := tx.Exec(ctx, "INSERT INTO goal_create_receipts(user_id,request_key,fingerprint,goal_id) VALUES($1,$2,$3,$4) ON CONFLICT DO NOTHING", user, key, hash[:], id)
	if err != nil {
		return g, false, err
	}
	created := tag.RowsAffected() == 1
	if created {
		g, err = scanGoal(tx.QueryRow(ctx, insert, id, user, g.Title, g.Description, g.Deadline, g.Priority, g.Steps))
	} else {
		var saved []byte
		if err = tx.QueryRow(ctx, "SELECT fingerprint,goal_id FROM goal_create_receipts WHERE user_id=$1 AND request_key=$2", user, key).Scan(&saved, &id); err != nil {
			return g, false, err
		}
		if !bytes.Equal(saved, hash[:]) {
			return g, false, ErrCreateConflict
		}
		g, err = scanGoal(tx.QueryRow(ctx, "SELECT "+goalColumns+" FROM goals WHERE user_id=$1 AND id=$2", user, id))
		if errors.Is(err, ErrNotFound) {
			return g, false, ErrCreateConflict
		}
	}
	if err != nil {
		return g, false, err
	}
	return g, created, tx.Commit(ctx)
}
func (s *Service) UpdateGoal(ctx context.Context, user, id uuid.UUID, in api.UpdateGoalRequest) (api.GoalDTO, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return api.GoalDTO{}, err
	}
	defer tx.Rollback(ctx)
	g, err := scanGoal(tx.QueryRow(ctx, "SELECT "+goalColumns+" FROM goals WHERE user_id=$1 AND id=$2 FOR UPDATE", user, id))
	if err != nil {
		return g, err
	}
	if in.ExpectedUpdatedAt != nil && !g.UpdatedAt.Equal(*in.ExpectedUpdatedAt) {
		return api.GoalDTO{}, ErrGoalChanged
	}
	if in.Title != nil {
		g.Title = *in.Title
	}
	if in.Description != nil {
		g.Description = *in.Description
	}
	if in.Priority != nil {
		g.Priority = *in.Priority
	}
	if in.Steps != nil {
		g.Steps = *in.Steps
	}
	if in.Deadline.Set {
		g.Deadline = nil
		if in.Deadline.Valid {
			g.Deadline = &in.Deadline.Value
		}
	}
	if err = normalizeGoal(&g); err != nil {
		return g, err
	}
	g, err = scanGoal(tx.QueryRow(ctx, "UPDATE goals SET title=$3,description=$4,deadline=$5::date,priority=$6,steps=$7 WHERE user_id=$1 AND id=$2 RETURNING "+goalColumns, user, id, g.Title, g.Description, g.Deadline, g.Priority, g.Steps))
	if err != nil {
		return g, err
	}
	return g, tx.Commit(ctx)
}
func (s *Service) DeleteGoal(ctx context.Context, user, id uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, "DELETE FROM goals WHERE user_id=$1 AND id=$2", user, id)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}
func ownedGoal(ctx context.Context, tx pgx.Tx, user uuid.UUID, id *uuid.UUID) error {
	if id == nil {
		return nil
	}
	var got uuid.UUID
	err := tx.QueryRow(ctx, "SELECT id FROM goals WHERE user_id=$1 AND id=$2 FOR KEY SHARE", user, *id).Scan(&got)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrGoal
	}
	return err
}
func (s *Service) ListMicrotasks(ctx context.Context, user uuid.UUID, archived bool) ([]api.MicrotaskDTO, error) {
	rows, err := s.pool.Query(ctx, "SELECT "+taskColumns+" FROM microtasks WHERE user_id=$1 AND ($2 OR NOT archived) ORDER BY created_at DESC,id DESC", user, archived)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []api.MicrotaskDTO{}
	for rows.Next() {
		g, e := scanTask(rows)
		if e != nil {
			return nil, e
		}
		out = append(out, g)
	}
	return out, rows.Err()
}
func insertTask(ctx context.Context, tx pgx.Tx, user uuid.UUID, in api.CreateMicrotaskRequest) (api.MicrotaskDTO, error) {
	g := api.MicrotaskDTO{GoalID: in.GoalID, Title: in.Title, Description: in.Description, DurationMinutes: in.DurationMinutes, Priority: in.Priority, CognitiveLoad: in.CognitiveLoad, Tags: in.Tags, Completed: in.Completed, Archived: in.Archived}
	if err := normalizeTask(&g); err != nil {
		return g, err
	}
	if err := ownedGoal(ctx, tx, user, g.GoalID); err != nil {
		return g, err
	}
	return scanTask(tx.QueryRow(ctx, "INSERT INTO microtasks(user_id,goal_id,title,description,duration_minutes,priority,cognitive_load,tags,completed,completed_at,archived) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,CASE WHEN $9 THEN NOW() ELSE NULL END,$10) RETURNING "+taskColumns, user, g.GoalID, g.Title, g.Description, g.DurationMinutes, g.Priority, g.CognitiveLoad, g.Tags, g.Completed, g.Archived))
}
func (s *Service) CreateMicrotask(ctx context.Context, user uuid.UUID, in api.CreateMicrotaskRequest) (api.MicrotaskDTO, error) {
	out, err := s.CreateMicrotasksBatch(ctx, user, []api.CreateMicrotaskRequest{in})
	if err != nil {
		return api.MicrotaskDTO{}, err
	}
	return out[0], nil
}
func (s *Service) CreateMicrotasksBatch(ctx context.Context, user uuid.UUID, items []api.CreateMicrotaskRequest) ([]api.MicrotaskDTO, error) {
	if len(items) < 1 || len(items) > 100 {
		return nil, ErrValidation
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer tx.Rollback(ctx)
	out := make([]api.MicrotaskDTO, 0, len(items))
	for _, in := range items {
		g, e := insertTask(ctx, tx, user, in)
		if e != nil {
			return nil, e
		}
		out = append(out, g)
	}
	if err = tx.Commit(ctx); err != nil {
		return nil, err
	}
	return out, nil
}
func (s *Service) UpdateMicrotask(ctx context.Context, user, id uuid.UUID, in api.UpdateMicrotaskRequest) (api.MicrotaskDTO, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return api.MicrotaskDTO{}, err
	}
	defer tx.Rollback(ctx)
	g, err := scanTask(tx.QueryRow(ctx, "SELECT "+taskColumns+" FROM microtasks WHERE user_id=$1 AND id=$2 FOR UPDATE", user, id))
	if err != nil {
		return g, err
	}
	if in.ExpectedUpdatedAt != nil && !g.UpdatedAt.Equal(*in.ExpectedUpdatedAt) {
		return api.MicrotaskDTO{}, ErrMicrotaskChanged
	}
	if in.Title != nil {
		g.Title = *in.Title
	}
	if in.Description != nil {
		g.Description = *in.Description
	}
	if in.DurationMinutes != nil {
		g.DurationMinutes = *in.DurationMinutes
	}
	if in.Priority != nil {
		g.Priority = *in.Priority
	}
	if in.CognitiveLoad != nil {
		g.CognitiveLoad = *in.CognitiveLoad
	}
	if in.Tags != nil {
		g.Tags = *in.Tags
	}
	if in.Completed != nil {
		g.Completed = *in.Completed
	}
	if in.Archived != nil {
		g.Archived = *in.Archived
	}
	if in.GoalID.Set {
		g.GoalID = nil
		if in.GoalID.Valid {
			g.GoalID = &in.GoalID.Value
		}
	}
	if err = normalizeTask(&g); err != nil {
		return g, err
	}
	if err = ownedGoal(ctx, tx, user, g.GoalID); err != nil {
		return g, err
	}
	g, err = scanTask(tx.QueryRow(ctx, "UPDATE microtasks SET goal_id=$3,title=$4,description=$5,duration_minutes=$6,priority=$7,cognitive_load=$8,tags=$9,completed=$10,completed_at=CASE WHEN $10 THEN COALESCE(completed_at,NOW()) ELSE NULL END,archived=$11 WHERE user_id=$1 AND id=$2 RETURNING "+taskColumns, user, id, g.GoalID, g.Title, g.Description, g.DurationMinutes, g.Priority, g.CognitiveLoad, g.Tags, g.Completed, g.Archived))
	if err != nil {
		return g, err
	}
	return g, tx.Commit(ctx)
}
func (s *Service) DeleteMicrotask(ctx context.Context, user, id uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, "DELETE FROM microtasks WHERE user_id=$1 AND id=$2", user, id)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}
func (s *Service) ListMoodEntries(ctx context.Context, user uuid.UUID, from, to time.Time, limit int) ([]api.MoodEntryDTO, error) {
	page, err := s.ListMoodEntriesPage(ctx, user, from, to, limit, "")
	return page.Items, err
}

func (s *Service) ListMoodEntriesPage(ctx context.Context, user uuid.UUID, from, to time.Time, limit int, cursor string) (api.MoodEntryListResponse, error) {
	if !from.IsZero() && !to.IsZero() && from.After(to) {
		return api.MoodEntryListResponse{}, ErrValidation
	}
	if limit == 0 {
		limit = 100
	}
	if limit < 1 || limit > 500 {
		return api.MoodEntryListResponse{}, ErrValidation
	}
	cursorAt, cursorID, err := db.DecodeCursor(cursor)
	if err != nil {
		return api.MoodEntryListResponse{}, ErrValidation
	}
	var start, end *time.Time
	if !from.IsZero() {
		start = &from
	}
	if !to.IsZero() {
		end = &to
	}
	rows, err := s.pool.Query(ctx, "SELECT "+moodColumns+" FROM mood_entries WHERE user_id=$1 AND ($2::timestamptz IS NULL OR recorded_at >= $2) AND ($3::timestamptz IS NULL OR recorded_at <= $3) AND ($4::timestamptz IS NULL OR (recorded_at,id) < ($4,$5)) ORDER BY recorded_at DESC,id DESC LIMIT $6", user, start, end, cursorAt, cursorID, limit+1)
	if err != nil {
		return api.MoodEntryListResponse{}, err
	}
	defer rows.Close()
	out := api.MoodEntryListResponse{Items: []api.MoodEntryDTO{}}
	for rows.Next() {
		g, e := scanMood(rows)
		if e != nil {
			return api.MoodEntryListResponse{}, e
		}
		out.Items = append(out.Items, g)
	}
	if err = rows.Err(); err != nil {
		return api.MoodEntryListResponse{}, err
	}
	if len(out.Items) > limit {
		out.Items = out.Items[:limit]
		last := out.Items[len(out.Items)-1]
		out.NextCursor = db.EncodeCursor(last.RecordedAt, last.ID)
	}
	return out, nil
}
func (s *Service) CreateMoodEntry(ctx context.Context, user uuid.UUID, in api.CreateMoodEntryRequest) (api.MoodEntryDTO, error) {
	switch in.Emotion {
	case "Serene", "Focused", "Fatigued", "Anxious", "Exhausted":
	default:
		return api.MoodEntryDTO{}, ErrValidation
	}
	if in.Kind == "" {
		in.Kind = "checkin"
	}
	if (in.Kind != "checkin" && in.Kind != "breathing") || !textLength(in.Note, 0, 1000) {
		return api.MoodEntryDTO{}, ErrValidation
	}
	return scanMood(s.pool.QueryRow(ctx, "INSERT INTO mood_entries(user_id,emotion,note,kind,recorded_at) VALUES($1,$2,$3,$4,COALESCE($5,NOW())) RETURNING "+moodColumns, user, in.Emotion, in.Note, in.Kind, in.RecordedAt))
}
func (s *Service) DeleteMoodEntry(ctx context.Context, user, id uuid.UUID) (time.Time, error) {
	var recordedAt time.Time
	err := s.pool.QueryRow(ctx, "DELETE FROM mood_entries WHERE user_id=$1 AND id=$2 RETURNING recorded_at", user, id).Scan(&recordedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return time.Time{}, ErrNotFound
	}
	return recordedAt, err
}
