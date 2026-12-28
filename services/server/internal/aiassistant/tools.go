package aiassistant

import (
	"context"
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"slices"
	"strings"
	"time"
	"unicode/utf8"
)

type toolInputError struct {
	Hint string
}

func (e *toolInputError) Error() string { return e.Hint }
func (e *toolInputError) Unwrap() error { return ErrValidation }

func invalidInput(hint string) error {
	return &toolInputError{Hint: hint}
}

type domainTools struct {
	s    *Service
	user uuid.UUID
	now  time.Time
	loc  *time.Location
}

func newDomainTools(s *Service, user uuid.UUID, now time.Time, timezone ...string) *domainTools {
	loc := time.UTC
	if len(timezone) > 0 && strings.TrimSpace(timezone[0]) != "" {
		if loaded, err := time.LoadLocation(strings.TrimSpace(timezone[0])); err == nil {
			loc = loaded
		}
	}
	return &domainTools{s: s, user: user, now: now, loc: loc}
}

func parseToolTime(raw string, loc *time.Location, allowDateOnly, endOfDate bool) (time.Time, error) {
	v := strings.TrimSpace(raw)
	if v == "" {
		return time.Time{}, ErrValidation
	}
	if loc == nil {
		loc = time.UTC
	}
	for _, layout := range []string{time.RFC3339Nano, time.RFC3339} {
		if parsed, err := time.Parse(layout, v); err == nil {
			return parsed.UTC(), nil
		}
	}
	for _, layout := range []string{"2006-01-02T15:04:05", "2006-01-02T15:04", "2006-01-02 15:04:05", "2006-01-02 15:04"} {
		if parsed, err := time.ParseInLocation(layout, v, loc); err == nil {
			return parsed.UTC(), nil
		}
	}
	if allowDateOnly {
		if d, err := time.ParseInLocation(time.DateOnly, v, loc); err == nil && d.Format(time.DateOnly) == v {
			if endOfDate {
				return d.AddDate(0, 0, 1).UTC(), nil
			}
			return d.UTC(), nil
		}
	}
	return time.Time{}, ErrValidation
}
func decodeArgs(raw json.RawMessage, dst any) error {
	if len(raw) > 256<<10 || !json.Valid(raw) || json.Unmarshal(raw, dst) != nil {
		return ErrValidation
	}
	return nil
}
func (t *domainTools) Execute(ctx context.Context, name string, args json.RawMessage) (any, []api.AssistantActionProposal, error) {
	if ctx.Err() != nil {
		return nil, nil, ctx.Err()
	}
	switch name {
	case "list_planning_backlog":
		var in struct{ IncludeCompleted bool }
		if decodeArgs(args, &in) != nil {
			return nil, nil, ErrValidation
		}
		goals, e := t.s.planning.ListGoals(ctx, t.user)
		if e != nil {
			return nil, nil, e
		}
		tasks, e := t.s.planning.ListMicrotasks(ctx, t.user, false)
		if e != nil {
			return nil, nil, e
		}
		// Keep real step/completion state while omitting free-form descriptions
		// and limiting only the eligible, non-archived microtasks to 50.
		goalList := []any{}
		for _, g := range goals {
			goalList = append(goalList, map[string]any{"id": g.ID, "title": g.Title, "deadline": g.Deadline, "priority": g.Priority, "steps": g.Steps})
		}
		taskList := []any{}
		for _, task := range tasks {
			if task.Completed && !in.IncludeCompleted {
				continue
			}
			taskList = append(taskList, map[string]any{"id": task.ID, "goalId": task.GoalID, "title": task.Title, "durationMinutes": task.DurationMinutes, "priority": task.Priority, "cognitiveLoad": task.CognitiveLoad, "tags": task.Tags, "completed": task.Completed, "completedAt": task.CompletedAt})
			if len(taskList) == 50 {
				break
			}
		}
		return map[string]any{"goals": goalList, "microtasks": taskList}, nil, nil
	case "get_review_summary":
		var in struct{ From, To string }
		if decodeArgs(args, &in) != nil {
			return nil, nil, invalidInput("get_review_summary requires from and to in YYYY-MM-DD format")
		}
		from, e := time.Parse(time.DateOnly, in.From)
		if e != nil || from.Year() < 1 || from.Format(time.DateOnly) != in.From {
			return nil, nil, invalidInput("from must be YYYY-MM-DD (e.g. 2026-12-01)")
		}
		to, e := time.Parse(time.DateOnly, in.To)
		if e != nil || to.Year() < 1 || to.Format(time.DateOnly) != in.To || to.Before(from) || to.After(from.AddDate(0, 0, 30)) {
			return nil, nil, invalidInput("to must be YYYY-MM-DD, on or after from, spanning at most 31 days")
		}
		out, e := t.s.review.Summary(ctx, t.user, in.From, in.To)
		return out, nil, e
	case "list_schedules":
		var in struct {
			From string `json:"from"`
			To   string `json:"to"`
		}
		if decodeArgs(args, &in) != nil {
			return nil, nil, invalidInput("list_schedules requires JSON object with from and to strings (RFC3339 or YYYY-MM-DD)")
		}
		from, err := parseToolTime(in.From, t.loc, true, false)
		if err != nil {
			return nil, nil, invalidInput("from must be RFC3339 (e.g. 2026-12-06T00:00:00+08:00) or YYYY-MM-DD")
		}
		to, err := parseToolTime(in.To, t.loc, true, true)
		if err != nil {
			return nil, nil, invalidInput("to must be RFC3339 (e.g. 2026-12-06T23:59:59+08:00) or YYYY-MM-DD")
		}
		if !to.After(from) || to.Sub(from) > 31*24*time.Hour {
			return nil, nil, invalidInput("to must be after from and span at most 31 days")
		}
		out, e := t.s.calendar.List(ctx, t.user, from, to, false)
		return out, nil, e
	case "get_energy_context":
		var in struct{ Day string }
		if decodeArgs(args, &in) != nil {
			return nil, nil, invalidInput("get_energy_context requires day in YYYY-MM-DD format")
		}
		if _, e := time.Parse("2006-01-02", in.Day); e != nil {
			return nil, nil, invalidInput("day must be YYYY-MM-DD (e.g. 2026-12-06)")
		}
		profile, e := t.s.bio.Profile(ctx, t.user)
		if e != nil {
			return nil, nil, e
		}
		var energy api.EnergyTodayResponse
		var curve, shields, alert []byte
		energy.LocalDay = in.Day
		e = t.s.pool.QueryRow(ctx, "SELECT computed_at,score,tier,data_freshness,hourly_curve,focus_shields,overload_alert FROM energy_snapshots WHERE user_id=$1 AND local_day=$2::date ORDER BY computed_at DESC LIMIT 1", t.user, in.Day).Scan(&energy.ComputedAt, &energy.Score, &energy.Tier, &energy.DataFreshness, &curve, &shields, &alert)
		if errors.Is(e, pgx.ErrNoRows) {
			return map[string]any{"available": false, "localDay": in.Day, "dataFreshness": "baseline_only", "profile": map[string]any{"workStartMinute": profile.WorkStartMinute, "workEndMinute": profile.WorkEndMinute, "chronotype": profile.Chronotype, "preferredFocusWindows": profile.PreferredFocusWindows, "minRecoveryBufferMin": profile.MinRecoveryBufferMin}}, nil, nil
		} else if e == nil {
			if e = json.Unmarshal(curve, &energy.HourlyCurve); e == nil {
				e = json.Unmarshal(shields, &energy.FocusShields)
			}
			if e == nil && len(alert) > 0 {
				e = json.Unmarshal(alert, &energy.OverloadAlert)
			}
		}
		if e != nil {
			return nil, nil, e
		}
		return map[string]any{"available": true, "localDay": in.Day, "computedAt": energy.ComputedAt, "score": energy.Score, "tier": energy.Tier, "dataFreshness": energy.DataFreshness, "hourlyCurve": energy.HourlyCurve, "focusShields": energy.FocusShields, "overloadAlert": energy.OverloadAlert, "profile": map[string]any{"workStartMinute": profile.WorkStartMinute, "workEndMinute": profile.WorkEndMinute, "chronotype": profile.Chronotype, "preferredFocusWindows": profile.PreferredFocusWindows, "minRecoveryBufferMin": profile.MinRecoveryBufferMin}}, nil, nil
	case "list_workspaces":
		if decodeArgs(args, &struct{}{}) != nil {
			return nil, nil, ErrValidation
		}
		workspaces, e := t.s.team.List(ctx, t.user)
		if e != nil {
			return nil, nil, e
		}
		out := []any{}
		for _, w := range workspaces {
			members, e := t.s.team.Members(ctx, t.user, w.ID)
			if e != nil {
				return nil, nil, e
			}
			public := []any{}
			for _, m := range members {
				public = append(public, map[string]any{"userId": m.UserID, "displayName": m.DisplayName, "privacyLevel": m.PrivacyLevel})
			}
			out = append(out, map[string]any{"id": w.ID, "name": w.Name, "members": public})
		}
		return out, nil, nil
	case "find_team_golden_windows":
		var in struct {
			WorkspaceID       uuid.UUID         `json:"workspaceId"`
			DurationMinutes   int               `json:"durationMinutes"`
			WindowStart       string            `json:"windowStart"`
			WindowEnd         string            `json:"windowEnd"`
			CognitiveLoad     api.CognitiveLoad `json:"cognitiveLoad"`
			RequiredMemberIDs []uuid.UUID       `json:"requiredMemberIds"`
		}
		if decodeArgs(args, &in) != nil {
			return nil, nil, invalidInput("find_team_golden_windows requires workspaceId, durationMinutes (15-480), windowStart, windowEnd, cognitiveLoad (high|medium|low), requiredMemberIds")
		}
		winStart, err := parseToolTime(in.WindowStart, t.loc, true, false)
		if err != nil {
			return nil, nil, invalidInput("windowStart must be RFC3339 or YYYY-MM-DD")
		}
		winEnd, err := parseToolTime(in.WindowEnd, t.loc, true, true)
		if err != nil {
			return nil, nil, invalidInput("windowEnd must be RFC3339 or YYYY-MM-DD")
		}
		if in.WorkspaceID == uuid.Nil || in.DurationMinutes < 15 || in.DurationMinutes > 480 || !winEnd.After(winStart) || winEnd.Sub(winStart) > 14*24*time.Hour || len(in.RequiredMemberIDs) == 0 || len(in.RequiredMemberIDs) > 100 || !validLoad(in.CognitiveLoad) {
			return nil, nil, invalidInput("check workspaceId, durationMinutes (15-480), windowStart < windowEnd (<=14 days), cognitiveLoad (high|medium|low), and non-empty requiredMemberIds")
		}
		max := 3
		respect := true
		out, e := t.s.team.RecommendReadOnly(ctx, t.user, in.WorkspaceID, api.RecommendMeetingRequest{Title: "团队会议", DurationMinutes: in.DurationMinutes, CognitiveLoad: in.CognitiveLoad, ParticipantIDs: in.RequiredMemberIDs, SearchFrom: winStart, SearchTo: winEnd, RespectFocusShields: &respect, MaxResults: &max})
		return out, nil, e
	case "compute_rescue_options":
		var in struct {
			LocalDay      string                  `json:"localDay"`
			Day           string                  `json:"day"`
			TriggerReason api.RescueTriggerReason `json:"triggerReason"`
			UrgentTask    *toolUrgentTask         `json:"urgentTask"`
		}
		if decodeArgs(args, &in) != nil {
			return nil, nil, invalidInput("compute_rescue_options requires localDay (YYYY-MM-DD) and triggerReason (urgent_task|wearable_fatigue|team_meeting_overload)")
		}
		day := strings.TrimSpace(in.LocalDay)
		if day == "" {
			day = strings.TrimSpace(in.Day)
		}
		urgent, err := in.UrgentTask.toDTO(t.loc)
		if err != nil {
			return nil, nil, err
		}
		includeAI := false
		request := api.RescueOptionsRequest{Day: day, TriggerReason: in.TriggerReason, UrgentTask: urgent, IncludeAIAnalysis: &includeAI}
		if err := validateRescue(request); err != nil {
			return nil, nil, err
		}
		out, e := t.s.rescue.Options(ctx, t.user, request)
		return out, nil, e
	case "preview_goal_decomposition":
		var in struct {
			GoalID                 uuid.UUID               `json:"goalId"`
			CadenceMode            api.GoalCadenceMode     `json:"cadenceMode"`
			TimesPerWeek           int                     `json:"timesPerWeek"`
			SessionDurationMinutes int                     `json:"sessionDurationMinutes"`
			HorizonDays            int                     `json:"horizonDays"`
			PreferredPeriod        api.GoalPreferredPeriod `json:"preferredPeriod"`
			ExtraContext           string                  `json:"extraContext"`
		}
		if decodeArgs(args, &in) != nil || in.GoalID == uuid.Nil {
			return nil, nil, invalidInput("preview_goal_decomposition requires goalId (UUID from list_planning_backlog)")
		}
		useAI := false
		out, e := t.s.decompose.Preview(ctx, t.user, in.GoalID, api.GoalDecomposePreviewRequest{
			CadenceMode:            in.CadenceMode,
			TimesPerWeek:           in.TimesPerWeek,
			SessionDurationMinutes: in.SessionDurationMinutes,
			HorizonDays:            in.HorizonDays,
			PreferredPeriod:        in.PreferredPeriod,
			ExtraContext:           in.ExtraContext,
			UseAI:                  &useAI,
		})
		return out, nil, e
	case "propose_actions":
		var in struct {
			Actions []proposedAction `json:"actions"`
		}
		if decodeArgs(args, &in) != nil || len(in.Actions) == 0 || len(in.Actions) > 20 {
			return nil, nil, invalidInput("propose_actions requires a non-empty actions array (1-20 items); each item needs kind and matching payload")
		}
		out := []api.AssistantActionProposal{}
		for _, a := range in.Actions {
			p, e := t.propose(ctx, a)
			if e != nil {
				return nil, nil, e
			}
			out = append(out, p)
		}
		return map[string]any{"proposals": proposalStates(out), "requiresUserConfirmation": true}, out, nil
	}
	return nil, nil, ErrValidation
}
func validLoad(load api.CognitiveLoad) bool {
	return slices.Contains([]api.CognitiveLoad{"low", "medium", "high"}, load)
}
func validCategory(c api.ScheduleCategory) bool {
	return slices.Contains([]api.ScheduleCategory{"deep_work", "meeting", "recovery", "routine", "urgent"}, c)
}
func validFlexibility(f api.Flexibility) bool {
	return slices.Contains([]api.Flexibility{"hard_locked", "flexible", "focus_shield"}, f)
}
func validAttributeTag(tag string) bool {
	return tag == "" || slices.Contains([]string{"review", "collaboration", "coding", "research", "routine", "study", "homework", "exam", "meeting", "project", "recovery"}, tag)
}
func validateRescue(in api.RescueOptionsRequest) error {
	if _, e := time.Parse("2006-01-02", in.Day); e != nil {
		return invalidInput("day/localDay must be YYYY-MM-DD")
	}
	if !slices.Contains([]api.RescueTriggerReason{"urgent_task", "wearable_fatigue", "team_meeting_overload"}, in.TriggerReason) {
		return invalidInput("triggerReason must be one of: urgent_task, wearable_fatigue, team_meeting_overload")
	}
	if in.TriggerReason == "urgent_task" {
		u := in.UrgentTask
		if u == nil || strings.TrimSpace(u.Title) == "" || utf8.RuneCountInString(u.Title) > 200 || u.DurationMinutes < 15 || u.DurationMinutes > 480 || !validLoad(u.CognitiveLoad) || !u.DeadlineAt.After(time.Now()) {
			return invalidInput("urgent_task requires urgentTask with title, durationMinutes (15-480), cognitiveLoad (high|medium|low), and a future deadlineAt")
		}
	}
	return nil
}

