package planning

import (
	"context"
	"errors"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresPlanningMigrationConstraintsAndDown(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Planning','test')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	for _, sql := range []string{
		"INSERT INTO goals(user_id,title,steps) VALUES($1,'x','[{\"id\":\"same\",\"title\":\"First\",\"completed\":false},{\"id\":\"same\",\"title\":\"Second\",\"completed\":true}]')",
		"INSERT INTO goals(user_id,title,steps) VALUES($1,'x','{}')",
		"INSERT INTO goals(user_id,title,steps) VALUES($1,'x','[{\"id\":\"x\",\"title\":\"ok\"}]')",
		"INSERT INTO goals(user_id,title) VALUES($1,'   ')",
		"INSERT INTO microtasks(user_id,title,duration_minutes) VALUES($1,'x',0)",
		"INSERT INTO microtasks(user_id,title,tags) VALUES($1,'x',ARRAY['duplicate','duplicate'])",
		"INSERT INTO microtasks(user_id,title,tags) VALUES($1,'x',ARRAY[' untrimmed '])",
		"INSERT INTO microtasks(user_id,title,completed) VALUES($1,'x',true)",
		"INSERT INTO mood_entries(user_id,emotion,note) VALUES($1,'Serene',repeat('x',1001))",
	} {
		if _, err := pool.Exec(ctx, sql, user); err == nil {
			t.Fatalf("migration did not reject invalid data: %s", sql)
		}
	}
	migration, err := os.ReadFile("../../migrations/0004_personal_planning_and_mood.sql")
	if err != nil {
		t.Fatal(err)
	}
	parts := strings.Split(string(migration), "-- +goose Down")
	if len(parts) != 2 {
		t.Fatal("migration needs exactly one Down section")
	}
	focusMigration, err := os.ReadFile("../../migrations/0005_focus_sessions_and_preferences.sql")
	if err != nil {
		t.Fatal(err)
	}
	focusParts := strings.Split(string(focusMigration), "-- +goose Down")
	if len(focusParts) != 2 {
		t.Fatal("focus migration needs exactly one Down section")
	}
	// Undo dependent migrations in reverse order, matching a real goose Down.
	if _, err = pool.Exec(ctx, focusParts[1]); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, parts[1]); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"goals", "microtasks", "mood_entries"} {
		var relation *string
		if err = pool.QueryRow(ctx, "SELECT to_regclass($1)::text", name).Scan(&relation); err != nil {
			t.Fatal(err)
		}
		if relation != nil {
			t.Fatalf("Down retained table %s", name)
		}
	}
	if _, err = pool.Exec(ctx, parts[0]); err != nil {
		t.Fatal(err)
	}
	if _, err = pool.Exec(ctx, focusParts[0]); err != nil {
		t.Fatal(err)
	}
}

func TestPostgresMoodOrderingBoundsAndLimit(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Mood','test')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	start := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	if _, err := pool.Exec(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) SELECT $1,'Serene',$2::timestamptz + n*interval '1 minute' FROM generate_series(0,500) n", user, start); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	for _, query := range []struct {
		from, to    time.Time
		limit, want int
	}{{time.Time{}, time.Time{}, 0, 100}, {time.Time{}, time.Time{}, 500, 500}, {start, start.Add(2 * time.Minute), 100, 3}} {
		items, err := service.ListMoodEntries(ctx, user, query.from, query.to, query.limit)
		if err != nil {
			t.Fatal(err)
		}
		if len(items) != query.want {
			t.Fatalf("expected %d moods got %d", query.want, len(items))
		}
		for i := 1; i < len(items); i++ {
			if items[i-1].RecordedAt.Before(items[i].RecordedAt) {
				t.Fatal("mood records must be newest first")
			}
		}
	}
}

func TestPostgresDeleteMoodEntryReturnsRecordedAt(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Mood delete','test','America/Los_Angeles')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	recordedAt := time.Date(2026, 11, 3, 7, 15, 0, 0, time.UTC)
	var id uuid.UUID
	if err := pool.QueryRow(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) VALUES($1,'Serene',$2) RETURNING id", user, recordedAt).Scan(&id); err != nil {
		t.Fatal(err)
	}

	got, err := NewService(pool).DeleteMoodEntry(ctx, user, id)
	if err != nil {
		t.Fatal(err)
	}
	if !got.Equal(recordedAt) {
		t.Fatalf("deleted mood timestamp = %s, want %s", got, recordedAt)
	}
	if _, err := NewService(pool).DeleteMoodEntry(ctx, user, id); !errors.Is(err, ErrNotFound) {
		t.Fatalf("deleting missing mood error = %v, want ErrNotFound", err)
	}
}

