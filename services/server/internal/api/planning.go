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
	Title       *string               `json:"title,omitempty" minLength:"1" maxLength:"240"`
	Description *string               `json:"description,omitempty" maxLength:"4000"`
	Deadline    NullableField[string] `json:"deadline,omitzero" format:"date" doc:"传 null 清空截止日期；省略保留原值"`
	Priority    *Priority             `json:"priority,omitempty"`
	Steps       *[]GoalStep           `json:"steps,omitempty" maxItems:"100" doc:"提供时完整替换步骤数组"`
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
	GoalID          NullableField[uuid.UUID] `json:"goalId,omitzero" format:"uuid" doc:"传 null 清空目标关联；省略保留原值"`
	Title           *string                  `json:"title,omitempty" minLength:"1" maxLength:"240"`
	Description     *string                  `json:"description,omitempty" maxLength:"4000"`
	DurationMinutes *int                     `json:"durationMinutes,omitempty" minimum:"1" maximum:"1440"`
	Priority        *Priority                `json:"priority,omitempty"`
	CognitiveLoad   *CognitiveLoad           `json:"cognitiveLoad,omitempty"`
	Tags            *[]string                `json:"tags,omitempty" maxItems:"20"`
	Completed       *bool                    `json:"completed,omitempty"`
	Archived        *bool                    `json:"archived,omitempty"`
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

type CreateGoalInput struct{ Body CreateGoalRequest }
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
}

func registerPlanningRoutes(a huma.API, h PlanningHandlers) {
	isNil := h == nil
	op := func(id, method, path, summary string, status int) huma.Operation {
		return huma.Operation{OperationID: id, Method: method, Path: "/api/v1" + path, Summary: summary, Tags: []string{"Planning"}, DefaultStatus: status, Errors: []int{401, 404, 422}}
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
}
