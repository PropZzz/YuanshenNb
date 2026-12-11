package focus

import (
	"context"
	"errors"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/testutil"
)

func focusUser(t *testing.T, pool *pgxpool.Pool) uuid.UUID {
	t.Helper()
	id := uuid.New()
	if _, err := pool.Exec(context.Background(), "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Focus','hash')", id, id.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	return id
}

func TestFocusPreferencesDefaultsAndLeadValidation(t *testing.T) {
	user := uuid.New()
	defaults := DefaultPreferences(user)
	if !defaults.AutoStartScheduledFocus || defaults.FocusLeadNoticeMinutes != 5 {
		t.Fatalf("unexpected scheduled focus defaults: %+v", defaults)
	}
	for _, minutes := range []int{0, 31} {
		in := defaults.UpdateUserPreferencesRequest
		in.FocusLeadNoticeMinutes = minutes
		if _, _, err := NewService(nil).UpdatePreferences(context.Background(), user, in); !errors.Is(err, ErrValidation) {
			t.Fatalf("lead %d must be rejected before DB access: %v", minutes, err)
		}
	}
}
func measuredFocus() api.RecordFocusSessionRequest {
	start := time.Date(2026, 12, 5, 12, 0, 0, 123456789, time.UTC)
	return api.RecordFocusSessionRequest{Title: "Measured focus", Mode: "flow", StartedAt: start, EndedAt: start.Add(90 * time.Second), DurationSeconds: 60}
}

func TestPostgresFocusConcurrentRetryAndConflictingPayloads(t *testing.T) {
	pool := testutil.Postgres(t)
	user := focusUser(t, pool)
	s := NewService(pool)
	ctx := context.Background()
	in := measuredFocus()
	type result struct {
		item    api.FocusSessionDTO
		created bool
		err     error
	}
	run := func(key string, conflict bool) []result {
		ready := make(chan struct{})
		results := make(chan result, 16)
		var wg sync.WaitGroup
		for i := 0; i < 16; i++ {
			wg.Add(1)
			go func(i int) {
				defer wg.Done()
				<-ready
				body := in
				if conflict && i%2 == 1 {
					body.Title = "Other payload"
				}
				item, created, err := s.Record(ctx, user, body, key)
				results <- result{item, created, err}
			}(i)
		}
		close(ready)
		wg.Wait()
		close(results)
		out := []result{}
		for r := range results {
			out = append(out, r)
		}
		return out
	}
	created := 0
	var id uuid.UUID
	for _, r := range run("same-payload", false) {
		if r.err != nil {
			t.Fatal(r.err)
		}
		if r.created {
			created++
		}
		if id == uuid.Nil {
			id = r.item.ID
		}
		if r.item.ID != id {
			t.Fatal("concurrent retry returned a different record")
		}
	}
	if created != 1 {
		t.Fatalf("want exactly one creation, got %d", created)
	}
	created, conflicts, successful := 0, 0, 0
	for _, r := range run("conflicting-payload", true) {
		if errors.Is(r.err, ErrIdempotency) {
			conflicts++
			continue
		}
		if r.err != nil {
			t.Fatal(r.err)
		}
		successful++
		if r.created {
			created++
		}
	}
	if created != 1 || conflicts != 8 || successful != 8 {
		t.Fatalf("concurrent conflicts: created=%d conflicts=%d successful=%d", created, conflicts, successful)
	}
	var count int
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM focus_sessions WHERE user_id=$1", user).Scan(&count); err != nil || count != 2 {
		t.Fatalf("race created duplicate rows: %d %v", count, err)
	}
}

