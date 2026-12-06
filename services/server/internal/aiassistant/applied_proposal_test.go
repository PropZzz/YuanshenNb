package aiassistant

import (
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/testutil"
	"testing"
	"time"
)

func TestPostgresAppliedCreateProposalUsesSavedSchedule(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := assistantUser(t, pool), assistantUser(t, pool)
	svc := NewService(pool, nil, 0, 0)
	session, err := svc.CreateSession(t.Context(), user, "")
	if err != nil {
		t.Fatal(err)
	}
	start := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	proposal := api.AssistantActionProposal{ID: uuid.New(), Kind: "create_schedule", Status: "pending", CreateDraft: &api.CaptureDraft{CreateScheduleItemRequest: api.CreateScheduleItemRequest{Title: "旧标题", StartAt: start, EndAt: start.Add(time.Hour)}, MissingFields: []string{"notes"}, Conflicts: []api.CaptureConflict{{Title: "旧冲突"}}, EnergyAdvice: &api.CaptureEnergyAdvice{Summary: "旧建议"}, SuggestedAction: "confirm_overlap"}, Conflicts: []api.CaptureConflict{{Title: "旧冲突"}}}
	message := uuid.New()
	raw, _ := json.Marshal([]api.AssistantActionProposal{proposal})
	if _, err = pool.Exec(t.Context(), "INSERT INTO ai_assistant_messages(id,session_id,user_id,role,action_proposals) VALUES($1,$2,$3,'assistant',$4)", message, session.ID, user, raw); err != nil {
		t.Fatal(err)
	}
	next := start.AddDate(0, 0, 1)
	deadline := next.Add(2 * time.Hour)
	reminder := 25
	item, err := svc.calendar.Create(t.Context(), user, api.CreateScheduleItemRequest{Title: "新标题", Notes: "已修改", StartAt: next, EndAt: next.Add(45 * time.Minute), Category: api.CategoryDeepWork, CognitiveLoad: api.LoadHigh, Flexibility: api.FlexibilityFlexible, DeadlineAt: &deadline, ReminderMinutes: &reminder, Presentation: &api.SchedulePresentation{AttributeTag: "study"}})
	if err != nil {
		t.Fatal(err)
	}
	foreign, err := svc.calendar.Create(t.Context(), other, api.CreateScheduleItemRequest{Title: "他人私密标题", StartAt: next, EndAt: next.Add(time.Hour), Category: api.CategoryRoutine, CognitiveLoad: api.LoadLow, Flexibility: api.FlexibilityFlexible})
	if err != nil {
		t.Fatal(err)
	}
	for _, resource := range []*uuid.UUID{nil, func() *uuid.UUID { id := uuid.New(); return &id }(), &foreign.ID} {
		_, err = svc.UpdateProposal(t.Context(), user, session.ID, message, proposal.ID, api.AssistantUpdateProposalRequest{Status: "applied", AppliedResourceID: resource})
		if !errors.Is(err, ErrNotFound) && !errors.Is(err, ErrValidation) {
			t.Fatalf("accepted missing/foreign resource %v: %v", resource, err)
		}
	}
	in := api.AssistantUpdateProposalRequest{Status: "applied", AppliedResourceID: &item.ID}
	out, err := svc.UpdateProposal(t.Context(), user, session.ID, message, proposal.ID, in)
	if err != nil {
		t.Fatal(err)
	}
	draft := out.CreateDraft
	if draft == nil || !draft.StartAt.Equal(item.StartAt) || !draft.EndAt.Equal(item.EndAt) || draft.Title != item.Title || draft.Notes != item.Notes || draft.Category != item.Category || draft.CognitiveLoad != item.CognitiveLoad || draft.Flexibility != item.Flexibility || draft.DeadlineAt == nil || !draft.DeadlineAt.Equal(*item.DeadlineAt) || draft.ReminderMinutes == nil || *draft.ReminderMinutes != item.ReminderMinutes || draft.Presentation == nil || draft.Presentation.AttributeTag != "study" {
		t.Fatalf("saved proposal retained stale draft %+v", draft)
	}
	if len(out.Conflicts) != 0 || len(draft.Conflicts) != 0 || len(draft.MissingFields) != 0 || draft.EnergyAdvice != nil || draft.RescuePrefill != nil {
		t.Fatalf("stale advice retained %+v", out)
	}
	// Metadata replays stay idempotent even when the schedule later changes.
	if _, err = pool.Exec(t.Context(), "UPDATE schedule_items SET start_at=start_at+interval '1 day',end_at=end_at+interval '1 day',deadline_at=deadline_at+interval '1 day' WHERE id=$1", item.ID); err != nil {
		t.Fatal(err)
	}
	replay, err := svc.UpdateProposal(t.Context(), user, session.ID, message, proposal.ID, in)
	if err != nil || !replay.CreateDraft.StartAt.Equal(item.StartAt) {
		t.Fatalf("replay changed snapshot %+v %v", replay, err)
	}
	history, err := svc.Messages(t.Context(), user, session.ID)
	if err != nil || len(history) != 1 || len(history[0].ActionProposals) != 1 || !history[0].ActionProposals[0].CreateDraft.StartAt.Equal(item.StartAt) {
		t.Fatalf("history did not retain applied snapshot %+v %v", history, err)
	}
}
