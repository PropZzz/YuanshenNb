package aiassistant

import (
	"context"
	"encoding/json"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/testutil"
	"strings"
	"testing"
	"time"
)

func TestPostgresAssistantUpdateAndCancelProposalsCheckOwnedSnapshot(t *testing.T) {
	pool := testutil.Postgres(t)
	user := assistantUser(t, pool)
	s := NewService(pool, nil, 0, 0)
	tools := newDomainTools(s, user, time.Now())
	ctx := t.Context()
	start := time.Now().UTC().Truncate(time.Hour).Add(24 * time.Hour)
	it, e := s.calendar.Create(ctx, user, api.CreateScheduleItemRequest{Title: "原任务", Category: "routine", CognitiveLoad: "medium", Flexibility: "flexible", StartAt: start, EndAt: start.Add(time.Hour)})
	if e != nil {
		t.Fatal(e)
	}
	locked, e := s.calendar.Create(ctx, user, api.CreateScheduleItemRequest{Title: "固定冲突", Category: "routine", CognitiveLoad: "low", Flexibility: "hard_locked", StartAt: start.Add(2 * time.Hour), EndAt: start.Add(3 * time.Hour)})
	if e != nil {
		t.Fatal(e)
	}
	newStart, newEnd := locked.StartAt, locked.EndAt
	allow := true
	title := "新标题"
	raw, _ := json.Marshal(map[string]any{"actions": []any{map[string]any{"kind": "update_schedule", "itemId": it.ID, "update": api.UpdateScheduleItemRequest{Title: &title, StartAt: &newStart, EndAt: &newEnd, AllowOverlap: &allow}}, map[string]any{"kind": "cancel_schedule", "itemId": it.ID}}})
	_, proposals, e := tools.Execute(ctx, "propose_actions", raw)
	if e != nil || len(proposals) != 2 {
		t.Fatalf("proposals %+v %v", proposals, e)
	}
	if proposals[0].Item.Title != "原任务" || proposals[0].Update.AllowOverlap != nil || len(proposals[0].Conflicts) != 1 || proposals[0].Conflicts[0].ItemID != locked.ID || proposals[1].Item.UpdatedAt.IsZero() {
		t.Fatalf("invalid snapshot/conflicts %+v", proposals)
	}
	unchanged, e := s.calendar.Get(ctx, user, it.ID)
	if e != nil || unchanged.Title != "原任务" || !unchanged.StartAt.Equal(it.StartAt) || unchanged.Status != "planned" {
		t.Fatalf("proposal wrote item %+v %v", unchanged, e)
	}
}