type toolUrgentTask struct {
	Title           string            `json:"title"`
	Notes           string            `json:"notes,omitempty"`
	DurationMinutes int               `json:"durationMinutes"`
	CognitiveLoad   api.CognitiveLoad `json:"cognitiveLoad"`
	DeadlineAt      string            `json:"deadlineAt"`
}

func (u *toolUrgentTask) toDTO(loc *time.Location) (*api.UrgentTaskDTO, error) {
	if u == nil {
		return nil, nil
	}
	dl, err := parseToolTime(u.DeadlineAt, loc, true, true)
	if err != nil {
		return nil, invalidInput("urgentTask.deadlineAt must be RFC3339 (e.g. 2026-12-06T22:00:00+08:00)")
	}
	return &api.UrgentTaskDTO{
		Title:           strings.TrimSpace(u.Title),
		Notes:           u.Notes,
		DurationMinutes: u.DurationMinutes,
		CognitiveLoad:   u.CognitiveLoad,
		DeadlineAt:      dl,
	}, nil
}

type toolCreateSchedule struct {
	Presentation    *api.SchedulePresentation `json:"presentation,omitempty"`
	Title           string                    `json:"title"`
	Notes           string                    `json:"notes,omitempty"`
	Category        api.ScheduleCategory      `json:"category"`
	CognitiveLoad   api.CognitiveLoad         `json:"cognitiveLoad"`
	Flexibility     api.Flexibility           `json:"flexibility"`
	StartAt         string                    `json:"startAt"`
	EndAt           string                    `json:"endAt"`
	DeadlineAt      *string                   `json:"deadlineAt,omitempty"`
	ReminderMinutes *int                      `json:"reminderMinutes,omitempty"`
	AllowOverlap    bool                      `json:"allowOverlap,omitempty"`
}

