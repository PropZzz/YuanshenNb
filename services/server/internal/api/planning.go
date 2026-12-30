package api

import (
	"context"
	"net/http"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
)

type Priority string

func (Priority) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "Priority", "P0", "P1", "P2", "P3")
}

type Emotion string

func (Emotion) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "Emotion", "Serene", "Focused", "Fatigued", "Anxious", "Exhausted")
}

type MoodEntryKind string

func (MoodEntryKind) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "MoodEntryKind", "checkin", "breathing")
}

type GoalStep struct {
	ID        string `json:"id" minLength:"1" maxLength:"128"`
	Title     string `json:"title" minLength:"1" maxLength:"240"`
	Completed bool   `json:"completed"`
}
type GoalDTO struct {
	ID          uuid.UUID  `json:"id" format:"uuid"`
	UserID      uuid.UUID  `json:"userId" format:"uuid"`
	Title       string     `json:"title" minLength:"1" maxLength:"240"`
	Description string     `json:"description" maxLength:"4000"`
	Deadline    *string    `json:"deadline" format:"date"`
	Priority    Priority   `json:"priority"`
	Steps       []GoalStep `json:"steps" maxItems:"100"`
	CreatedAt   time.Time  `json:"createdAt" format:"date-time"`
	UpdatedAt   time.Time  `json:"updatedAt" format:"date-time"`
}
type CreateGoalRequest struct {
	Title       string     `json:"title" minLength:"1" maxLength:"240"`
	Description string     `json:"description,omitempty" maxLength:"4000"`
	Deadline    *string    `json:"deadline,omitempty" format:"date"`
	Priority    Priority   `json:"priority,omitempty" default:"P1"`
	Steps       []GoalStep `json:"steps,omitempty" maxItems:"100"`
}
type UpdateGoalRequest struct {
	ExpectedUpdatedAt *time.Time            `json:"expectedUpdatedAt,omitempty" format:"date-time" doc:"编辑开始时的 updatedAt，版本变化时返回 409"`
	Title             *string               `json:"title,omitempty" minLength:"1" maxLength:"240"`
	Description       *string               `json:"description,omitempty" maxLength:"4000"`
	Deadline          NullableField[string] `json:"deadline,omitzero" format:"date" doc:"传 null 清空截止日期；省略保留原值"`
	Priority          *Priority             `json:"priority,omitempty"`
	Steps             *[]GoalStep           `json:"steps,omitempty" maxItems:"100" doc:"提供时完整替换步骤数组"`
}
type GoalListResponse struct {
	Items []GoalDTO `json:"items"`
}
type MicrotaskDTO struct {
	ID              uuid.UUID     `json:"id" format:"uuid"`
	UserID          uuid.UUID     `json:"userId" format:"uuid"`
	GoalID          *uuid.UUID    `json:"goalId" format:"uuid" nullable:"true"`
	Title           string        `json:"title" minLength:"1" maxLength:"240"`
	Description     string        `json:"description" maxLength:"4000"`
	DurationMinutes int           `json:"durationMinutes" minimum:"1" maximum:"1440"`
	Priority        Priority      `json:"priority"`
	CognitiveLoad   CognitiveLoad `json:"cognitiveLoad"`
	Tags            []string      `json:"tags" maxItems:"20"`
	Completed       bool          `json:"completed"`
	CompletedAt     *time.Time    `json:"completedAt" format:"date-time"`
	Archived        bool          `json:"archived"`
	CreatedAt       time.Time     `json:"createdAt" format:"date-time"`
	UpdatedAt       time.Time     `json:"updatedAt" format:"date-time"`
}
type CreateMicrotaskRequest struct {
	GoalID          *uuid.UUID    `json:"goalId,omitempty" format:"uuid" nullable:"true"`
	Title           string        `json:"title" minLength:"1" maxLength:"240"`
	Description     string        `json:"description,omitempty" maxLength:"4000"`
	DurationMinutes int           `json:"durationMinutes,omitempty" minimum:"1" maximum:"1440" default:"15"`
	Priority        Priority      `json:"priority,omitempty" default:"P1"`
	CognitiveLoad   CognitiveLoad `json:"cognitiveLoad,omitempty" default:"medium"`
	Tags            []string      `json:"tags,omitempty" maxItems:"20"`
	Completed       bool          `json:"completed,omitempty" default:"false"`
	Archived        bool          `json:"archived,omitempty" default:"false"`
}
type UpdateMicrotaskRequest struct {
	ExpectedUpdatedAt *time.Time               `json:"expectedUpdatedAt,omitempty" format:"date-time" doc:"编辑开始时的 updatedAt，版本变化时返回 409"`
	GoalID            NullableField[uuid.UUID] `json:"goalId,omitzero" format:"uuid" doc:"传 null 清空目标关联；省略保留原值"`
	Title             *string                  `json:"title,omitempty" minLength:"1" maxLength:"240"`
	Description       *string                  `json:"description,omitempty" maxLength:"4000"`
	DurationMinutes   *int                     `json:"durationMinutes,omitempty" minimum:"1" maximum:"1440"`
	Priority          *Priority                `json:"priority,omitempty"`
	CognitiveLoad     *CognitiveLoad           `json:"cognitiveLoad,omitempty"`
	Tags              *[]string                `json:"tags,omitempty" maxItems:"20"`
	Completed         *bool                    `json:"completed,omitempty"`
	Archived          *bool                    `json:"archived,omitempty"`
}

