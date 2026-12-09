package apiadapter

import (
	"context"
	"errors"
	"time"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/retention"
)

// Retention 把保留策略的领域服务适配成 HTTP 处理器。
type Retention struct{ service *retention.Service }

func NewRetention(service *retention.Service) *Retention {
	return &Retention{service: service}
}

// snapshot 统一返回"策略 + 待清理规模"，让读与写两个接口的行为一致。
func (r *Retention) snapshot(ctx context.Context) (*api.RetentionOutput, error) {
	user := auth.UserID(ctx)
	count, policy, err := r.service.Preview(ctx, user, time.Now().UTC())
	if err != nil {
		return nil, err
	}
	dto := api.RetentionPolicyDTO{
		Enabled:        policy.Enabled,
		RetentionDays:  policy.RetentionDays,
		PendingSamples: count,
	}
	if policy.Enabled {
		cutoff := policy.CutoffAt
		dto.CutoffAt = &cutoff
	}
	return &api.RetentionOutput{Body: dto}, nil
}

func (r *Retention) GetRetention(ctx context.Context, _ *struct{}) (*api.RetentionOutput, error) {
	return r.snapshot(ctx)
}

func (r *Retention) UpdateRetention(ctx context.Context, in *api.UpdateRetentionInput) (*api.RetentionOutput, error) {
	user := auth.UserID(ctx)
	if err := r.service.UpdatePolicy(ctx, user, in.Body.RetentionDays); err != nil {
		if errors.Is(err, retention.ErrValidation) {
			return nil, api.NewProblem(422, api.ErrValidationFailed, "保留期限必须为 0（永久保留）或 30–3650 天")
		}
		return nil, err
	}
	return r.snapshot(ctx)
}

// PurgeRetention 立即清理超期样本。要求 confirm=true，
// 避免误调用触发不可撤销的删除。
func (r *Retention) PurgeRetention(ctx context.Context, in *api.PurgeRetentionInput) (*api.PurgeRetentionOutput, error) {
	if !in.Body.Confirm {
		return nil, api.NewProblem(422, api.ErrValidationFailed, "需要显式确认（confirm=true）才会执行清理")
	}
	user := auth.UserID(ctx)
	deleted, err := r.service.Purge(ctx, user, retention.TriggerManual, time.Now().UTC())
	if err != nil {
		return nil, err
	}
	return &api.PurgeRetentionOutput{Body: api.PurgeRetentionResult{DeletedSamples: deleted}}, nil
}
