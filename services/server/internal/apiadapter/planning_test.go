package apiadapter

import (
	"context"
	"encoding/json"
	"errors"
	"reflect"
	"testing"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/planning"
	"github.com/shixu-app/server/internal/testutil"
)

type planningPublication struct {
	recipients []uuid.UUID
	envelope   api.WsEnvelope
}

type planningPublisher struct {
	events []planningPublication
	check  func(api.WsPlanningUpdatedPayload)
}

func (p *planningPublisher) Publish(recipients []uuid.UUID, value any) {
	envelope := value.(api.WsEnvelope)
	p.events = append(p.events, planningPublication{append([]uuid.UUID(nil), recipients...), envelope})
	if p.check != nil {
		var payload api.WsPlanningUpdatedPayload
		if err := json.Unmarshal(envelope.Payload, &payload); err != nil {
			panic(err)
		}
		p.check(payload)
	}
}

func TestPostgresPlanningAdapterPublishesOnceAfterCommittedSuccess(t *testing.T) {
	pool := testutil.Postgres(t)
	user := uuid.New()
	ctx := auth.WithUser(context.Background(), user)
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Planning adapter','test')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	pub := &planningPublisher{}
	pub.check = func(payload api.WsPlanningUpdatedPayload) {
		t.Helper()
		table := map[api.PlanningUpdateScope]string{api.PlanningScopeGoals: "goals", api.PlanningScopeMicrotasks: "microtasks", api.PlanningScopeMood: "mood_entries"}[payload.Scope]
		for _, id := range payload.ItemIDs {
			var count int
			if err := pool.QueryRow(ctx, "SELECT count(*) FROM "+table+" WHERE id=$1 AND user_id=$2", id, user).Scan(&count); err != nil {
				t.Fatal(err)
			}
			want := 1
			if payload.Action == api.PlanningActionDeleted {
				want = 0
			}
			if count != want {
				t.Fatalf("published before commit: %s %s has %d rows, want %d", payload.Action, id, count, want)
			}
			if payload.Action == api.PlanningActionUpdated {
				var changed bool
				if payload.Scope == api.PlanningScopeGoals {
					if err := pool.QueryRow(ctx, "SELECT title='Updated goal' FROM goals WHERE id=$1", id).Scan(&changed); err != nil {
						t.Fatal(err)
					}
				} else if err := pool.QueryRow(ctx, "SELECT completed FROM microtasks WHERE id=$1", id).Scan(&changed); err != nil {
					t.Fatal(err)
				}
				if !changed {
					t.Fatal("updated state must be committed before publication")
				}
			}
		}
	}
	adapter := NewPlanning(planning.NewService(pool), pub)
	expect := func(scope api.PlanningUpdateScope, action api.PlanningUpdateAction, ids ...uuid.UUID) {
		t.Helper()
		if len(pub.events) != 1 {
			t.Fatalf("want exactly one publication per successful write, got %d", len(pub.events))
		}
		got := pub.events[0]
		if !reflect.DeepEqual(got.recipients, []uuid.UUID{user}) {
			t.Fatalf("recipients must be only authenticated user: %v", got.recipients)
		}
		if got.envelope.Type != api.WsPlanningUpdated || got.envelope.Version != 1 || got.envelope.EventID == uuid.Nil || got.envelope.OccurredAt.IsZero() {
			t.Fatalf("invalid event envelope: %+v", got.envelope)
		}
		var payload api.WsPlanningUpdatedPayload
		if err := json.Unmarshal(got.envelope.Payload, &payload); err != nil {
			t.Fatal(err)
		}
		if payload.UserID != user || payload.Scope != scope || payload.Action != action || !reflect.DeepEqual(payload.ItemIDs, ids) {
			t.Fatalf("wrong event payload: %+v; want %s/%s %v", payload, scope, action, ids)
		}
		pub.events = nil
	}
	req := &api.CreateGoalInput{IdempotencyKey: "lost-response", Body: api.CreateGoalRequest{Title: "Goal"}}
	goal, err := adapter.CreateGoal(ctx, req)
	if err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeGoals, api.PlanningActionCreated, goal.Body.ID)
	retry, err := adapter.CreateGoal(ctx, req)
	if err != nil || retry.Body.ID != goal.Body.ID || len(pub.events) != 0 {
		t.Fatal("replay must not create or publish twice", err)
	}
	title := "Updated goal"
	if _, err := adapter.UpdateGoal(ctx, &api.UpdateGoalInput{ID: goal.Body.ID, Body: api.UpdateGoalRequest{Title: &title}}); err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeGoals, api.PlanningActionUpdated, goal.Body.ID)
	task, err := adapter.CreateMicrotask(ctx, &api.CreateMicrotaskInput{Body: api.CreateMicrotaskRequest{Title: "Task", GoalID: &goal.Body.ID, DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}})
	if err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMicrotasks, api.PlanningActionCreated, task.Body.ID)
	completed := true
	if _, err := adapter.UpdateMicrotask(ctx, &api.UpdateMicrotaskInput{ID: task.Body.ID, Body: api.UpdateMicrotaskRequest{Completed: &completed}}); err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMicrotasks, api.PlanningActionUpdated, task.Body.ID)
	batch, err := adapter.CreateMicrotasksBatch(ctx, &api.CreateMicrotasksBatchInput{Body: api.CreateMicrotasksBatchRequest{Items: []api.CreateMicrotaskRequest{{Title: "Batch one", DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}, {Title: "Batch two", DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}}}})
	if err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMicrotasks, api.PlanningActionBatchCreated, batch.Body.Items[0].ID, batch.Body.Items[1].ID)
	mood, err := adapter.CreateMoodEntry(ctx, &api.CreateMoodEntryInput{Body: api.CreateMoodEntryRequest{Emotion: "Serene"}})
	if err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMood, api.PlanningActionCreated, mood.Body.ID)
	if _, err := adapter.DeleteGoal(ctx, &api.PlanningIDInput{ID: goal.Body.ID}); err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeGoals, api.PlanningActionDeleted, goal.Body.ID)
	if _, err := adapter.DeleteMicrotask(ctx, &api.PlanningIDInput{ID: task.Body.ID}); err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMicrotasks, api.PlanningActionDeleted, task.Body.ID)
	if _, err := adapter.DeleteMoodEntry(ctx, &api.PlanningIDInput{ID: mood.Body.ID}); err != nil {
		t.Fatal(err)
	}
	expect(api.PlanningScopeMood, api.PlanningActionDeleted, mood.Body.ID)
}

