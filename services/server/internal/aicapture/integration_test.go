package aicapture

import (
	"context"
	"encoding/json"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/schedule"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresCaptureConflictEnergyAndReadOnly(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	other := uuid.New()
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'test','unused','Asia/Shanghai')", id, id.String()+"@capture.test"); err != nil {
			t.Fatal(err)
		}
	}
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	create := toCreate(parsed.Drafts[0])
	calendar := schedule.NewService(pool)
	item, err := calendar.Create(ctx, user, create)
	if err != nil {
		t.Fatal(err)
	}
	if _, err = calendar.Create(ctx, other, create); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, "INSERT INTO energy_snapshots(user_id,local_day,computed_at,score,tier,data_freshness,hourly_curve,drivers) VALUES($1,'2026-12-07','2026-12-07T00:00:00Z',42,'strained','baseline_only',$2,'{}')", user, `[{"hourStartAt":"2026-12-07T01:00:00Z","score":42,"tier":"strained"}]`); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, "INSERT INTO energy_snapshots(user_id,local_day,computed_at,score,tier,data_freshness,hourly_curve,drivers) VALUES($1,'2026-12-07','2026-12-07T00:01:00Z',80,'peak','replay_demo',$2,'{}')", user, `[{"hourStartAt":"2026-12-07T01:00:00Z","score":80,"tier":"peak"}]`); err != nil {
		t.Fatal(err)
	}
	var before string
	if err = pool.QueryRow(ctx, "SELECT jsonb_agg(to_jsonb(s) ORDER BY id)::text FROM schedule_items s").Scan(&before); err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool, &fakeProvider{result: parsed}, time.Second, 12)
	out, err := svc.Parse(ctx, user, validInput())
	if err != nil {
		t.Fatal(err)
	}
	d := out.Drafts[0]
	if len(d.Conflicts) != 1 || d.Conflicts[0].ItemID != item.ID || !d.Conflicts[0].IsHardConflict || d.SuggestedAction != "trigger_rescue" || d.RescuePrefill == nil {
		t.Fatalf("invalid conflicts %+v", d)
	}
	if d.EnergyAdvice == nil || d.EnergyAdvice.PredictedScore != 80 || d.EnergyAdvice.DataFreshness != "replay_demo" {
		t.Fatalf("invalid latest hourly energy %+v", d.EnergyAdvice)
	}
	if d.StartAt.Location() != time.UTC || d.EndAt.Location() != time.UTC {
		t.Fatal("timestamps were not normalized to UTC")
	}
	short := parsed
	short.Drafts = append([]RawDraft{}, parsed.Drafts...)
	short.Drafts[0].EndAt = short.Drafts[0].StartAt.Add(10 * time.Minute)
	shortOut, shortErr := NewService(pool, &fakeProvider{result: short}, time.Second, 12).Parse(ctx, user, validInput())
	if shortErr != nil || shortOut.Drafts[0].SuggestedAction != "trigger_rescue" || shortOut.Drafts[0].RescuePrefill != nil || len(shortOut.Warnings) != 1 {
		t.Fatalf("invalid rescue constraints are unexplained %+v %v", shortOut, shortErr)
	}
	var after string
	if err = pool.QueryRow(ctx, "SELECT jsonb_agg(to_jsonb(s) ORDER BY id)::text FROM schedule_items s").Scan(&after); err != nil || before != after {
		t.Fatalf("capture mutated schedules %v", err)
	}
	raw, _ := json.Marshal(out)
	if !json.Valid(raw) {
		t.Fatal("invalid response")
	}
	parsed.Drafts[0].StartAt = parsed.Drafts[0].EndAt
	parsed.Drafts[0].EndAt = parsed.Drafts[0].StartAt.Add(time.Hour)
	out, err = NewService(pool, &fakeProvider{result: parsed}, time.Second, 12).Parse(ctx, user, validInput())
	if err != nil || len(out.Drafts[0].Conflicts) != 0 || out.Drafts[0].SuggestedAction != "create_direct" {
		t.Fatalf("half-open boundary overlaps %+v %v", out, err)
	}
}

func TestPostgresCaptureUsesStoredUserLocalDayAndOverlapPolicy(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'test','unused','Asia/Shanghai')", user, user.String()+"@capture.test"); err != nil {
		t.Fatal(err)
	}
	parsed, err := decodeModel([]byte(validModelJSON))
	if err != nil {
		t.Fatal(err)
	}
	draft := parsed.Drafts[0]
	draft.StartAt = time.Date(2026, 12, 6, 16, 30, 0, 0, time.UTC)
	draft.EndAt = draft.StartAt.Add(time.Hour)
	create := toCreate(draft)
	create.Category = "routine"
	create.Flexibility = "flexible"
	if _, err = schedule.NewService(pool).Create(ctx, user, create); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, "INSERT INTO energy_snapshots(user_id,local_day,computed_at,score,tier,data_freshness,hourly_curve) VALUES($1,'2026-12-07','2026-12-06T16:00:00Z',65,'steady','baseline_only',$2)", user, `[{"hourStartAt":"2026-12-06T16:00:00Z","score":65,"tier":"steady"}]`); err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct{ category, flexibility, action string }{{"routine", "flexible", "confirm_overlap"}, {"urgent", "flexible", "trigger_rescue"}, {"routine", "hard_locked", "trigger_rescue"}} {
		parsed.Drafts = []RawDraft{draft}
		parsed.Drafts[0].Category = api.ScheduleCategory(tc.category)
		parsed.Drafts[0].Flexibility = api.Flexibility(tc.flexibility)
		req := validInput()
		req.Timezone = "UTC"
		out, err := NewService(pool, &fakeProvider{result: parsed}, time.Second, 12).Parse(ctx, user, req)
		if err != nil {
			t.Fatal(err)
		}
		got := out.Drafts[0]
		if got.SuggestedAction != tc.action || got.EnergyAdvice == nil || got.EnergyAdvice.PredictedScore != 65 {
			t.Fatalf("wrong local-day/policy %+v", got)
		}
		if got.RescuePrefill != nil && got.RescuePrefill.Day != "2026-12-07" {
			t.Fatal("rescue day must match persisted user timezone")
		}
	}
}
