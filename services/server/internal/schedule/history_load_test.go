package schedule

import (
	"context"
	"os"
	"sort"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
)

func TestRescueHistoryLoad(t *testing.T) {
	if os.Getenv("RUN_HISTORY_LOAD") != "1" {
		t.Skip("opt-in isolated history load test")
	}
	db := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := db.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,'load@example.com','Test','hash')", user); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(ctx, `INSERT INTO rescue_snapshots(user_id,local_day,baseline_version,option_hash,strategy,trigger_reason,before_items,after_items,applied_at)
 SELECT $1,date '2020-01-01'+(i/100),'v','h','minimize_changes','wearable_fatigue','[]','[]',timestamptz '2020-01-01 UTC'+(i/100)*interval '1 day' FROM generate_series(0,99999) i`, user); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(ctx, "ANALYZE rescue_snapshots"); err != nil {
		t.Fatal(err)
	}
	rows, err := db.Query(ctx, "EXPLAIN (ANALYZE,BUFFERS) "+periodHistorySQL, user, nil, nil, 51, "2020-01-01", "2020-01-07")
	if err != nil {
		t.Fatal(err)
	}
	for rows.Next() {
		var line string
		if err := rows.Scan(&line); err != nil {
			t.Fatal(err)
		}
		t.Log(line)
	}
	if rows.Err() != nil {
		t.Fatal(rows.Err())
	}
	rows.Close()
	svc := NewRescueService(db, nil, nil, nil)
	for _, end := range []string{"2020-01-01", "2020-01-07", "2020-01-31"} {
		day := "2020-01-01"
		var times []time.Duration
		for range 15 {
			start := time.Now()
			page, err := svc.HistoryRange(ctx, user, 50, "", day, end)
			times = append(times, time.Since(start))
			if err != nil || len(page.Snapshots) != 50 {
				t.Fatal(err, len(page.Snapshots))
			}
		}
		sort.Slice(times, func(i, j int) bool { return times[i] < times[j] })
		t.Log(end, "median", times[7], "max", times[14])
	}
	first, err := svc.HistoryRange(ctx, user, 50, "", "2020-01-01", "2020-01-01")
	if err != nil || first.NextCursor == nil {
		t.Fatal(err)
	}
	for range 8 {
		t.Run("concurrent", func(t *testing.T) {
			t.Parallel()
			page, err := svc.HistoryRange(ctx, user, 50, *first.NextCursor, "2020-01-01", "2020-01-01")
			if err != nil || page.NextCursor != nil || len(page.Snapshots) != 50 {
				t.Fatal("invalid second page", err)
			}
			prev := first.Snapshots[49].ID.String()
			for _, row := range page.Snapshots {
				if row.ID.String() >= prev {
					t.Fatal("overlap or unstable ordering")
				}
				prev = row.ID.String()
			}
		})
	}
}