func (c *toolCreateSchedule) toRequest(loc *time.Location) (api.CreateScheduleItemRequest, error) {
	var out api.CreateScheduleItemRequest
	if c == nil {
		return out, invalidInput("create_schedule requires create object with title, startAt, endAt")
	}
	title := strings.TrimSpace(c.Title)
	if title == "" || utf8.RuneCountInString(title) > 200 {
		return out, invalidInput("create.title must be 1-200 characters")
	}
	startAt, err := parseToolTime(c.StartAt, loc, false, false)
	if err != nil {
		return out, invalidInput("create.startAt must be RFC3339 (e.g. 2026-12-06T14:00:00+08:00) or YYYY-MM-DDTHH:MM")
	}
	endAt, err := parseToolTime(c.EndAt, loc, false, false)
	if err != nil {
		return out, invalidInput("create.endAt must be RFC3339 (e.g. 2026-12-06T15:00:00+08:00) or YYYY-MM-DDTHH:MM")
	}
	if !endAt.After(startAt) || endAt.Sub(startAt) < time.Minute || endAt.Sub(startAt) > 62*24*time.Hour {
		return out, invalidInput("create.endAt must be after create.startAt (at least 1 minute)")
	}
	category := api.ScheduleCategory(strings.TrimSpace(string(c.Category)))
	if category == "" {
		category = "routine"
	}
	if !validCategory(category) {
		return out, invalidInput("create.category must be one of: deep_work, meeting, recovery, routine, urgent")
	}
	load := api.CognitiveLoad(strings.TrimSpace(string(c.CognitiveLoad)))
	if load == "" {
		load = "medium"
	}
	if !validLoad(load) {
		return out, invalidInput("create.cognitiveLoad must be one of: high, medium, low")
	}
	flex := api.Flexibility(strings.TrimSpace(string(c.Flexibility)))
	if flex == "" {
		flex = "flexible"
	}
	if !validFlexibility(flex) {
		return out, invalidInput("create.flexibility must be one of: hard_locked, flexible, focus_shield")
	}
	var deadlineAt *time.Time
	if c.DeadlineAt != nil && strings.TrimSpace(*c.DeadlineAt) != "" {
		dl, err := parseToolTime(*c.DeadlineAt, loc, true, true)
		if err != nil {
			return out, invalidInput("create.deadlineAt must be RFC3339 or YYYY-MM-DD")
		}
		deadlineAt = &dl
	}
	if c.ReminderMinutes != nil && (*c.ReminderMinutes < 0 || *c.ReminderMinutes > 525600) {
		return out, invalidInput("create.reminderMinutes must be between 0 and 525600")
	}
	return api.CreateScheduleItemRequest{
		Presentation:    c.Presentation,
		Title:           title,
		Notes:           c.Notes,
		Category:        category,
		CognitiveLoad:   load,
		Flexibility:     flex,
		StartAt:         startAt,
		EndAt:           endAt,
		DeadlineAt:      deadlineAt,
		ReminderMinutes: c.ReminderMinutes,
		AllowOverlap:    c.AllowOverlap,
	}, nil
}