func TestPostgresFocusRetryAfterLinkedObjectsDeletedAndUnicodeKey(t *testing.T) {
	pool := testutil.Postgres(t)
	user := focusUser(t, pool)
	s := NewService(pool)
	ctx := context.Background()
	in := measuredFocus()
	var goal, schedule uuid.UUID
	if err := pool.QueryRow(ctx, "INSERT INTO goals(user_id,title) VALUES($1,'Linked goal') RETURNING id", user).Scan(&goal); err != nil {
		t.Fatal(err)
	}
	if err := pool.QueryRow(ctx, "INSERT INTO schedule_items(user_id,title,start_at,end_at) VALUES($1,'Linked schedule',$2,$3) RETURNING id", user, in.StartedAt, in.EndedAt).Scan(&schedule); err != nil {
		t.Fatal(err)
	}
	in.GoalID, in.ScheduleItemID = &goal, &schedule
	first, created, err := s.Record(ctx, user, in, "deleted-links")
	if err != nil || !created {
		t.Fatalf("record: %v %v", created, err)
	}
	if _, err = pool.Exec(ctx, "DELETE FROM goals WHERE id=$1 AND user_id=$2", goal, user); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, "DELETE FROM schedule_items WHERE id=$1 AND user_id=$2", schedule, user); err != nil {
		t.Fatal(err)
	}
	again, created, err := s.Record(ctx, user, in, "deleted-links")
	if err != nil || created || again.ID != first.ID || again.GoalID != nil || again.ScheduleItemID != nil {
		t.Fatalf("deleted links invalidated retry: %+v %v %v", again, created, err)
	}
	in.Title = "Changed payload"
	if _, _, err = s.Record(ctx, user, in, "deleted-links"); !errors.Is(err, ErrIdempotency) {
		t.Fatalf("changed deleted link retry should conflict: %v", err)
	}
	in = measuredFocus()
	if _, _, err = s.Record(ctx, user, in, strings.Repeat("界", 200)); err != nil {
		t.Fatalf("documented maxLength counts Unicode characters, not bytes: %v", err)
	}
}

func TestFocusValidationBeforeDatabase(t *testing.T) {
	for _, mutate := range []func(*api.RecordFocusSessionRequest){
		func(p *api.RecordFocusSessionRequest) { p.DurationSeconds = 91 }, func(p *api.RecordFocusSessionRequest) { p.DurationSeconds = 0 }, func(p *api.RecordFocusSessionRequest) { p.DurationSeconds = 86401 },
		func(p *api.RecordFocusSessionRequest) {
			p.EndedAt = p.StartedAt.Add(999999999 * time.Nanosecond)
			p.DurationSeconds = 1
		}, func(p *api.RecordFocusSessionRequest) { p.StartedAt = time.Time{} },
		func(p *api.RecordFocusSessionRequest) { p.Mode = "rest" }, func(p *api.RecordFocusSessionRequest) { p.Title = " \n\t " },
	} {
		in := measuredFocus()
		mutate(&in)
		if _, _, err := NewService(nil).Record(context.Background(), uuid.New(), in, ""); !errors.Is(err, ErrValidation) {
			t.Fatalf("want validation before querying: %v", err)
		}
	}
}