// Slice field tags constrain the array itself; its string items need their own schema.
func microtaskTagsSchema(s *huma.Schema) *huma.Schema {
	maxLength := 40
	item := *s.Properties["tags"].Items
	item.MaxLength = &maxLength
	s.Properties["tags"].Items = &item
	return s
}
func (MicrotaskDTO) TransformSchema(_ huma.Registry, s *huma.Schema) *huma.Schema {
	return microtaskTagsSchema(s)
}
func (CreateMicrotaskRequest) TransformSchema(_ huma.Registry, s *huma.Schema) *huma.Schema {
	return microtaskTagsSchema(s)
}
func (UpdateMicrotaskRequest) TransformSchema(_ huma.Registry, s *huma.Schema) *huma.Schema {
	return microtaskTagsSchema(s)
}

type MicrotaskListResponse struct {
	Items []MicrotaskDTO `json:"items"`
}
type CreateMicrotasksBatchRequest struct {
	Items []CreateMicrotaskRequest `json:"items" minItems:"1" maxItems:"100"`
}
type MoodEntryDTO struct {
	ID         uuid.UUID     `json:"id" format:"uuid"`
	UserID     uuid.UUID     `json:"userId" format:"uuid"`
	Emotion    Emotion       `json:"emotion"`
	Note       string        `json:"note" maxLength:"1000"`
	Kind       MoodEntryKind `json:"kind"`
	RecordedAt time.Time     `json:"recordedAt" format:"date-time"`
	CreatedAt  time.Time     `json:"createdAt" format:"date-time"`
}
type CreateMoodEntryRequest struct {
	Emotion    Emotion       `json:"emotion"`
	Note       string        `json:"note,omitempty" maxLength:"1000"`
	Kind       MoodEntryKind `json:"kind,omitempty" default:"checkin"`
	RecordedAt *time.Time    `json:"recordedAt,omitempty" format:"date-time" doc:"导入可保留原始记录时间；省略使用服务端当前时间"`
}
type MoodEntryListResponse struct {
	Items      []MoodEntryDTO `json:"items"`
	NextCursor string         `json:"nextCursor,omitempty" doc:"按 recordedAt、id 倒序的下一页游标；省略表示已返回全部记录"`
}

// ── 目标智能拆解与精力自动排程 DTO ──

type GoalCadenceMode string

func (GoalCadenceMode) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "GoalCadenceMode", "daily", "weekly_n")
}

type GoalPreferredPeriod string

func (GoalPreferredPeriod) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "GoalPreferredPeriod", "auto", "morning", "afternoon", "evening")
}

type GoalDecomposePreviewRequest struct {
	StartDay               string              `json:"startDay,omitempty" format:"date" doc:"排期起始本地日期 YYYY-MM-DD（默认今日）"`
	CadenceMode            GoalCadenceMode     `json:"cadenceMode,omitempty" default:"weekly_n"`
	TimesPerWeek           int                 `json:"timesPerWeek,omitempty" minimum:"1" maximum:"7" default:"3"`
	SessionDurationMinutes int                 `json:"sessionDurationMinutes,omitempty" minimum:"15" maximum:"180" default:"45"`
	HorizonDays            int                 `json:"horizonDays,omitempty" minimum:"3" maximum:"28" default:"14"`
	IncludeWeekends        *bool               `json:"includeWeekends,omitempty"`
	PreferredPeriod        GoalPreferredPeriod `json:"preferredPeriod,omitempty" default:"auto"`
	UseAI                  *bool               `json:"useAi,omitempty" doc:"为 true 或省略时优先结合大模型科学拆解；未配置或失败时自动回退规则算法"`
	ExtraContext           string              `json:"extraContext,omitempty" maxLength:"1000"`
}

