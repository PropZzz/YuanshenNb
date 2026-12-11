package api

import (
	"context"
	"net/http"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
)

type FocusMode string

func (FocusMode) Schema(r huma.Registry) *huma.Schema {
	return registerEnumSchema(r, "FocusMode", "flow", "countdown")
}

type FocusSessionDTO struct {
	ID              uuid.UUID  `json:"id" format:"uuid"`
	UserID          uuid.UUID  `json:"userId" format:"uuid"`
	ScheduleItemID  *uuid.UUID `json:"scheduleItemId" format:"uuid" nullable:"true"`
	GoalID          *uuid.UUID `json:"goalId" format:"uuid" nullable:"true"`
	Title           string     `json:"title" minLength:"1" maxLength:"240"`
	Mode            FocusMode  `json:"mode"`
	StartedAt       time.Time  `json:"startedAt" format:"date-time"`
	EndedAt         time.Time  `json:"endedAt" format:"date-time"`
	DurationSeconds int        `json:"durationSeconds" minimum:"1" maximum:"86400"`
	CompletedTask   bool       `json:"completedTask"`
	CreatedAt       time.Time  `json:"createdAt" format:"date-time"`
}

type RecordFocusSessionRequest struct {
	ScheduleItemID  *uuid.UUID `json:"scheduleItemId,omitempty" format:"uuid" nullable:"true"`
	GoalID          *uuid.UUID `json:"goalId,omitempty" format:"uuid" nullable:"true"`
	Title           string     `json:"title" minLength:"1" maxLength:"240"`
	Mode            FocusMode  `json:"mode"`
	StartedAt       time.Time  `json:"startedAt" format:"date-time" doc:"Measured segment start; its date in the user's timezone owns the complete segment, even across midnight"`
	EndedAt         time.Time  `json:"endedAt" format:"date-time" doc:"Must be later than startedAt"`
	DurationSeconds int        `json:"durationSeconds" minimum:"1" maximum:"86400" doc:"Measured running seconds, at most floor(endedAt - startedAt) in seconds"`
	CompletedTask   bool       `json:"completedTask"`
}

type FocusSessionListResponse struct {
	Items []FocusSessionDTO `json:"items"`
}
type ListFocusSessionsInput struct {
	From  time.Time `query:"from" format:"date-time" doc:"Inclusive startedAt lower bound"`
	To    time.Time `query:"to" format:"date-time" doc:"Exclusive startedAt upper bound; must be later than from when both are supplied"`
	Limit int       `query:"limit" minimum:"1" maximum:"500" default:"100"`
}
type RecordFocusSessionInput struct {
	IdempotencyKey string `header:"Idempotency-Key" minLength:"1" maxLength:"200" doc:"Optional user-scoped retry key; identical payload returns the original record with 201, different payload returns 409"`
	Body           RecordFocusSessionRequest
}
type FocusSessionOutput struct{ Body FocusSessionDTO }
type FocusSessionListOutput struct{ Body FocusSessionListResponse }

type UpdateUserPreferencesRequest struct {
	AutoStartScheduledFocus     bool `json:"autoStartScheduledFocus"`
	FocusLeadNoticeMinutes      int  `json:"focusLeadNoticeMinutes" minimum:"1" maximum:"30"`
	DefaultFocusMinutes         int  `json:"defaultFocusMinutes" minimum:"15" maximum:"90"`
	ShortBreakMinutes           int  `json:"shortBreakMinutes" minimum:"1" maximum:"30"`
	LongBreakMinutes            int  `json:"longBreakMinutes" minimum:"5" maximum:"60"`
	LongBreakInterval           int  `json:"longBreakInterval" minimum:"2" maximum:"8"`
	AutoStartNextFocus          bool `json:"autoStartNextFocus"`
	QuietDuringFocus            bool `json:"quietDuringFocus"`
	BrowserNotificationsEnabled bool `json:"browserNotificationsEnabled"`
}
type UserPreferencesDTO struct {
	UserID uuid.UUID `json:"userId" format:"uuid"`
	UpdateUserPreferencesRequest
	UpdatedAt *time.Time `json:"updatedAt" format:"date-time" nullable:"true" doc:"Null for safe defaults that have not yet been saved"`
}
type UpdateUserPreferencesInput struct{ Body UpdateUserPreferencesRequest }
type UserPreferencesOutput struct{ Body UserPreferencesDTO }

type FocusHandlers interface {
	ListFocusSessions(context.Context, *ListFocusSessionsInput) (*FocusSessionListOutput, error)
	RecordFocusSession(context.Context, *RecordFocusSessionInput) (*FocusSessionOutput, error)
	GetUserPreferences(context.Context, *struct{}) (*UserPreferencesOutput, error)
	UpdateUserPreferences(context.Context, *UpdateUserPreferencesInput) (*UserPreferencesOutput, error)
}

func registerFocusRoutes(a huma.API, h FocusHandlers) {
	op := func(id, method, path, summary string, status int) huma.Operation {
		return huma.Operation{OperationID: id, Method: method, Path: "/api/v1" + path, Summary: summary, DefaultStatus: status, Tags: []string{"Focus"}, Errors: []int{401, 422}}
	}
	huma.Register(a, op("listFocusSessions", http.MethodGet, "/focus/sessions", "List current user's measured focus segments by startedAt, newest first", 200), pick(h, h == nil, func(x FocusHandlers) func(context.Context, *ListFocusSessionsInput) (*FocusSessionListOutput, error) {
		return x.ListFocusSessions
	}))
	record := op("recordFocusSession", http.MethodPost, "/focus/sessions", "Record a measured focus segment with optional user-scoped idempotency", 201)
	record.Errors = append(record.Errors, 409)
	huma.Register(a, record, pick(h, h == nil, func(x FocusHandlers) func(context.Context, *RecordFocusSessionInput) (*FocusSessionOutput, error) {
		return x.RecordFocusSession
	}))
	huma.Register(a, op("getUserPreferences", http.MethodGet, "/auth/preferences", "Get cloud workbench preferences, or safe unsaved defaults", 200), pick(h, h == nil, func(x FocusHandlers) func(context.Context, *struct{}) (*UserPreferencesOutput, error) {
		return x.GetUserPreferences
	}))
	huma.Register(a, op("updateUserPreferences", http.MethodPut, "/auth/preferences", "Replace all current user's cloud workbench preferences", 200), pick(h, h == nil, func(x FocusHandlers) func(context.Context, *UpdateUserPreferencesInput) (*UserPreferencesOutput, error) {
		return x.UpdateUserPreferences
	}))
}
