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

func TestPostgresAssistantFlexibleScheduleDatesAndOptionalGoalCreate(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := t.Context()
	user := assistantUser(t, pool)
	s := NewService(pool, nil, 0, 0)
	loc, err := time.LoadLocation("Asia/Shanghai")
	if err != nil {
		t.Fatal(err)
	}
	day := time.Now().In(loc).AddDate(0, 0, 1)
	dayStr := day.Format(time.DateOnly)
	start := time.Date(day.Year(), day.Month(), day.Day(), 14, 0, 0, 0, loc)
	created, err := s.calendar.Create(ctx, user, api.CreateScheduleItemRequest{
		Title: "下午复盘", Category: "routine", CognitiveLoad: "medium", Flexibility: "flexible",
		StartAt: start.UTC(), EndAt: start.Add(time.Hour).UTC(),
	})
	if err != nil {
		t.Fatal(err)
	}
	tools := newDomainTools(s, user, time.Now(), "Asia/Shanghai")

	// 1. Date-only same-day query & multi-day query & local datetime without offset.
	for _, args := range []map[string]any{
		{"from": dayStr, "to": dayStr},
		{"from": dayStr, "to": day.AddDate(0, 0, 6).Format(time.DateOnly)},
		{"from": dayStr + "T09:00:00", "to": dayStr + "T18:00:00"},
	} {
		raw, _ := json.Marshal(args)
		res, _, e := tools.Execute(ctx, "list_schedules", raw)
		if e != nil {
			t.Fatalf("list_schedules(%v) failed: %v", args, e)
		}
		items := res.([]api.ScheduleItemDTO)
		if len(items) != 1 || items[0].ID != created.ID {
			t.Fatalf("list_schedules(%v) got %+v", args, items)
		}
	}

	// 2. Creating a schedule without any goals/presentation, with local datetime and omitted defaults.
	raw, _ := json.Marshal(map[string]any{
		"actions": []any{
			map[string]any{
				"kind": "create_schedule",
				"create": map[string]any{
					"title":        "无目标自由安排",
					"startAt":      dayStr + "T16:00",
					"endAt":        dayStr + "T17:30",
					"presentation": map[string]any{"goalId": "", "goalTitle": ""},
				},
			},
		},
	})
	_, proposals, err := tools.Execute(ctx, "propose_actions", raw)
	if err != nil || len(proposals) != 1 {
		t.Fatalf("create without goals failed: proposals=%+v err=%v", proposals, err)
	}
	d := proposals[0].CreateDraft
	if d == nil || d.Category != "routine" || d.CognitiveLoad != "medium" || d.Flexibility != "flexible" || d.Presentation != nil {
		t.Fatalf("unexpected normalized draft: %+v", d)
	}
	wantStart := time.Date(day.Year(), day.Month(), day.Day(), 16, 0, 0, 0, loc).UTC()
	if !d.StartAt.Equal(wantStart) {
		t.Fatalf("startAt=%v want %v", d.StartAt, wantStart)
	}

	// 3. Invalid enum yields actionable toolInputError that still unwraps to ErrValidation.
	badRaw, _ := json.Marshal(map[string]any{
		"actions": []any{
			map[string]any{
				"kind": "create_schedule",
				"create": map[string]any{
					"title":    "错误枚举测试",
					"category": "study",
					"startAt":  dayStr + "T18:00:00+08:00",
					"endAt":    dayStr + "T19:00:00+08:00",
				},
			},
		},
	})
	_, _, err = tools.Execute(ctx, "propose_actions", badRaw)
	if err == nil || !strings.Contains(err.Error(), "deep_work") {
		t.Fatalf("expected actionable enum hint, got %v", err)
	}
}
