package aicapture

import (
	"context"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"time"
)

// ReviewDraft reuses capture validation and advisory enrichment without any model
// call or calendar mutation. The caller supplies only editable schedule fields.
func ReviewDraft(ctx context.Context, pool *pgxpool.Pool, user uuid.UUID, now time.Time, in api.CreateScheduleItemRequest) (api.CaptureDraft, error) {
	raw := RawDraft{Title: in.Title, Notes: in.Notes, Category: in.Category, CognitiveLoad: in.CognitiveLoad, Flexibility: in.Flexibility, StartAt: in.StartAt, EndAt: in.EndAt, DeadlineAt: in.DeadlineAt, ReminderMinutes: in.ReminderMinutes, Presentation: in.Presentation}
	if e := validateDraft(raw); e != nil {
		return api.CaptureDraft{}, e
	}
	d := api.CaptureDraft{CreateScheduleItemRequest: toCreate(raw), MissingFields: []string{}, Conflicts: []api.CaptureConflict{}, SuggestedAction: "create_direct"}
	var zone string
	if e := pool.QueryRow(ctx, "SELECT timezone FROM users WHERE id=$1", user).Scan(&zone); e != nil {
		return d, e
	}
	loc, e := time.LoadLocation(zone)
	if e != nil {
		return d, e
	}
	s := Service{pool: pool}
	e = s.enrich(ctx, user, loc, now, &d)
	return d, e
}