func TestPostgresFocusListLimitsOrderAndPreferenceConcurrency(t *testing.T) {
	pool := testutil.Postgres(t)
	user := focusUser(t, pool)
	other := focusUser(t, pool)
	ctx := context.Background()
	s := NewService(pool)
	base := measuredFocus().StartedAt.Truncate(time.Second)
	if _, err := pool.Exec(ctx, `INSERT INTO focus_sessions(user_id,title,mode,started_at,ended_at,duration_seconds,request_fingerprint)
		SELECT $1,'Focus '||n,'flow',$2::timestamptz+n*interval '1 minute',$2::timestamptz+(n+1)*interval '1 minute',60,'fixture' FROM generate_series(1,105) AS n`, user, base); err != nil {
		t.Fatal(err)
	}
	items, err := s.List(ctx, user, time.Time{}, time.Time{}, 0)
	if err != nil || len(items) != 100 {
		t.Fatalf("default limit: %d %v", len(items), err)
	}
	if items[0].Title != "Focus 105" || items[99].Title != "Focus 6" {
		t.Fatal("newest startedAt ordering failed")
	}
	items, err = s.List(ctx, user, time.Time{}, time.Time{}, 500)
	if err != nil || len(items) != 105 {
		t.Fatalf("maximum limit: %d %v", len(items), err)
	}
	items, err = s.List(ctx, other, time.Time{}, time.Time{}, 500)
	if err != nil || len(items) != 0 {
		t.Fatalf("cross-user list %d %v", len(items), err)
	}
	prefs := api.UpdateUserPreferencesRequest{AutoStartScheduledFocus: true, FocusLeadNoticeMinutes: 30, DefaultFocusMinutes: 90, ShortBreakMinutes: 30, LongBreakMinutes: 60, LongBreakInterval: 8, AutoStartNextFocus: true, QuietDuringFocus: true, BrowserNotificationsEnabled: true}
	type result struct {
		out     api.UserPreferencesDTO
		changed bool
		err     error
	}
	results := make(chan result, 12)
	start := make(chan struct{})
	var wg sync.WaitGroup
	for i := 0; i < 12; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			out, changed, err := s.UpdatePreferences(ctx, user, prefs)
			results <- result{out, changed, err}
		}()
	}
	close(start)
	wg.Wait()
	close(results)
	changed := 0
	for got := range results {
		if got.err != nil || got.out.UpdateUserPreferencesRequest != prefs || got.out.UserID != user || got.out.UpdatedAt == nil {
			t.Fatalf("concurrent UPSERT failed: %+v", got)
		}
		if got.changed {
			changed++
		}
	}
	if changed != 1 {
		t.Fatalf("unchanged preference saves must not produce mutations: %d", changed)
	}
	var count int
	if err = pool.QueryRow(ctx, "SELECT count(*) FROM user_preferences WHERE user_id=$1", user).Scan(&count); err != nil || count != 1 {
		t.Fatalf("preferences UPSERT duplicated: %d %v", count, err)
	}
	first, err := s.Preferences(ctx, user)
	if err != nil {
		t.Fatal(err)
	}
	prefs.AutoStartScheduledFocus = false
	prefs.FocusLeadNoticeMinutes = 1
	prefs.DefaultFocusMinutes = 15
	prefs.ShortBreakMinutes = 1
	prefs.LongBreakMinutes = 5
	prefs.LongBreakInterval = 2
	prefs.AutoStartNextFocus = false
	prefs.QuietDuringFocus = false
	prefs.BrowserNotificationsEnabled = false
	saved, wasChanged, err := s.UpdatePreferences(ctx, user, prefs)
	if err != nil || !wasChanged || saved.UpdateUserPreferencesRequest != prefs || !saved.UpdatedAt.After(*first.UpdatedAt) {
		t.Fatalf("preference replacement/updated_at trigger: %+v %v %v", saved, wasChanged, err)
	}
	if _, err = pool.Exec(ctx, "DELETE FROM users WHERE id=$1", user); err != nil {
		t.Fatal(err)
	}
	if err = pool.QueryRow(ctx, "SELECT (SELECT count(*) FROM focus_sessions WHERE user_id=$1)+(SELECT count(*) FROM user_preferences WHERE user_id=$1)", user).Scan(&count); err != nil || count != 0 {
		t.Fatalf("user deletion did not cascade: %d %v", count, err)
	}
}

func TestPostgresScheduledFocusDefaultsAndDatabaseConstraint(t *testing.T) {
	pool := testutil.Postgres(t)
	user := focusUser(t, pool)
	ctx := context.Background()
	if _, err := pool.Exec(ctx, "INSERT INTO user_preferences(user_id) VALUES($1)", user); err != nil {
		t.Fatal(err)
	}
	got, err := NewService(pool).Preferences(ctx, user)
	if err != nil || !got.AutoStartScheduledFocus || got.FocusLeadNoticeMinutes != 5 {
		t.Fatalf("stored defaults: %+v %v", got, err)
	}
	for _, minutes := range []int{0, 31} {
		if _, err = pool.Exec(ctx, "UPDATE user_preferences SET focus_lead_notice_minutes=$2 WHERE user_id=$1", user, minutes); err == nil {
			t.Fatalf("database accepted invalid lead %d", minutes)
		}
	}
}
