package apiadapter

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/focus"
)

type Focus struct {
	service         *focus.Service
	publisher       EventPublisher
	OnFocusRecorded func(context.Context, uuid.UUID, time.Time)
}

func NewFocus(service *focus.Service, publisher EventPublisher) *Focus {
	return &Focus{service: service, publisher: publisher}
}
func focusProblem(err error) error {
	switch {
	case errors.Is(err, focus.ErrValidation):
		return api.NewProblem(422, api.ErrValidationFailed, "focus duration, time range or preference values are invalid; focusLeadNoticeMinutes must be 1..30")
	case errors.Is(err, focus.ErrLink):
		return api.NewProblem(422, api.ErrValidationFailed, "scheduleItemId and goalId must belong to the current user")
	case errors.Is(err, focus.ErrIdempotency):
		return api.NewProblem(409, api.ErrConflict, "Idempotency-Key was already used with a different focus payload")
	}
	return problem(err)
}
func (p *Focus) emit(ctx context.Context, scope api.PlanningUpdateScope, action api.PlanningUpdateAction, id uuid.UUID) {
	if p.publisher == nil {
		return
	}
	user := auth.UserID(ctx)
	envelope, err := api.NewWsEnvelope(api.WsPlanningUpdatedPayload{UserID: user, Scope: scope, Action: action, ItemIDs: []uuid.UUID{id}})
	if err == nil {
		p.publisher.Publish([]uuid.UUID{user}, envelope)
	}
}
func (p *Focus) ListFocusSessions(ctx context.Context, in *api.ListFocusSessionsInput) (*api.FocusSessionListOutput, error) {
	out, err := p.service.List(ctx, auth.UserID(ctx), in.From, in.To, in.Limit)
	if err != nil {
		return nil, focusProblem(err)
	}
	return &api.FocusSessionListOutput{Body: api.FocusSessionListResponse{Items: out}}, nil
}
func (p *Focus) RecordFocusSession(ctx context.Context, in *api.RecordFocusSessionInput) (*api.FocusSessionOutput, error) {
	user := auth.UserID(ctx)
	out, created, err := p.service.Record(ctx, user, in.Body, in.IdempotencyKey)
	if err != nil {
		return nil, focusProblem(err)
	}
	if created {
		if p.OnFocusRecorded != nil {
			p.OnFocusRecorded(ctx, user, out.StartedAt)
		}
		p.emit(ctx, api.PlanningScopeFocus, api.PlanningActionCreated, out.ID)
	}
	return &api.FocusSessionOutput{Body: out}, nil
}
func (p *Focus) GetUserPreferences(ctx context.Context, _ *struct{}) (*api.UserPreferencesOutput, error) {
	out, err := p.service.Preferences(ctx, auth.UserID(ctx))
	if err != nil {
		return nil, focusProblem(err)
	}
	return &api.UserPreferencesOutput{Body: out}, nil
}
func (p *Focus) UpdateUserPreferences(ctx context.Context, in *api.UpdateUserPreferencesInput) (*api.UserPreferencesOutput, error) {
	out, changed, err := p.service.UpdatePreferences(ctx, auth.UserID(ctx), in.Body)
	if err != nil {
		return nil, focusProblem(err)
	}
	if changed {
		p.emit(ctx, api.PlanningScopePreferences, api.PlanningActionUpdated, out.UserID)
	}
	return &api.UserPreferencesOutput{Body: out}, nil
}