func TestPostgresAssistantDomainToolsActualEnginesAndPrivacy(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user, member := assistantUser(t, pool), assistantUser(t, pool)
	s := NewService(pool, nil, time.Second*10, 12)
	tools := newDomainTools(s, user, time.Now())
	day := time.Now().UTC().AddDate(0, 0, 1)
	for day.Weekday() == time.Saturday || day.Weekday() == time.Sunday {
		day = day.AddDate(0, 0, 1)
	}
	start := time.Date(day.Year(), day.Month(), day.Day(), 9, 0, 0, 0, time.UTC)
	end := start.Add(9 * time.Hour)
	call := func(name string, args any) any {
		t.Helper()
		raw, _ := json.Marshal(args)
		out, _, e := tools.Execute(ctx, name, raw)
		if e != nil {
			t.Fatalf("%s failed %v", name, e)
		}
		return out
	}
	noSnapshot := call("get_energy_context", map[string]any{"day": start.Format("2006-01-02")}).(map[string]any)
	if noSnapshot["available"] != false || noSnapshot["dataFreshness"] != "baseline_only" || noSnapshot["score"] != nil || noSnapshot["hourlyCurve"] != nil {
		t.Fatalf("fabricated absent energy %+v", noSnapshot)
	}
	if _, e := pool.Exec(ctx, "INSERT INTO energy_snapshots(user_id,local_day,score,tier,data_freshness,hourly_curve) VALUES($1,$2,42,'strained','baseline_only','[]')", user, start.Format("2006-01-02")); e != nil {
		t.Fatal(e)
	}
	energy := call("get_energy_context", map[string]any{"day": start.Format("2006-01-02")}).(map[string]any)
	if energy["available"] != true || energy["score"] != 42 {
		t.Fatalf("latest saved energy %+v", energy)
	}
	workspace, e := s.team.Create(ctx, user, api.CreateWorkspaceRequest{Name: "真实团队"})
	if e != nil {
		t.Fatal(e)
	}
	if _, e = s.team.Join(ctx, member, api.JoinWorkspaceRequest{InviteCode: workspace.InviteCode}); e != nil {
		t.Fatal(e)
	}
	if _, e = s.team.Privacy(ctx, member, workspace.ID, "busy_only"); e != nil {
		t.Fatal(e)
	}
	if _, e = pool.Exec(ctx, "INSERT INTO schedule_items(user_id,title,category,cognitive_load,flexibility,start_at,end_at) VALUES($1,'SECRET_TEAM_TITLE','deep_work','high','hard_locked',$2,$3)", member, start.Add(time.Hour), start.Add(2*time.Hour)); e != nil {
		t.Fatal(e)
	}
	if _, e = pool.Exec(ctx, "INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,numeric_value,unit,external_id) VALUES($1,'replay_demo','heart_rate',$2,73,'bpm','secret-physiology')", member, time.Now()); e != nil {
		t.Fatal(e)
	}
	var before string
	if e = pool.QueryRow(ctx, "SELECT json_build_object('schedules',(SELECT count(*) FROM schedule_items),'snapshots',(SELECT count(*) FROM energy_snapshots),'meetings',(SELECT count(*) FROM meeting_proposals),'rescues',(SELECT count(*) FROM rescue_snapshots))::text").Scan(&before); e != nil {
		t.Fatal(e)
	}
	public := call("list_workspaces", map[string]any{})
	golden := call("find_team_golden_windows", map[string]any{"workspaceId": workspace.ID, "durationMinutes": 30, "windowStart": start, "windowEnd": end, "cognitiveLoad": "medium", "requiredMemberIds": []uuid.UUID{user, member}}).(api.RecommendMeetingResponse)
	if len(golden.Recommendations) == 0 || len(golden.Recommendations) > 3 {
		t.Fatalf("no actual golden windows %+v", golden)
	}
	for _, data := range []any{public, golden} {
		raw, _ := json.Marshal(data)
		for _, secret := range []string{"SECRET_TEAM_TITLE", "heart_rate", "hrv", "sleep", "numericValue", "predictedScore", "secret-physiology"} {
			if strings.Contains(string(raw), secret) {
				t.Fatalf("team privacy leaked %s: %s", secret, raw)
			}
		}
	}
	rescueRequest := api.RescueOptionsRequest{Day: start.Format("2006-01-02"), TriggerReason: "urgent_task", UrgentTask: &api.UrgentTaskDTO{Title: "紧急任务", DurationMinutes: 30, CognitiveLoad: "low", DeadlineAt: end}}
	rescue := call("compute_rescue_options", map[string]any{"localDay": rescueRequest.Day, "triggerReason": rescueRequest.TriggerReason, "urgentTask": rescueRequest.UrgentTask}).(api.RescueOptionsResponse)
	if rescue.BaselineVersion == "" || len(rescue.Options) != 3 {
		t.Fatalf("not actual rescue engine %+v", rescue)
	}
	window := golden.Recommendations[0]
	meeting := api.ConfirmMeetingRequest{Title: "待确认会议", CognitiveLoad: "medium", ParticipantIDs: []uuid.UUID{user, member}, StartAt: window.StartAt, EndAt: window.EndAt}
	raw, _ := json.Marshal(map[string]any{"actions": []any{map[string]any{"kind": "apply_rescue", "rescueRequest": rescueRequest}, map[string]any{"kind": "confirm_meeting", "workspaceId": workspace.ID, "meeting": meeting}}})
	_, proposals, e := tools.Execute(ctx, "propose_actions", raw)
	if e != nil || len(proposals) != 2 || proposals[0].RescueOptions.BaselineVersion != rescue.BaselineVersion || proposals[1].Meeting.RecommendationMeta == nil {
		t.Fatalf("invalid enhanced proposals %+v %v", proposals, e)
	}
	var after string
	if e = pool.QueryRow(ctx, "SELECT json_build_object('schedules',(SELECT count(*) FROM schedule_items),'snapshots',(SELECT count(*) FROM energy_snapshots),'meetings',(SELECT count(*) FROM meeting_proposals),'rescues',(SELECT count(*) FROM rescue_snapshots))::text").Scan(&after); e != nil || after != before {
		t.Fatalf("read-only tools wrote business data before=%s after=%s %v", before, after, e)
	}
}