type toolUpdateSchedule struct {
	Presentation    *api.SchedulePresentation `json:"presentation,omitempty"`
	Title           *string                   `json:"title,omitempty"`
	Notes           *string                   `json:"notes,omitempty"`
	Category        *api.ScheduleCategory     `json:"category,omitempty"`
	CognitiveLoad   *api.CognitiveLoad        `json:"cognitiveLoad,omitempty"`
	Flexibility     *api.Flexibility          `json:"flexibility,omitempty"`
	Status          *api.ScheduleStatus       `json:"status,omitempty"`
	StartAt         *string                   `json:"startAt,omitempty"`
	EndAt           *string                   `json:"endAt,omitempty"`
	DeadlineAt      json.RawMessage           `json:"deadlineAt,omitempty"`
	ClearDeadline   *bool                     `json:"clearDeadline,omitempty"`
	ReminderMinutes *int                      `json:"reminderMinutes,omitempty"`
	AllowOverlap    *bool                     `json:"allowOverlap,omitempty"`
}

func (u *toolUpdateSchedule) toRequest(loc *time.Location) (api.UpdateScheduleItemRequest, error) {
	var out api.UpdateScheduleItemRequest
	if u == nil {
		return out, invalidInput("update_schedule requires update object")
	}
	out.Presentation = u.Presentation
	out.Title = u.Title
	out.Notes = u.Notes
	if u.Category != nil {
		if !validCategory(*u.Category) {
			return out, invalidInput("update.category must be one of: deep_work, meeting, recovery, routine, urgent")
		}
		out.Category = u.Category
	}
	if u.CognitiveLoad != nil {
		if !validLoad(*u.CognitiveLoad) {
			return out, invalidInput("update.cognitiveLoad must be one of: high, medium, low")
		}
		out.CognitiveLoad = u.CognitiveLoad
	}
	if u.Flexibility != nil {
		if !validFlexibility(*u.Flexibility) {
			return out, invalidInput("update.flexibility must be one of: hard_locked, flexible, focus_shield")
		}
		out.Flexibility = u.Flexibility
	}
	out.Status = u.Status
	if u.StartAt != nil && strings.TrimSpace(*u.StartAt) != "" {
		t, err := parseToolTime(*u.StartAt, loc, false, false)
		if err != nil {
			return out, invalidInput("update.startAt must be RFC3339 or YYYY-MM-DDTHH:MM")
		}
		out.StartAt = &t
	}
	if u.EndAt != nil && strings.TrimSpace(*u.EndAt) != "" {
		t, err := parseToolTime(*u.EndAt, loc, false, false)
		if err != nil {
			return out, invalidInput("update.endAt must be RFC3339 or YYYY-MM-DDTHH:MM")
		}
		out.EndAt = &t
	}
	if raw := strings.TrimSpace(string(u.DeadlineAt)); raw != "" {
		if raw == "null" {
			out.DeadlineAt = api.NullableField[time.Time]{Set: true, Valid: false}
		} else {
			var s string
			if json.Unmarshal(u.DeadlineAt, &s) != nil {
				return out, invalidInput("update.deadlineAt must be RFC3339 string or null")
			}
			if strings.TrimSpace(s) == "" {
				out.DeadlineAt = api.NullableField[time.Time]{Set: true, Valid: false}
			} else {
				dl, err := parseToolTime(s, loc, true, true)
				if err != nil {
					return out, invalidInput("update.deadlineAt must be RFC3339 or YYYY-MM-DD")
				}
				out.DeadlineAt = api.NullableField[time.Time]{Set: true, Valid: true, Value: dl}
			}
		}
	}
	out.ClearDeadline = u.ClearDeadline
	out.ReminderMinutes = u.ReminderMinutes
	out.AllowOverlap = u.AllowOverlap
	return out, nil
}

