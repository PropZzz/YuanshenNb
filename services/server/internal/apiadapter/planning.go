package apiadapter

import (
	"context"
	"errors"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/planning"
)

type Planning struct{ service *planning.Service }

func NewPlanning(service *planning.Service) *Planning { return &Planning{service: service} }
func planningProblem(err error) error {
	if errors.Is(err, planning.ErrNotFound) {
		return api.NewProblem(404, api.ErrNotFound, "planning item was not found")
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
	out, err := p.service.CreateGoal(ctx, auth.UserID(ctx), in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.GoalOutput{Body: out}, nil
}
func (p *Planning) UpdateGoal(ctx context.Context, in *api.UpdateGoalInput) (*api.GoalOutput, error) {
	out, err := p.service.UpdateGoal(ctx, auth.UserID(ctx), in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.GoalOutput{Body: out}, nil
}
func (p *Planning) DeleteGoal(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	if err := p.service.DeleteGoal(ctx, auth.UserID(ctx), in.ID); err != nil {
		return nil, planningProblem(err)
	}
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
	return &api.MicrotaskOutput{Body: out}, nil
}
func (p *Planning) CreateMicrotasksBatch(ctx context.Context, in *api.CreateMicrotasksBatchInput) (*api.MicrotaskListOutput, error) {
	out, err := p.service.CreateMicrotasksBatch(ctx, auth.UserID(ctx), in.Body.Items)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MicrotaskListOutput{Body: api.MicrotaskListResponse{Items: out}}, nil
}
func (p *Planning) UpdateMicrotask(ctx context.Context, in *api.UpdateMicrotaskInput) (*api.MicrotaskOutput, error) {
	out, err := p.service.UpdateMicrotask(ctx, auth.UserID(ctx), in.ID, in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MicrotaskOutput{Body: out}, nil
}
func (p *Planning) DeleteMicrotask(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	if err := p.service.DeleteMicrotask(ctx, auth.UserID(ctx), in.ID); err != nil {
		return nil, planningProblem(err)
	}
	return nil, nil
}
func (p *Planning) ListMoodEntries(ctx context.Context, in *api.ListMoodEntriesInput) (*api.MoodEntryListOutput, error) {
	out, err := p.service.ListMoodEntries(ctx, auth.UserID(ctx), in.From, in.To, in.Limit)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MoodEntryListOutput{Body: api.MoodEntryListResponse{Items: out}}, nil
}
func (p *Planning) CreateMoodEntry(ctx context.Context, in *api.CreateMoodEntryInput) (*api.MoodEntryOutput, error) {
	out, err := p.service.CreateMoodEntry(ctx, auth.UserID(ctx), in.Body)
	if err != nil {
		return nil, planningProblem(err)
	}
	return &api.MoodEntryOutput{Body: out}, nil
}
func (p *Planning) DeleteMoodEntry(ctx context.Context, in *api.PlanningIDInput) (*struct{}, error) {
	if err := p.service.DeleteMoodEntry(ctx, auth.UserID(ctx), in.ID); err != nil {
		return nil, planningProblem(err)
	}
	return nil, nil
}