type GoalDecomposeStepPreview struct {
	Title string `json:"title" minLength:"1" maxLength:"240"`
}

type GoalDecomposeSessionPreview struct {
	Index             int              `json:"index" minimum:"0"`
	PhaseTitle        string           `json:"phaseTitle"`
	StepTitle         string           `json:"stepTitle"`
	Title             string           `json:"title" minLength:"1" maxLength:"240"`
	Notes             string           `json:"notes"`
	DurationMinutes   int              `json:"durationMinutes" minimum:"15" maximum:"180"`
	CognitiveLoad     CognitiveLoad    `json:"cognitiveLoad"`
	Category          ScheduleCategory `json:"category"`
	AttributeTag      string           `json:"attributeTag"`
	Rationale         string           `json:"rationale"`
	Scheduled         bool             `json:"scheduled"`
	StartAt           *time.Time       `json:"startAt,omitempty" format:"date-time"`
	EndAt             *time.Time       `json:"endAt,omitempty" format:"date-time"`
	LocalDay          string           `json:"localDay" format:"date"`
	EnergyScore       *int             `json:"energyScore,omitempty" minimum:"0" maximum:"100"`
	EnergyTier        *EnergyTier      `json:"energyTier,omitempty"`
	MatchScore        int              `json:"matchScore" minimum:"0" maximum:"100"`
	SlotReasonCode    string           `json:"slotReasonCode"`
	SlotReasonLabel   string           `json:"slotReasonLabel"`
	UnscheduledReason string           `json:"unscheduledReason,omitempty"`
}

type GoalPlanMetricsDTO struct {
	AvgEnergyMatchScore int              `json:"avgEnergyMatchScore" minimum:"0" maximum:"100"`
	SpacingScore        int              `json:"spacingScore" minimum:"0" maximum:"100"`
	LoadBalanceScore    int              `json:"loadBalanceScore" minimum:"0" maximum:"100"`
	ScheduledCount      int              `json:"scheduledCount" minimum:"0"`
	TotalSessions       int              `json:"totalSessions" minimum:"0"`
	TotalMinutes        int              `json:"totalMinutes" minimum:"0"`
	ExplanationTags     []ExplanationTag `json:"explanationTags"`
}

type GoalDecomposePreviewResponse struct {
	GoalID               uuid.UUID                     `json:"goalId" format:"uuid"`
	GoalTitle            string                        `json:"goalTitle"`
	Source               string                        `json:"source" enum:"llm_hybrid,algorithm_fallback"`
	Model                string                        `json:"model,omitempty"`
	FallbackReason       string                        `json:"fallbackReason,omitempty"`
	Overview             string                        `json:"overview"`
	ScientificPrinciples []string                      `json:"scientificPrinciples"`
	StartDay             string                        `json:"startDay" format:"date"`
	EndDay               string                        `json:"endDay" format:"date"`
	HorizonDays          int                           `json:"horizonDays" minimum:"1"`
	Steps                []GoalDecomposeStepPreview    `json:"steps"`
	Sessions             []GoalDecomposeSessionPreview `json:"sessions"`
	Metrics              GoalPlanMetricsDTO            `json:"metrics"`
}

type GoalDecomposeCommitSession struct {
	Title           string           `json:"title" minLength:"1" maxLength:"240"`
	Notes           string           `json:"notes,omitempty" maxLength:"4000"`
	DurationMinutes int              `json:"durationMinutes" minimum:"1" maximum:"480"`
	CognitiveLoad   CognitiveLoad    `json:"cognitiveLoad"`
	Category        ScheduleCategory `json:"category"`
	AttributeTag    string           `json:"attributeTag,omitempty"`
	Tags            []string         `json:"tags,omitempty" maxItems:"20"`
	StartAt         *time.Time       `json:"startAt,omitempty" format:"date-time"`
	EndAt           *time.Time       `json:"endAt,omitempty" format:"date-time"`
}