type toolRescueRequest struct {
	Day           string                  `json:"day"`
	LocalDay      string                  `json:"localDay"`
	TriggerReason api.RescueTriggerReason `json:"triggerReason"`
	UrgentTask    *toolUrgentTask         `json:"urgentTask,omitempty"`
}

func (r *toolRescueRequest) toRequest(loc *time.Location) (*api.RescueOptionsRequest, error) {
	if r == nil {
		return nil, invalidInput("apply_rescue requires rescueRequest")
	}
	day := strings.TrimSpace(r.Day)
	if day == "" {
		day = strings.TrimSpace(r.LocalDay)
	}
	urgent, err := r.UrgentTask.toDTO(loc)
	if err != nil {
		return nil, err
	}
	req := api.RescueOptionsRequest{Day: day, TriggerReason: r.TriggerReason, UrgentTask: urgent}
	if err := validateRescue(req); err != nil {
		return nil, err
	}
	return &req, nil
}

type toolConfirmMeeting struct {
	Title          string            `json:"title"`
	Description    string            `json:"description,omitempty"`
	CognitiveLoad  api.CognitiveLoad `json:"cognitiveLoad"`
	ParticipantIDs []uuid.UUID       `json:"participantIds"`
	OptionalIDs    []uuid.UUID       `json:"optionalIds,omitempty"`
	StartAt        string            `json:"startAt"`
	EndAt          string            `json:"endAt"`
}

