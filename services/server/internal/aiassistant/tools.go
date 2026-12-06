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

type domainTools struct {
	s    *Service
	user uuid.UUID
	now  time.Time
}

func newDomainTools(s *Service, user uuid.UUID, now time.Time) *domainTools {
	return &domainTools{s, user, now}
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
			return nil, nil, ErrValidation
		}
		from, e := time.Parse(time.DateOnly, in.From)
		if e != nil || from.Year() < 1 || from.Format(time.DateOnly) != in.From {
			return nil, nil, ErrValidation
		}
		to, e := time.Parse(time.DateOnly, in.To)
		if e != nil || to.Year() < 1 || to.Format(time.DateOnly) != in.To || to.Before(from) || to.After(from.AddDate(0, 0, 30)) {
			return nil, nil, ErrValidation
		}
		out, e := t.s.review.Summary(ctx, t.user, in.From, in.To)
		return out, nil, e
	case "list_schedules":
		var in struct{ From, To time.Time }
		if decodeArgs(args, &in) != nil || in.From.IsZero() || !in.To.After(in.From) || in.To.Sub(in.From) > 31*24*time.Hour {
			return nil, nil, ErrValidation
		}
		out, e := t.s.calendar.List(ctx, t.user, in.From, in.To, false)
		return out, nil, e
	case "get_energy_context":
		var in struct{ Day string }
		if decodeArgs(args, &in) != nil {
			return nil, nil, ErrValidation
		}
		if _, e := time.Parse("2006-01-02", in.Day); e != nil {
			return nil, nil, ErrValidation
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
			WorkspaceID            uuid.UUID
			DurationMinutes        int
			WindowStart, WindowEnd time.Time
			CognitiveLoad          api.CognitiveLoad
			RequiredMemberIDs      []uuid.UUID
		}
		if decodeArgs(args, &in) != nil || in.WorkspaceID == uuid.Nil || in.DurationMinutes < 15 || in.DurationMinutes > 480 || in.WindowStart.IsZero() || !in.WindowEnd.After(in.WindowStart) || in.WindowEnd.Sub(in.WindowStart) > 14*24*time.Hour || len(in.RequiredMemberIDs) == 0 || len(in.RequiredMemberIDs) > 100 || !validLoad(in.CognitiveLoad) {
			return nil, nil, ErrValidation
		}
		max := 3
		respect := true
		out, e := t.s.team.RecommendReadOnly(ctx, t.user, in.WorkspaceID, api.RecommendMeetingRequest{Title: "团队会议", DurationMinutes: in.DurationMinutes, CognitiveLoad: in.CognitiveLoad, ParticipantIDs: in.RequiredMemberIDs, SearchFrom: in.WindowStart, SearchTo: in.WindowEnd, RespectFocusShields: &respect, MaxResults: &max})
		return out, nil, e
	case "compute_rescue_options":
		var in struct {
			LocalDay      string
			TriggerReason api.RescueTriggerReason
			UrgentTask    *api.UrgentTaskDTO
		}
		if decodeArgs(args, &in) != nil {
			return nil, nil, ErrValidation
		}
		request := api.RescueOptionsRequest{Day: in.LocalDay, TriggerReason: in.TriggerReason, UrgentTask: in.UrgentTask}
		if validateRescue(request) != nil {
			return nil, nil, ErrValidation
		}
		out, e := t.s.rescue.Options(ctx, t.user, request)
		return out, nil, e
	case "propose_actions":
		var in struct {
			Actions []proposedAction `json:"actions"`
		}
		if decodeArgs(args, &in) != nil || len(in.Actions) == 0 || len(in.Actions) > 20 {
			return nil, nil, ErrValidation
		}
		out := []api.AssistantActionProposal{}
		for _, a := range in.Actions {
			p, e := t.propose(ctx, a)
			if e != nil {
				return nil, nil, e
			}
			out = append(out, p)
		}
		return map[string]any{"proposals": out, "requiresUserConfirmation": true}, out, nil
	}
	return nil, nil, ErrValidation
}
func validLoad(load api.CognitiveLoad) bool {
	return slices.Contains([]api.CognitiveLoad{"low", "medium", "high"}, load)
}
func validateRescue(in api.RescueOptionsRequest) error {
	if _, e := time.Parse("2006-01-02", in.Day); e != nil {
		return ErrValidation
	}
	if !slices.Contains([]api.RescueTriggerReason{"urgent_task", "wearable_fatigue", "team_meeting_overload"}, in.TriggerReason) {
		return ErrValidation
	}
	if in.TriggerReason == "urgent_task" {
		u := in.UrgentTask
		if u == nil || strings.TrimSpace(u.Title) == "" || utf8.RuneCountInString(u.Title) > 200 || u.DurationMinutes < 15 || u.DurationMinutes > 480 || !validLoad(u.CognitiveLoad) || !u.DeadlineAt.After(time.Now()) {
			return ErrValidation
		}
	}
	return nil
}