func TestPostgresPlanningAdapterReadsAndFailedWritesNeverPublish(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := uuid.New(), uuid.New()
	ctx := auth.WithUser(context.Background(), user)
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Planning adapter','test')", id, id.String()+"@example.com"); err != nil {
			t.Fatal(err)
		}
	}
	service := planning.NewService(pool)
	foreign, err := service.CreateGoal(ctx, other, api.CreateGoalRequest{Title: "Other user's goal"})
	if err != nil {
		t.Fatal(err)
	}
	pub := &planningPublisher{}
	adapter := NewPlanning(service, pub)
	if _, err := adapter.ListGoals(ctx, &struct{}{}); err != nil {
		t.Fatal(err)
	}
	if _, err := adapter.ListMicrotasks(ctx, &api.ListMicrotasksInput{IncludeArchived: true}); err != nil {
		t.Fatal(err)
	}
	if _, err := adapter.ListMoodEntries(ctx, &api.ListMoodEntriesInput{Limit: 100}); err != nil {
		t.Fatal(err)
	}
	if len(pub.events) != 0 {
		t.Fatal("read emitted an event")
	}
	missing := uuid.New()
	title := "Cannot update another user"
	for _, operation := range []struct {
		name   string
		status int
		call   func() error
	}{
		{"create goal", 422, func() error {
			_, err := adapter.CreateGoal(ctx, &api.CreateGoalInput{Body: api.CreateGoalRequest{Title: " "}})
			return err
		}},
		{"update goal", 404, func() error {
			_, err := adapter.UpdateGoal(ctx, &api.UpdateGoalInput{ID: foreign.ID, Body: api.UpdateGoalRequest{Title: &title}})
			return err
		}},
		{"delete goal", 404, func() error { _, err := adapter.DeleteGoal(ctx, &api.PlanningIDInput{ID: foreign.ID}); return err }},
		{"create microtask", 422, func() error {
			_, err := adapter.CreateMicrotask(ctx, &api.CreateMicrotaskInput{Body: api.CreateMicrotaskRequest{Title: "Bad goal", GoalID: &foreign.ID, DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}})
			return err
		}},
		{"batch rollback", 422, func() error {
			_, err := adapter.CreateMicrotasksBatch(ctx, &api.CreateMicrotasksBatchInput{Body: api.CreateMicrotasksBatchRequest{Items: []api.CreateMicrotaskRequest{{Title: "Must roll back", DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}, {Title: "Bad goal", GoalID: &foreign.ID, DurationMinutes: 15, Priority: "P1", CognitiveLoad: api.LoadMedium}}}})
			return err
		}},
		{"update microtask", 404, func() error {
			_, err := adapter.UpdateMicrotask(ctx, &api.UpdateMicrotaskInput{ID: missing})
			return err
		}},
		{"delete microtask", 404, func() error { _, err := adapter.DeleteMicrotask(ctx, &api.PlanningIDInput{ID: missing}); return err }},
		{"create mood", 422, func() error {
			_, err := adapter.CreateMoodEntry(ctx, &api.CreateMoodEntryInput{Body: api.CreateMoodEntryRequest{Emotion: "invalid"}})
			return err
		}},
		{"delete mood", 404, func() error { _, err := adapter.DeleteMoodEntry(ctx, &api.PlanningIDInput{ID: missing}); return err }},
	} {
		t.Run(operation.name, func(t *testing.T) {
			err := operation.call()
			var problem *api.ProblemDetail
			if !errors.As(err, &problem) || problem.Status != operation.status {
				t.Fatalf("want HTTP %d problem, got %v", operation.status, err)
			}
			if len(pub.events) != 0 {
				t.Fatalf("failed write published %d events", len(pub.events))
			}
		})
	}
	items, err := service.ListMicrotasks(ctx, user, true)
	if err != nil || len(items) != 0 {
		t.Fatalf("failed batch must roll back all items: %+v, %v", items, err)
	}
	// A database error after validation also must not publish a success event.
	pool.Close()
	if _, err := adapter.CreateGoal(ctx, &api.CreateGoalInput{Body: api.CreateGoalRequest{Title: "Database unavailable"}}); err == nil || len(pub.events) != 0 {
		t.Fatalf("database failure emitted or succeeded: %v, events=%d", err, len(pub.events))
	}
}
