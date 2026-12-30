package schedule

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresScheduleCreateIdempotencyAcrossClients(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	service := NewService(pool)
	user, other := uuid.New(), uuid.New()
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", id, id.String()+"@schedule-idem.test"); err != nil {
			t.Fatal(err)
		}
	}
	start := time.Now().UTC().Truncate(time.Hour).Add(24 * time.Hour)
	request := api.CreateScheduleItemRequest{Title: "One proposal", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: start, EndAt: start.Add(time.Hour)}
	key := uuid.NewString()
	type result struct {
		item    api.ScheduleItemDTO
		created bool
		err     error
	}
	results := make(chan result, 12)
	var wg sync.WaitGroup
	for range 12 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			item, created, err := service.CreateWithKey(ctx, user, key, request)
			results <- result{item, created, err}
		}()
	}
	wg.Wait()
	close(results)
	var id uuid.UUID
	created := 0
	for result := range results {
		if result.err != nil {
			t.Fatal(result.err)
		}
		if id == uuid.Nil {
			id = result.item.ID
		}
		if id != result.item.ID {
			t.Fatal("duplicate resources created")
		}
		if result.created {
			created++
		}
	}
	if created != 1 {
		t.Fatalf("created count %d", created)
	}
	if _, newResource, err := service.CreateWithKey(ctx, other, key, request); err != nil || !newResource {
		t.Fatalf("user keys not isolated: %v", err)
	}
	request.Title = "Changed payload"
	if _, _, err := service.CreateWithKey(ctx, user, key, request); !errors.Is(err, ErrIdempotency) {
		t.Fatalf("conflicting key accepted: %v", err)
	}
	var count int
	if err := pool.QueryRow(ctx, "SELECT count(*) FROM schedule_items WHERE user_id=$1", user).Scan(&count); err != nil || count != 1 {
		t.Fatalf("write count %d %v", count, err)
	}
	request.Title = "One proposal"
	if err := service.Delete(ctx, user, id); err != nil {
		t.Fatal(err)
	}
	item, newResource, err := service.CreateWithKey(ctx, user, key, request)
	if err != nil || newResource || item.ID != id || item.Status != "cancelled" {
		t.Fatalf("replay recreated cancelled item: %+v %v", item, err)
	}
}

func TestPostgresScheduleProposalVersionIsCheckedAtomically(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	service := NewService(pool)
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", user, user.String()+"@schedule-version.test"); err != nil {
		t.Fatal(err)
	}
	start := time.Now().UTC().Truncate(time.Hour).Add(24 * time.Hour)
	item, err := service.Create(ctx, user, api.CreateScheduleItemRequest{Title: "Before", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: start, EndAt: start.Add(time.Hour)})
	if err != nil {
		t.Fatal(err)
	}
	expected := item.UpdatedAt
	results := make(chan error, 2)
	var wg sync.WaitGroup
	for _, title := range []string{"Client A", "Client B"} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_, err := service.UpdateIfUnmodified(ctx, user, item.ID, &expected, api.UpdateScheduleItemRequest{Title: &title})
			results <- err
		}()
	}
	wg.Wait()
	close(results)
	success, stale := 0, 0
	for err := range results {
		if err == nil {
			success++
		} else if errors.Is(err, ErrStale) {
			stale++
		} else {
			t.Fatal(err)
		}
	}
	if success != 1 || stale != 1 {
		t.Fatalf("concurrent versions success=%d stale=%d", success, stale)
	}
	if err = service.DeleteIfUnmodified(ctx, user, item.ID, &expected); !errors.Is(err, ErrStale) {
		t.Fatalf("stale cancellation accepted: %v", err)
	}
	current, err := service.Get(ctx, user, item.ID)
	if err != nil || current.Status != "planned" {
		t.Fatalf("stale mutation changed state: %v", err)
	}
	if err = service.DeleteIfUnmodified(ctx, user, item.ID, &current.UpdatedAt); err != nil {
		t.Fatal(err)
	}
	if _, err = service.UpdateIfUnmodified(ctx, uuid.New(), item.ID, &current.UpdatedAt, api.UpdateScheduleItemRequest{}); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-owner version access: %v", err)
	}
}

func TestPostgresOfflineEditAfterLostCreateReceipt(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := t.Context()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", user, user.String()+"@replay.test"); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	at := time.Now().UTC().Truncate(time.Minute)
	request := api.CreateScheduleItemRequest{Title: "original", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: at, EndAt: at.Add(time.Hour)}
	key := uuid.NewString()
	original, created, err := service.CreateWithKey(ctx, user, key, request)
	if err != nil || !created || !original.CreatedAt.Equal(original.UpdatedAt) {
		t.Fatalf("initial version mismatch: %v", err)
	}
	remote := "remote edit"
	changed, err := service.UpdateIfUnmodified(ctx, user, original.ID, &original.UpdatedAt, api.UpdateScheduleItemRequest{Title: &remote})
	if err != nil {
		t.Fatal(err)
	}
	replay, newRow, err := service.CreateWithKey(ctx, user, key, request)
	if err != nil || newRow || replay.ID != original.ID || !replay.CreatedAt.Equal(original.CreatedAt) || !replay.UpdatedAt.Equal(changed.UpdatedAt) {
		t.Fatalf("missing replay version: %v", err)
	}
	pending := "offline edit"
	if _, err = service.UpdateIfUnmodified(ctx, user, replay.ID, &replay.CreatedAt, api.UpdateScheduleItemRequest{Title: &pending}); !errors.Is(err, ErrStale) {
		t.Fatalf("expected stale version, got %v", err)
	}
	got, err := service.Get(ctx, user, replay.ID)
	if err != nil || got.Title != remote {
		t.Fatalf("remote edit overwritten: %v", err)
	}
}
