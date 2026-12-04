package apiadapter

import (
	"context"
	"errors"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/review"
)

type Review struct {
	service *review.Service
}

func NewReview(service *review.Service) *Review { return &Review{service: service} }

func (r *Review) GetReviewSummary(ctx context.Context, in *api.ReviewSummaryInput) (*api.ReviewSummaryOutput, error) {
	out, err := r.service.Summary(ctx, auth.UserID(ctx), in.From, in.To)
	if errors.Is(err, review.ErrTime) {
		return nil, api.NewProblem(422, api.ErrInvalidTimeRange, "from and to must be valid YYYY-MM-DD local dates with from <= to")
	}
	if errors.Is(err, review.ErrRange) {
		return nil, api.NewProblem(422, api.ErrRangeTooLarge, "review range must not exceed 62 inclusive calendar days")
	}
	if err != nil {
		return nil, problem(err)
	}
	return &api.ReviewSummaryOutput{Body: out}, nil
}
