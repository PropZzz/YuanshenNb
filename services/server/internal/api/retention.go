package api

import (
	"context"
	"net/http"
	"time"

	"github.com/danielgtaylor/huma/v2"
)

// RetentionPolicyDTO 描述当前用户的生理数据保留策略与待清理规模。
// 刻意把 pendingSamples 一起返回，让前端在用户改动前就能展示"会删除多少条"。
type RetentionPolicyDTO struct {
	Enabled        bool       `json:"enabled" doc:"是否启用自动清理；false 表示永久保留"`
	RetentionDays  int        `json:"retentionDays" minimum:"0" maximum:"3650" doc:"0 表示永久保留，非零需在 30-3650 天"`
	CutoffAt       *time.Time `json:"cutoffAt,omitempty" format:"date-time" doc:"早于该时刻的原始样本将被清理"`
	PendingSamples int64      `json:"pendingSamples" minimum:"0" doc:"按当前策略下一次清理将删除的原始样本条数；日程、目标与专注记录不计入"`
}

type RetentionOutput struct{ Body RetentionPolicyDTO }

type UpdateRetentionRequest struct {
	RetentionDays int `json:"retentionDays" minimum:"0" maximum:"3650" doc:"0 表示永久保留；非零需在 30-3650 天之间"`
}
type UpdateRetentionInput struct{ Body UpdateRetentionRequest }

// PurgeRetentionRequest 要求显式确认，避免误触发不可撤销的删除。
type PurgeRetentionRequest struct {
	Confirm bool `json:"confirm" doc:"必须为 true 才会执行清理"`
}
type PurgeRetentionInput struct{ Body PurgeRetentionRequest }

type PurgeRetentionResult struct {
	DeletedSamples int64 `json:"deletedSamples" minimum:"0" doc:"本次实际删除的原始样本条数"`
}
type PurgeRetentionOutput struct{ Body PurgeRetentionResult }

type RetentionHandlers interface {
	GetRetention(context.Context, *struct{}) (*RetentionOutput, error)
	UpdateRetention(context.Context, *UpdateRetentionInput) (*RetentionOutput, error)
	PurgeRetention(context.Context, *PurgeRetentionInput) (*PurgeRetentionOutput, error)
}

func registerRetentionRoutes(a huma.API, h RetentionHandlers) {
	isNil := h == nil
	op := func(id, method, path, summary string, status int) huma.Operation {
		return huma.Operation{OperationID: id, Method: method, Path: "/api/v1" + path, Summary: summary, Tags: []string{"Retention"}, DefaultStatus: status, Errors: []int{401, 422}}
	}
	huma.Register(a, op("getRetention", http.MethodGet, "/retention", "查询生理数据保留策略与待清理规模", 200),
		pick(h, isNil, func(x RetentionHandlers) func(context.Context, *struct{}) (*RetentionOutput, error) {
			return x.GetRetention
		}))
	huma.Register(a, op("updateRetention", http.MethodPut, "/retention", "设置生理数据保留期限", 200),
		pick(h, isNil, func(x RetentionHandlers) func(context.Context, *UpdateRetentionInput) (*RetentionOutput, error) {
			return x.UpdateRetention
		}))
	huma.Register(a, op("purgeRetention", http.MethodPost, "/retention/purge", "立即清理超期的原始生理样本", 200),
		pick(h, isNil, func(x RetentionHandlers) func(context.Context, *PurgeRetentionInput) (*PurgeRetentionOutput, error) {
			return x.PurgeRetention
		}))
}