func (m *toolConfirmMeeting) toRequest(loc *time.Location) (api.ConfirmMeetingRequest, error) {
	var out api.ConfirmMeetingRequest
	if m == nil {
		return out, invalidInput("confirm_meeting requires meeting object")
	}
	startAt, err := parseToolTime(m.StartAt, loc, false, false)
	if err != nil {
		return out, invalidInput("meeting.startAt must be RFC3339")
	}
	endAt, err := parseToolTime(m.EndAt, loc, false, false)
	if err != nil {
		return out, invalidInput("meeting.endAt must be RFC3339")
	}
	return api.ConfirmMeetingRequest{
		Title:          strings.TrimSpace(m.Title),
		Description:    m.Description,
		CognitiveLoad:  m.CognitiveLoad,
		ParticipantIDs: m.ParticipantIDs,
		OptionalIDs:    m.OptionalIDs,
		StartAt:        startAt,
		EndAt:          endAt,
	}, nil
}

type proposedAction struct {
	Kind          string              `json:"kind"`
	ItemID        uuid.UUID           `json:"itemId"`
	Create        *toolCreateSchedule `json:"create"`
	Update        *toolUpdateSchedule `json:"update"`
	RescueRequest *toolRescueRequest  `json:"rescueRequest"`
	WorkspaceID   uuid.UUID           `json:"workspaceId"`
	Meeting       *toolConfirmMeeting `json:"meeting"`
}

