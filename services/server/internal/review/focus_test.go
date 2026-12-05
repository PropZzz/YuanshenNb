package review

import (
	"context"
	"math"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/testutil"
)

func addFocus(t *testing.T, pool *pgxpool.Pool, user uuid.UUID, goal *uuid.UUID, start string, seconds int) {
	t.Helper()
	at, err := time.Parse(time.RFC3339, start)
	if err != nil {
		t.Fatal(err)
	}
	_, err = pool.Exec(context.Background(), `INSERT INTO focus_sessions(user_id,goal_id,title,mode,started_at,ended_at,duration_seconds,request_fingerprint) VALUES($1,$2,'Recorded focus','flow',$3,$4,$5,'fixture')`, user, goal, at, at.Add(time.Duration(seconds)*time.Second), seconds)
	if err != nil {
		t.Fatal(err)
	}
}

func TestPostgresFocusSummaryStartDateDSTFullHistoryStreakAndIsolation(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := reviewUser(t, pool, "America/New_York")
	other := reviewUser(t, pool, "America/New_York")
	var goal uuid.UUID
	if err := pool.QueryRow(ctx, "INSERT INTO goals(user_id,title) VALUES($1,'Goal') RETURNING id", user).Scan(&goal); err != nil {
		t.Fatal(err)
	}
	// The selected period starts after a complete focus day; streak must look
	// beyond from. Nov 1 has two 01:30 times and lasts 25 hours.
	addFocus(t, pool, user, nil, "2026-10-30T23:00:00-04:00", 60)
	addFocus(t, pool, user, nil, "2026-10-31T23:59:30-04:00", 120)
	addFocus(t, pool, user, &goal, "2026-11-01T01:30:00-04:00", 61)
	addFocus(t, pool, user, &goal, "2026-11-01T01:30:00-05:00", 59)
	addFocus(t, pool, user, &goal, "2026-11-02T23:59:30-05:00", 120)
	addFocus(t, pool, user, nil, "2026-11-03T00:00:00-05:00", 600)
	addFocus(t, pool, other, nil, "2026-11-01T12:00:00-05:00", 3600)
	addSchedule(t, pool, user, "deep_work", "planned", utc(2026, 11, 1, 12, 0), utc(2026, 11, 1, 13, 0))
	out, err := NewService(pool).Summary(ctx, user, "2026-11-01", "2026-11-02")
	if err != nil {
		t.Fatal(err)
	}
	f := out.Focus
	if f.TotalFocusMinutes != 4 || f.SessionCount != 3 || f.StreakDays != 4 || len(f.Daily) != 2 || f.Daily[0].LocalDay != "2026-11-01" || f.Daily[0].SessionCount != 2 || f.Daily[0].FocusMinutes != 2 || f.Daily[1].LocalDay != "2026-11-02" || f.MinutesByGoalID[goal.String()] != 4 || len(f.MinutesByGoalID) != 1 || f.AccuracyRatio == nil || math.Abs(*f.AccuracyRatio-4.0/60) > 1e-10 {
		t.Fatalf("period/DST/fractional minutes/streak wrong: %+v", f)
	}
	// A segment crossing midnight stays wholly on its local startedAt date.
	one, err := NewService(pool).Summary(ctx, user, "2026-11-02", "2026-11-02")
	if err != nil {
		t.Fatal(err)
	}
	if one.Focus.TotalFocusMinutes != 2 || one.Focus.SessionCount != 1 || one.Focus.StreakDays != 4 || one.Focus.AccuracyRatio != nil {
		t.Fatalf("midnight attribution wrong: %+v", one.Focus)
	}
	empty, err := NewService(pool).Summary(ctx, user, "2026-11-04", "2026-11-04")
	if err != nil {
		t.Fatal(err)
	}
	if empty.Focus.StreakDays != 0 || empty.Focus.TotalFocusMinutes != 0 || empty.Focus.SessionCount != 0 || empty.Focus.AccuracyRatio != nil || empty.Focus.Daily == nil || len(empty.Focus.Daily) != 0 || empty.Focus.MinutesByGoalID == nil || len(empty.Focus.MinutesByGoalID) != 0 {
		t.Fatalf("empty focus must be honest: %+v", empty.Focus)
	}
}

func TestPostgresFocusSummarySpringForwardStreak(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := reviewUser(t, pool, "America/New_York")
	addFocus(t, pool, user, nil, "2026-03-07T23:59:30-05:00", 60)
	addFocus(t, pool, user, nil, "2026-03-08T03:00:00-04:00", 1)
	addFocus(t, pool, user, nil, "2026-03-09T00:01:00-04:00", 60)
	out, err := NewService(pool).Summary(ctx, user, "2026-03-09", "2026-03-09")
	if err != nil {
		t.Fatal(err)
	}
	if out.Focus.StreakDays != 3 || out.Focus.TotalFocusMinutes != 1 {
		t.Fatalf("streak used fixed 24h dates: %+v", out.Focus)
	}
	// Sub-minute measured segments retain their exact contribution.
	out, err = NewService(pool).Summary(ctx, user, "2026-03-08", "2026-03-08")
	if err != nil {
		t.Fatal(err)
	}
	if out.Focus.TotalFocusMinutes != 1.0/60 || out.Focus.Daily[0].FocusMinutes != 1.0/60 {
		t.Fatal("seconds were rounded away")
	}
}