type GoalDecomposeCommitRequest struct {
	SyncGoalSteps        bool                         `json:"syncGoalSteps"`
	ReplaceExistingSteps bool                         `json:"replaceExistingSteps,omitempty"`
	Steps                []GoalDecomposeStepPreview   `json:"steps,omitempty" maxItems:"100"`
	CreateMicrotasks     bool                         `json:"createMicrotasks"`
	CreateSchedules      bool                         `json:"createSchedules"`
	AllowOverlap         bool                         `json:"allowOverlap,omitempty"`
	Sessions             []GoalDecomposeCommitSession `json:"sessions,omitempty" maxItems:"60"`
}

type GoalDecomposeCommitResponse struct {
	Goal              GoalDTO           `json:"goal"`
	CreatedMicrotasks []MicrotaskDTO    `json:"createdMicrotasks"`
	CreatedSchedules  []ScheduleItemDTO `json:"createdSchedules"`
	BaselineLocalDay  string            `json:"baselineLocalDay,omitempty"`
	BaselineVersion   string            `json:"baselineVersion,omitempty"`
}

type GoalDecomposePreviewInput struct {
	ID   uuid.UUID `path:"id" format:"uuid"`
	Body GoalDecomposePreviewRequest
}
type GoalDecomposePreviewOutput struct{ Body GoalDecomposePreviewResponse }
type GoalDecomposeCommitInput struct {
	ID             uuid.UUID `path:"id" format:"uuid"`
	IdempotencyKey string    `header:"Idempotency-Key" maxLength:"200"`
	Body           GoalDecomposeCommitRequest
}
type GoalDecomposeCommitOutput struct{ Body GoalDecomposeCommitResponse }

type CreateGoalInput struct {
	IdempotencyKey string `header:"Idempotency-Key" maxLength:"200" doc:"按用户隔离，重试需使用同一键及相同创建内容"`
	Body           CreateGoalRequest
}
type UpdateGoalInput struct {
	ID   uuid.UUID `path:"id" format:"uuid"`
	Body UpdateGoalRequest
}
type PlanningIDInput struct {
	ID uuid.UUID `path:"id" format:"uuid"`
}
type GoalOutput struct{ Body GoalDTO }
type GoalListOutput struct{ Body GoalListResponse }
type ListMicrotasksInput struct {
	IncludeArchived bool `query:"includeArchived" default:"true"`
}
type CreateMicrotaskInput struct{ Body CreateMicrotaskRequest }
type CreateMicrotasksBatchInput struct{ Body CreateMicrotasksBatchRequest }
type UpdateMicrotaskInput struct {
	ID   uuid.UUID `path:"id" format:"uuid"`
	Body UpdateMicrotaskRequest
}
type MicrotaskOutput struct{ Body MicrotaskDTO }
type MicrotaskListOutput struct{ Body MicrotaskListResponse }
type ListMoodEntriesInput struct {
	From   time.Time `query:"from" format:"date-time"`
	To     time.Time `query:"to" format:"date-time"`
	Limit  int       `query:"limit" minimum:"1" maximum:"500" default:"100"`
	Cursor string    `query:"cursor" doc:"上一页响应的 nextCursor；分页时保留相同 from、to 与 limit"`
}
type CreateMoodEntryInput struct{ Body CreateMoodEntryRequest }
type MoodEntryOutput struct{ Body MoodEntryDTO }
type MoodEntryListOutput struct{ Body MoodEntryListResponse }

type PlanningHandlers interface {
	ListGoals(context.Context, *struct{}) (*GoalListOutput, error)
	CreateGoal(context.Context, *CreateGoalInput) (*GoalOutput, error)
	UpdateGoal(context.Context, *UpdateGoalInput) (*GoalOutput, error)
	DeleteGoal(context.Context, *PlanningIDInput) (*struct{}, error)
	ListMicrotasks(context.Context, *ListMicrotasksInput) (*MicrotaskListOutput, error)
	CreateMicrotask(context.Context, *CreateMicrotaskInput) (*MicrotaskOutput, error)
	CreateMicrotasksBatch(context.Context, *CreateMicrotasksBatchInput) (*MicrotaskListOutput, error)
	UpdateMicrotask(context.Context, *UpdateMicrotaskInput) (*MicrotaskOutput, error)
	DeleteMicrotask(context.Context, *PlanningIDInput) (*struct{}, error)
	ListMoodEntries(context.Context, *ListMoodEntriesInput) (*MoodEntryListOutput, error)
	CreateMoodEntry(context.Context, *CreateMoodEntryInput) (*MoodEntryOutput, error)
	DeleteMoodEntry(context.Context, *PlanningIDInput) (*struct{}, error)
	PreviewGoalDecomposition(context.Context, *GoalDecomposePreviewInput) (*GoalDecomposePreviewOutput, error)
	CommitGoalDecomposition(context.Context, *GoalDecomposeCommitInput) (*GoalDecomposeCommitOutput, error)
}