func TestConcurrentGoalEdits(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,'goal@example.com','Planning','test')", user); err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool)
	g, err := svc.CreateGoal(ctx, user, api.CreateGoalRequest{Title: "base", Priority: "P1"})
	if err != nil {
		t.Fatal(err)
	}
	results := make(chan error, 2)
	for _, name := range []string{"first", "second"} {
		go func(title string) {
			_, e := svc.UpdateGoal(ctx, user, g.ID, api.UpdateGoalRequest{Title: &title, ExpectedUpdatedAt: &g.UpdatedAt})
			results <- e
		}(name)
	}
	a, b := <-results, <-results
	if !(a == nil && b == ErrGoalChanged || b == nil && a == ErrGoalChanged) {
		t.Fatal(a, b)
	}
	rows, err := svc.ListGoals(ctx, user)
	if err != nil || len(rows) != 1 || rows[0].Title == "base" {
		t.Fatal(err, rows)
	}
	title := "legacy"
	if _, err := svc.UpdateGoal(ctx, user, g.ID, api.UpdateGoalRequest{Title: &title}); err != nil {
		t.Fatal(err)
	}
}

func TestGoalCreateReplay(t *testing.T) {
	db := testutil.Postgres(t)
	ctx := context.Background()
	svc := NewService(db)
	a, b := uuid.New(), uuid.New()
	for _, id := range []uuid.UUID{a, b} {
		if _, e := db.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Test','test')", id, id.String()+"@example.com"); e != nil {
			t.Fatal(e)
		}
	}
	type result struct {
		goal    api.GoalDTO
		created bool
		err     error
	}
	results := make(chan result, 8)
	body := api.CreateGoalRequest{Title: "reading"}
	for range 8 {
		go func() {
			g, created, err := svc.CreateGoalOnce(ctx, a, body, "retry")
			results <- result{g, created, err}
		}()
	}
	var id uuid.UUID
	n := 0
	for range 8 {
		r := <-results
		if r.err != nil || r.goal.UserID != a || id != uuid.Nil && r.goal.ID != id {
			t.Fatal(r)
		}
		id = r.goal.ID
		if r.created {
			n++
		}
	}
	if n != 1 {
		t.Fatal(n)
	}
	if other, newRow, err := svc.CreateGoalOnce(ctx, b, body, "retry"); err != nil || !newRow || other.ID == id || other.UserID != b {
		t.Fatal(other, err)
	}
	if _, _, err := svc.CreateGoalOnce(ctx, a, api.CreateGoalRequest{Title: "changed"}, "retry"); err != ErrCreateConflict {
		t.Fatal(err)
	}
	if err := svc.DeleteGoal(ctx, a, id); err != nil {
		t.Fatal(err)
	}
	if _, _, err := svc.CreateGoalOnce(ctx, a, body, "retry"); err != ErrCreateConflict {
		t.Fatal(err)
	}
	if rows, err := svc.ListGoals(ctx, a); err != nil || len(rows) != 0 {
		t.Fatal(rows, err)
	}
}

func TestConcurrentMicrotaskEdits(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,'goal@example.com','Planning','test')", user); err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool)
	g, err := svc.CreateMicrotask(ctx, user, api.CreateMicrotaskRequest{Title: "base", Priority: "P1", DurationMinutes: 15, CognitiveLoad: "medium"})
	if err != nil {
		t.Fatal(err)
	}
	results := make(chan error, 2)
	for _, name := range []string{"first", "second"} {
		go func(title string) {
			_, e := svc.UpdateMicrotask(ctx, user, g.ID, api.UpdateMicrotaskRequest{Title: &title, ExpectedUpdatedAt: &g.UpdatedAt})
			results <- e
		}(name)
	}
	a, b := <-results, <-results
	if !(a == nil && b == ErrMicrotaskChanged || b == nil && a == ErrMicrotaskChanged) {
		t.Fatal(a, b)
	}
	rows, err := svc.ListMicrotasks(ctx, user, true)
	if err != nil || len(rows) != 1 || rows[0].Title == "base" {
		t.Fatal(err, rows)
	}
	title := "legacy"
	if _, err := svc.UpdateMicrotask(ctx, user, g.ID, api.UpdateMicrotaskRequest{Title: &title}); err != nil {
		t.Fatal(err)
	}
}