func (t *domainTools) propose(ctx context.Context, a proposedAction) (api.AssistantActionProposal, error) {
	p := api.AssistantActionProposal{ID: uuid.New(), Kind: a.Kind, Status: "pending", Conflicts: []api.CaptureConflict{}}
	switch a.Kind {
	case "create_schedule":
		create, e := a.Create.toRequest(t.loc)
		if e != nil {
			return p, e
		}
		create.Presentation, e = t.ownedPresentation(ctx, create.Presentation)
		if e != nil {
			return p, e
		}
		d, e := aicapture.ReviewDraft(ctx, t.s.pool, t.user, t.now, create)
		if e != nil {
			return p, e
		}
		p.CreateDraft = &d
		p.Conflicts = d.Conflicts
		p.Summary = "新建日程：" + d.Title
	case "update_schedule", "cancel_schedule":
		if a.ItemID == uuid.Nil {
			return p, invalidInput("update_schedule and cancel_schedule require itemId (schedule UUID from list_schedules)")
		}
		it, e := t.s.calendar.Get(ctx, t.user, a.ItemID)
		if e != nil {
			return p, e
		}
		if it.MeetingProposalID != nil || it.Status == "cancelled" {
			return p, ErrValidation
		}
		p.Item = &it
		if a.Kind == "cancel_schedule" {
			p.Summary = "取消日程：" + it.Title
			return p, nil
		}
		u, e := a.Update.toRequest(t.loc)
		if e != nil {
			return p, e
		}
		u.Presentation, e = t.ownedPresentation(ctx, u.Presentation)
		if e != nil {
			return p, e
		}
		// Overlap authorization and state transitions are explicit client decisions.
		u.AllowOverlap = nil
		if u.Status != nil && *u.Status != "planned" && *u.Status != "completed" {
			return p, invalidInput("update.status must be planned or completed")
		}
		after := it
		if u.Title != nil {
			after.Title = *u.Title
		}
		if u.Notes != nil {
			after.Notes = *u.Notes
		}
		if u.Category != nil {
			after.Category = *u.Category
		}
		if u.CognitiveLoad != nil {
			after.CognitiveLoad = *u.CognitiveLoad
		}
		if u.Flexibility != nil {
			after.Flexibility = *u.Flexibility
		}
		if u.StartAt != nil {
			after.StartAt = *u.StartAt
		}
		if u.EndAt != nil {
			after.EndAt = *u.EndAt
		}
		if u.ReminderMinutes != nil {
			after.ReminderMinutes = *u.ReminderMinutes
		}
		if u.ShouldClearDeadline() {
			after.DeadlineAt = nil
		} else if u.DeadlineAt.Set {
			after.DeadlineAt = &u.DeadlineAt.Value
		}
		if u.Presentation != nil {
			after.Presentation = u.Presentation
		}
		if !after.EndAt.After(after.StartAt) {
			return p, invalidInput("resulting endAt must be after startAt")
		}
		minutes := after.ReminderMinutes
		d, e := aicapture.ReviewDraft(ctx, t.s.pool, t.user, t.now, api.CreateScheduleItemRequest{Title: after.Title, Notes: after.Notes, Category: after.Category, CognitiveLoad: after.CognitiveLoad, Flexibility: after.Flexibility, StartAt: after.StartAt, EndAt: after.EndAt, DeadlineAt: after.DeadlineAt, ReminderMinutes: &minutes, Presentation: after.Presentation})
		if e != nil {
			return p, e
		}
		for _, c := range d.Conflicts {
			if c.ItemID != it.ID {
				p.Conflicts = append(p.Conflicts, c)
			}
		}
		p.Update = &u
		p.Summary = "修改日程：" + after.Title
	case "apply_rescue":
		req, e := a.RescueRequest.toRequest(t.loc)
		if e != nil {
			return p, e
		}
		out, e := t.s.rescue.Options(ctx, t.user, *req)
		if e != nil {
			return p, e
		}
		p.RescueRequest = req
		p.RescueOptions = &out
		p.Summary = "选择并确认救援策略"
	case "confirm_meeting":
		if a.WorkspaceID == uuid.Nil {
			return p, invalidInput("confirm_meeting requires workspaceId and meeting")
		}
		m, e := a.Meeting.toRequest(t.loc)
		if e != nil {
			return p, e
		}
		duration := m.EndAt.Sub(m.StartAt)
		if m.StartAt.IsZero() || duration < 15*time.Minute || duration > 480*time.Minute || duration%time.Minute != 0 || strings.TrimSpace(m.Title) == "" || utf8.RuneCountInString(m.Title) > 200 || !validLoad(m.CognitiveLoad) || len(m.ParticipantIDs) == 0 || len(m.ParticipantIDs) > 100 {
			return p, invalidInput("confirm_meeting requires valid title, duration (15-480 whole minutes), cognitiveLoad (high|medium|low), and participantIds")
		}
		max := 3
		respect := true
		out, e := t.s.team.RecommendReadOnly(ctx, t.user, a.WorkspaceID, api.RecommendMeetingRequest{Title: m.Title, DurationMinutes: int(duration / time.Minute), CognitiveLoad: m.CognitiveLoad, ParticipantIDs: m.ParticipantIDs, OptionalIDs: m.OptionalIDs, SearchFrom: m.StartAt, SearchTo: m.EndAt, MaxResults: &max, RespectFocusShields: &respect})
		if e != nil {
			return p, e
		}
		valid := false
		for _, r := range out.Recommendations {
			if r.StartAt.Equal(m.StartAt) && r.EndAt.Equal(m.EndAt) {
				valid = true
				m.RecommendationMeta = &api.MeetingRecommendationMeta{Rank: r.Rank, Score: r.Score, Breakdown: &r.Breakdown, ExplanationTags: r.ExplanationTags, Summary: r.Summary}
				break
			}
		}
		if !valid {
			return p, invalidInput("meeting startAt/endAt must match a valid recommended window from find_team_golden_windows")
		}
		m.ProposalID = nil
		p.WorkspaceID = &a.WorkspaceID
		p.Meeting = &m
		p.Summary = "确认团队会议：" + m.Title
	default:
		return p, invalidInput("action.kind must be one of: create_schedule, update_schedule, cancel_schedule, apply_rescue, confirm_meeting")
	}
	return p, nil
}

// Model-supplied metadata is advisory. Only owned goals supply trusted titles;
// preserve the display attribute while dropping hallucinated/foreign links.
func (t *domainTools) ownedPresentation(ctx context.Context, in *api.SchedulePresentation) (*api.SchedulePresentation, error) {
	if in == nil {
		return nil, nil
	}
	out := *in
	out.AttributeTag = strings.TrimSpace(out.AttributeTag)
	if !validAttributeTag(out.AttributeTag) {
		return nil, invalidInput("presentation.attributeTag must be one of: review, collaboration, coding, research, routine, study, homework, exam, meeting, project, recovery")
	}
	out.GoalID, out.GoalTitle = "", ""
	id, err := uuid.Parse(strings.TrimSpace(in.GoalID))
	if err == nil && id != uuid.Nil {
		goals, err := t.s.planning.ListGoals(ctx, t.user)
		if err != nil {
			return nil, err
		}
		for _, g := range goals {
			if g.ID == id {
				out.GoalID, out.GoalTitle = g.ID.String(), g.Title
				break
			}
		}
	}
	if out.AttributeTag == "" && out.GoalID == "" && out.GoalTitle == "" {
		return nil, nil
	}
	return &out, nil
}