func registerPlanningRoutes(a huma.API, h PlanningHandlers) {
	isNil := h == nil
	op := func(id, method, path, summary string, status int) huma.Operation {
		statuses := []int{401, 404, 422}
		if id == "updateMicrotask" || id == "updateGoal" {
			statuses = append(statuses, 409)
		}
		return huma.Operation{OperationID: id, Method: method, Path: "/api/v1" + path, Summary: summary, Tags: []string{"Planning"}, DefaultStatus: status, Errors: statuses}
	}
	huma.Register(a, op("listGoals", http.MethodGet, "/goals", "查询当前用户目标", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *struct{}) (*GoalListOutput, error) { return x.ListGoals }))
	huma.Register(a, op("createGoal", http.MethodPost, "/goals", "创建个人目标", 201), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *CreateGoalInput) (*GoalOutput, error) {
		return x.CreateGoal
	}))
	huma.Register(a, op("updateGoal", http.MethodPatch, "/goals/{id}", "更新个人目标", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *UpdateGoalInput) (*GoalOutput, error) {
		return x.UpdateGoal
	}))
	huma.Register(a, op("deleteGoal", http.MethodDelete, "/goals/{id}", "删除目标并保留其微任务", 204), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *PlanningIDInput) (*struct{}, error) {
		return x.DeleteGoal
	}))
	huma.Register(a, op("listMicrotasks", http.MethodGet, "/microtasks", "查询当前用户微任务", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *ListMicrotasksInput) (*MicrotaskListOutput, error) {
		return x.ListMicrotasks
	}))
	huma.Register(a, op("createMicrotask", http.MethodPost, "/microtasks", "创建个人微任务", 201), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *CreateMicrotaskInput) (*MicrotaskOutput, error) {
		return x.CreateMicrotask
	}))
	huma.Register(a, op("createMicrotasksBatch", http.MethodPost, "/microtasks/batch", "单事务批量创建微任务", 201), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *CreateMicrotasksBatchInput) (*MicrotaskListOutput, error) {
		return x.CreateMicrotasksBatch
	}))
	huma.Register(a, op("updateMicrotask", http.MethodPatch, "/microtasks/{id}", "更新个人微任务", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *UpdateMicrotaskInput) (*MicrotaskOutput, error) {
		return x.UpdateMicrotask
	}))
	huma.Register(a, op("deleteMicrotask", http.MethodDelete, "/microtasks/{id}", "删除个人微任务", 204), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *PlanningIDInput) (*struct{}, error) {
		return x.DeleteMicrotask
	}))
	huma.Register(a, op("listMoodEntries", http.MethodGet, "/mood/entries", "按记录时间倒序查询心境日记", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *ListMoodEntriesInput) (*MoodEntryListOutput, error) {
		return x.ListMoodEntries
	}))
	huma.Register(a, op("createMoodEntry", http.MethodPost, "/mood/entries", "记录心境；不影响生理精力计算", 201), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *CreateMoodEntryInput) (*MoodEntryOutput, error) {
		return x.CreateMoodEntry
	}))
	huma.Register(a, op("deleteMoodEntry", http.MethodDelete, "/mood/entries/{id}", "删除个人心境记录", 204), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *PlanningIDInput) (*struct{}, error) {
		return x.DeleteMoodEntry
	}))
	huma.Register(a, op("previewGoalDecomposition", http.MethodPost, "/goals/{id}/decompose/preview", "结合大模型与精力曲线智能拆解目标并自动预排期（不写库）", 200), pick(h, isNil, func(x PlanningHandlers) func(context.Context, *GoalDecomposePreviewInput) (*GoalDecomposePreviewOutput, error) {
		return x.PreviewGoalDecomposition
	}))
	huma.Register(a, huma.Operation{OperationID: "commitGoalDecomposition", Method: http.MethodPost, Path: "/api/v1/goals/{id}/decompose/commit", Summary: "单事务确认目标拆解并联动更新步骤、微任务与智能日历", Tags: []string{"Planning"}, DefaultStatus: 201, Errors: []int{401, 404, 409, 422}}, pick(h, isNil, func(x PlanningHandlers) func(context.Context, *GoalDecomposeCommitInput) (*GoalDecomposeCommitOutput, error) {
		return x.CommitGoalDecomposition
	}))
}