type proposedAction struct {
	Kind          string                         `json:"kind"`
	ItemID        uuid.UUID                      `json:"itemId"`
	Create        *api.CreateScheduleItemRequest `json:"create"`
	Update        *api.UpdateScheduleItemRequest `json:"update"`
	RescueRequest *api.RescueOptionsRequest      `json:"rescueRequest"`
	WorkspaceID   uuid.UUID                      `json:"workspaceId"`
	Meeting       *api.ConfirmMeetingRequest     `json:"meeting"`
}

func (t *domainTools) propose(ctx context.Context, a proposedAction) (api.AssistantActionProposal, error) {
	p := api.AssistantActionProposal{ID: uuid.New(), Kind: a.Kind, Status: "pending", Conflicts: []api.CaptureConflict{}}
	switch a.Kind {
	case "create_schedule":
		if a.Create == nil {
			return p, ErrValidation
		}
		create := *a.Create
		var e error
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
			return p, ErrValidation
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
		if a.Update == nil {
			return p, ErrValidation
		}
		u := *a.Update
		u.Presentation, e = t.ownedPresentation(ctx, u.Presentation)
		if e != nil {
			return p, e
		}
		// Overlap authorization and state transitions are explicit client decisions.
		u.AllowOverlap = nil
		if u.Status != nil && *u.Status != "planned" && *u.Status != "completed" {
			return p, ErrValidation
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
		if a.RescueRequest == nil || validateRescue(*a.RescueRequest) != nil {
			return p, ErrValidation
		}
		out, e := t.s.rescue.Options(ctx, t.user, *a.RescueRequest)
		if e != nil {
			return p, e
		}
		p.RescueRequest = a.RescueRequest
		p.RescueOptions = &out
		p.Summary = "选择并确认救援策略"
	case "confirm_meeting":
		if a.WorkspaceID == uuid.Nil || a.Meeting == nil {
			return p, ErrValidation
		}
		m := *a.Meeting
		duration := m.EndAt.Sub(m.StartAt)
		if m.StartAt.IsZero() || duration < 15*time.Minute || duration > 480*time.Minute || duration%time.Minute != 0 || strings.TrimSpace(m.Title) == "" || utf8.RuneCountInString(m.Title) > 200 || !validLoad(m.CognitiveLoad) || len(m.ParticipantIDs) == 0 || len(m.ParticipantIDs) > 100 {
			return p, ErrValidation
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
			return p, ErrValidation
		}
		m.ProposalID = nil
		p.WorkspaceID = &a.WorkspaceID
		p.Meeting = &m
		p.Summary = "确认团队会议：" + m.Title
	default:
		return p, ErrValidation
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
	out.GoalID, out.GoalTitle = "", ""
	id, err := uuid.Parse(in.GoalID)
	if err != nil || id == uuid.Nil {
		return &out, nil
	}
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
	return &out, nil
}
