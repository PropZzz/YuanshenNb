package apiadapter

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/planning"
)

type EventPublisher interface {
	Publish([]uuid.UUID, any)
}

type Planning struct {
	service            *planning.Service
	decompose          *planning.DecomposeService
	publisher          EventPublisher
	OnMoodChanged      func(context.Context, uuid.UUID, time.Time)
	OnSchedulesCreated func(context.Context, uuid.UUID, time.Time, time.Time, []uuid.UUID)
}

func NewPlanning(service *planning.Service, publisher EventPublisher) *Planning {
	return &Planning{service: service, publisher: publisher}
}

func (p *Planning) WithDecompose(service *planning.DecomposeService) *Planning {
	p.decompose = service
	return p
}

func (p *Planning) emit(ctx context.Context, scope api.PlanningUpdateScope, action api.PlanningUpdateAction, ids ...uuid.UUID) {
	user := auth.UserID(ctx)
	envelope, err := api.NewWsEnvelope(api.WsPlanningUpdatedPayload{UserID: user, Scope: scope, Action: action, ItemIDs: ids})
	if err == nil {
		p.publisher.Publish([]uuid.UUID{user}, envelope)
	}
}
func planningProblem(err error) error {
	if errors.Is(err, planning.ErrCreateConflict) {
		return api.NewProblem(409, api.ErrConflict, "goal creation key already used or goal removed")
	}
	if errors.Is(err, planning.ErrMicrotaskChanged) {
		return api.NewProblem(409, api.ErrConflict, "microtask has changed since editing began")
	}
	if errors.Is(err, planning.ErrGoalChanged) {
		return api.NewProblem(409, api.ErrConflict, "goal has changed since editing began")
	}
	if errors.Is(err, planning.ErrNotFound) {
		return api.NewProblem(404, api.ErrNotFound, "planning item was not found")
	}
	if errors.Is(err, planning.ErrScheduleOverlap) {
		return api.NewProblem(409, api.ErrConflictScheduleOverlap, "scheduled session overlaps an existing calendar item")
	}
	if errors.Is(err, planning.ErrGoal) {
		return api.NewProblem(422, api.ErrValidationFailed, "goalId must belong to the current user")
	}
	if errors.Is(err, planning.ErrValidation) {
		return api.NewProblem(422, api.ErrValidationFailed, "planning input is invalid")
	}
	return problem(err)
}
func (p *Planning) ListGoals(ctx context.Context, _ *struct{}) (*api.GoalListOutput, error) {
	out, err := p.service.ListGoals(ctx, auth.UserID(ctx))
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.GoalListOutput{Body: api.GoalListResponse{Items: out}}, nil
}
func (p *Planning) CreateGoal(ctx context.Context, in *api.CreateGoalInput) (*api.GoalOutput, error) {
	out, created, err := p.service.CreateGoalOnce(ctx, auth.UserID(ctx), in.Body, in.IdempotencyKey)
	if err != nil {
		return nil, planningProblem(err)
	}
	if created {
		p.emit(ctx, api.PlanningScopeGoals, api.PlanningActionCreated, out.ID)
	}
	return &api.GoalOutput{Body: out}, nil
}
func (p *Planning) UpdateGoal(ctx context.Context, in *api.UpdateGoalInput) (*api.GoalOutput, error) {
	out, err := p.service.UpdateGoal(ctx, auth.UserID(ctx), in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	p.emit(ctx, api.PlanningScopeGoals, api.PlanningActionUpdated, out.ID)
	return &api.GoalOutput{Body: out}, nil
}
func (p *Planning) DeleteGoal(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	if err := p.service.DeleteGoal(ctx, auth.UserID(ctx), in.ID); err != nil {
		return nil, planningProblem(err)
	}
	p.emit(ctx, api.PlanningScopeGoals, api.PlanningActionDeleted, in.ID)
	return nil, nil
}
func (p *Planning) ListMicrotasks(ctx context.Context, in *api.ListMicrotasksInput) (*api.MicrotaskListOutput, error) {
	out, err := p.service.ListMicrotasks(ctx, auth.UserID(ctx), in.IncludeArchived)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MicrotaskListOutput{Body: api.MicrotaskListResponse{Items: out}}, nil
}
func (p *Planning) CreateMicrotask(ctx context.Context, in *api.CreateMicrotaskInput) (*api.MicrotaskOutput, error) {
	out, err := p.service.CreateMicrotask(ctx, auth.UserID(ctx), in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	p.emit(ctx, api.PlanningScopeMicrotasks, api.PlanningActionCreated, out.ID)
	return &api.MicrotaskOutput{Body: out}, nil
}
func (p *Planning) CreateMicrotasksBatch(ctx context.Context, in *api.CreateMicrotasksBatchInput) (*api.MicrotaskListOutput, error) {
	out, err := p.service.CreateMicrotasksBatch(ctx, auth.UserID(ctx), in.Body.Items)
	if err != nil {
		return nil, planningProblem(err)
	}
	ids := make([]uuid.UUID, len(out))
	for i, item := range out {
		ids[i] = item.ID
	}
	p.emit(ctx, api.PlanningScopeMicrotasks, api.PlanningActionBatchCreated, ids...)
	return &api.MicrotaskListOutput{Body: api.MicrotaskListResponse{Items: out}}, nil
}
func (p *Planning) UpdateMicrotask(ctx context.Context, in *api.UpdateMicrotaskInput) (*api.MicrotaskOutput, error) {
	out, err := p.service.UpdateMicrotask(ctx, auth.UserID(ctx), in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	p.emit(ctx, api.PlanningScopeMicrotasks, api.PlanningActionUpdated, out.ID)
	return &api.MicrotaskOutput{Body: out}, nil
}
func (p *Planning) DeleteMicrotask(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	if err := p.service.DeleteMicrotask(ctx, auth.UserID(ctx), in.ID); err != nil {
		return nil, planningProblem(err)
	}
	p.emit(ctx, api.PlanningScopeMicrotasks, api.PlanningActionDeleted, in.ID)
	return nil, nil
}
func (p *Planning) ListMoodEntries(ctx context.Context, in *api.ListMoodEntriesInput) (*api.MoodEntryListOutput, error) {
	out, err := p.service.ListMoodEntriesPage(ctx, auth.UserID(ctx), in.From, in.To, in.Limit, in.Cursor)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MoodEntryListOutput{Body: out}, nil
}
func (p *Planning) CreateMoodEntry(ctx context.Context, in *api.CreateMoodEntryInput) (*api.MoodEntryOutput, error) {
	user := auth.UserID(ctx)
	out, err := p.service.CreateMoodEntry(ctx, user, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	if p.OnMoodChanged != nil {
		p.OnMoodChanged(ctx, user, out.RecordedAt)
	}
	p.emit(ctx, api.PlanningScopeMood, api.PlanningActionCreated, out.ID)
	return &api.MoodEntryOutput{Body: out}, nil
}
func (p *Planning) DeleteMoodEntry(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	user := auth.UserID(ctx)
	recordedAt, err := p.service.DeleteMoodEntry(ctx, user, in.ID)
	if err != nil {
		return nil, planningProblem(err)
	}
	if p.OnMoodChanged != nil {
		p.OnMoodChanged(ctx, user, recordedAt)
	}
	p.emit(ctx, api.PlanningScopeMood, api.PlanningActionDeleted, in.ID)
	return nil, nil
}

func (p *Planning) PreviewGoalDecomposition(ctx context.Context, in *api.GoalDecomposePreviewInput) (*api.GoalDecomposePreviewOutput, error) {
	if p.decompose == nil {
		return nil, api.NewProblem(503, api.ErrServiceUnavailable, "goal decomposition service is unavailable")
	}
	out, err := p.decompose.Preview(ctx, auth.UserID(ctx), in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.GoalDecomposePreviewOutput{Body: out}, nil
}

func (p *Planning) CommitGoalDecomposition(ctx context.Context, in *api.GoalDecomposeCommitInput) (*api.GoalDecomposeCommitOutput, error) {
	if p.decompose == nil {
		return nil, api.NewProblem(503, api.ErrServiceUnavailable, "goal decomposition service is unavailable")
	}
	user := auth.UserID(ctx)
	out, minStart, maxEnd, err := p.decompose.Commit(ctx, user, in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	if in.Body.SyncGoalSteps {
		p.emit(ctx, api.PlanningScopeGoals, api.PlanningActionUpdated, out.Goal.ID)
	}
	if len(out.CreatedMicrotasks) > 0 {
		ids := make([]uuid.UUID, len(out.CreatedMicrotasks))
		for i, t := range out.CreatedMicrotasks {
			ids[i] = t.ID
		}
		p.emit(ctx, api.PlanningScopeMicrotasks, api.PlanningActionBatchCreated, ids...)
	}
	if len(out.CreatedSchedules) > 0 && p.OnSchedulesCreated != nil && !minStart.IsZero() && maxEnd.After(minStart) {
		ids := make([]uuid.UUID, len(out.CreatedSchedules))
		for i, s := range out.CreatedSchedules {
			ids[i] = s.ID
		}
		p.OnSchedulesCreated(ctx, user, minStart, maxEnd, ids)
	}
	return &api.GoalDecomposeCommitOutput{Body: out}, nil
}
