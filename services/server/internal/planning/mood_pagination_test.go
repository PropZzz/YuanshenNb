package planning

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresMoodPaginationDoesNotSkipTimestampTiesOrLeakOtherUsers(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	owner, other := uuid.New(), uuid.New()
	for _, user := range []uuid.UUID{owner, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Mood','test')", user, user.String()+"@example.com"); err != nil {
			t.Fatal(err)
		}
	}
	at := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	if _, err := pool.Exec(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) SELECT $1,'Serene',$2::timestamptz FROM generate_series(1,501)", owner, at); err != nil {
		t.Fatal(err)
	}
	if _, err := pool.Exec(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) SELECT $1,'Focused',$2::timestamptz FROM generate_series(1,20)", other, at); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	seen := map[uuid.UUID]bool{}
	cursor := ""
	for pageIndex := 0; ; pageIndex++ {
		page, err := service.ListMoodEntriesPage(ctx, owner, at, at, 500, cursor)
		if err != nil {
			t.Fatal(err)
		}
		wantSize := 500
		if pageIndex == 1 {
			wantSize = 1
		}
		if pageIndex > 1 || len(page.Items) != wantSize {
			t.Fatalf("unexpected page %d: %+v", pageIndex, page)
		}
		for i, item := range page.Items {
			if seen[item.ID] || item.UserID != owner || !item.RecordedAt.Equal(at) {
				t.Fatalf("duplicate, foreign, or incorrectly bounded mood: %+v", item)
			}
			if i > 0 && page.Items[i-1].ID.String() <= item.ID.String() {
				t.Fatal("equal timestamps must use descending UUID order")
			}
			seen[item.ID] = true
		}
		if page.NextCursor == "" {
			break
		}
		if page.NextCursor == cursor {
			t.Fatal("pagination made no progress")
		}
		cursor = page.NextCursor
	}
	if len(seen) != 501 {
		t.Fatalf("full export lost moods: got %d", len(seen))
	}
	page, err := service.ListMoodEntriesPage(ctx, other, time.Time{}, time.Time{}, 500, "")
	if err != nil || len(page.Items) != 20 || page.NextCursor != "" {
		t.Fatalf("other user page incorrect: %+v %v", page, err)
	}
	if _, err = service.ListMoodEntriesPage(ctx, owner, time.Time{}, time.Time{}, 500, "not-a-cursor"); !errors.Is(err, ErrValidation) {
		t.Fatalf("invalid cursor must be rejected: %v", err)
	}
}
