package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/gorilla/websocket"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresPlanningWebSocketCommittedEventsAndPrivateRecipients(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	server := httptest.NewServer(NewRouter(cfg, newRuntimeDeps(cfg, pool)))
	defer server.Close()
	call := func(method, path, token string, body any, status int, key ...string) map[string]any {
		t.Helper()
		raw, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		req, err := http.NewRequest(method, server.URL+"/api/v1"+path, bytes.NewReader(raw))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Content-Type", "application/json")
		if len(key) > 0 {
			req.Header.Set("Idempotency-Key", key[0])
		}
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res, err := server.Client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		out := map[string]any{}
		if res.StatusCode != http.StatusNoContent {
			if err := json.NewDecoder(res.Body).Decode(&out); err != nil {
				t.Fatal(err)
			}
		}
		if res.StatusCode != status {
			t.Fatalf("%s %s: want %d, got %d: %v", method, path, status, res.StatusCode, out)
		}
		return out
	}
	register := func(email string) map[string]any {
		return call(http.MethodPost, "/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: email, DisplayName: "Planning sockets", Password: "planning-sockets-password", Timezone: "UTC"}), http.StatusCreated)
	}
	owner, teammate := register("planning-sockets-owner@example.com"), register("planning-sockets-teammate@example.com")
	ownerToken, teammateToken := owner["accessToken"].(string), teammate["accessToken"].(string)
	ownerID := uuid.MustParse(owner["user"].(map[string]any)["id"].(string))
	workspace := call(http.MethodPost, "/workspaces", ownerToken, api.CreateWorkspaceRequest{Name: "Planning privacy"}, http.StatusCreated)
	call(http.MethodPost, "/workspaces/join", teammateToken, api.JoinWorkspaceRequest{InviteCode: workspace["inviteCode"].(string)}, http.StatusOK)
	foreignGoal := call(http.MethodPost, "/goals", teammateToken, map[string]any{"title": "Private teammate goal"}, http.StatusCreated)["id"].(string)

	type observation struct {
		event   api.WsEnvelope
		payload api.WsPlanningUpdatedPayload
		err     error
	}
	connect := func(token string) <-chan observation {
		t.Helper()
		ticket := call(http.MethodPost, "/auth/ws-ticket", token, map[string]any{}, http.StatusOK)["ticket"].(string)
		url := "ws" + strings.TrimPrefix(server.URL, "http") + "/api/v1/ws?ticket=" + ticket
		conn, response, err := websocket.DefaultDialer.Dial(url, http.Header{"Origin": []string{"http://localhost:5173"}})
		if err != nil {
			if response != nil {
				response.Body.Close()
			}
			t.Fatal(err)
		}
		t.Cleanup(func() { conn.Close() })
		ready := make(chan struct{}, 1)
		conn.SetPongHandler(func(string) error {
			select {
			case ready <- struct{}{}:
			default:
			}
			return nil
		})
		events := make(chan observation, 64)
		go func() {
			for {
				var observed observation
				if err := conn.ReadJSON(&observed.event); err != nil {
					return
				}
				if observed.event.Type == api.WsPlanningUpdated {
					observed.err = json.Unmarshal(observed.event.Payload, &observed.payload)
					// Query from an independent connection immediately on receipt, before
					// the test waits for the HTTP response, to verify commit ordering.
					ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
					table := map[api.PlanningUpdateScope]string{api.PlanningScopeGoals: "goals", api.PlanningScopeMicrotasks: "microtasks", api.PlanningScopeMood: "mood_entries", api.PlanningScopeFocus: "focus_sessions", api.PlanningScopePreferences: "user_preferences"}[observed.payload.Scope]
					if table == "" {
						observed.err = fmt.Errorf("unknown planning scope %q", observed.payload.Scope)
					}
					for _, id := range observed.payload.ItemIDs {
						if observed.err != nil {
							break
						}
						var count int
						column := "id"
						if observed.payload.Scope == api.PlanningScopePreferences {
							column = "user_id"
						}
						observed.err = pool.QueryRow(ctx, "SELECT count(*) FROM "+table+" WHERE "+column+"=$1 AND user_id=$2", id, observed.payload.UserID).Scan(&count)
						want := 1
						if observed.payload.Action == api.PlanningActionDeleted {
							want = 0
						}
						if observed.err == nil && count != want {
							observed.err = fmt.Errorf("event preceded committed %s: id %s count %d, want %d", observed.payload.Action, id, count, want)
						}
						if observed.err == nil && observed.payload.Action == api.PlanningActionUpdated {
							var changed bool
							if observed.payload.Scope == api.PlanningScopeGoals {
								observed.err = pool.QueryRow(ctx, "SELECT title='Updated goal' FROM goals WHERE id=$1", id).Scan(&changed)
							} else if observed.payload.Scope == api.PlanningScopePreferences {
								observed.err = pool.QueryRow(ctx, "SELECT default_focus_minutes=45 FROM user_preferences WHERE user_id=$1", id).Scan(&changed)
							} else {
								observed.err = pool.QueryRow(ctx, "SELECT completed FROM microtasks WHERE id=$1", id).Scan(&changed)
							}
							if observed.err == nil && !changed {
								observed.err = fmt.Errorf("updated state was not committed when event arrived")
							}
						}
					}
					cancel()
				}
				events <- observed
			}
		}()
		if err := conn.WriteControl(websocket.PingMessage, []byte("ready"), time.Now().Add(time.Second)); err != nil {
			t.Fatal(err)
		}
		select {
		case <-ready:
		case <-time.After(2 * time.Second):
			t.Fatal("socket did not acknowledge readiness")
		}
		return events
	}
	ownerOne, ownerTwo, teammateEvents := connect(ownerToken), connect(ownerToken), connect(teammateToken)
	assertQuiet := func(events <-chan observation, label string) {
		t.Helper()
		select {
		case event := <-events:
			t.Fatalf("%s received unexpected event: %+v", label, event)
		case <-time.After(40 * time.Millisecond):
		}
	}
	expect := func(scope api.PlanningUpdateScope, action api.PlanningUpdateAction, ids ...string) {
		t.Helper()
		wantIDs := make([]uuid.UUID, len(ids))
		for i, id := range ids {
			wantIDs[i] = uuid.MustParse(id)
		}
		for _, events := range []<-chan observation{ownerOne, ownerTwo} {
			select {
			case got := <-events:
				if got.err != nil {
					t.Fatal(got.err)
				}
				if got.event.Type != api.WsPlanningUpdated || got.event.Version != 1 || got.event.EventID == uuid.Nil || got.event.OccurredAt.IsZero() {
					t.Fatalf("invalid planning envelope: %+v", got.event)
				}
				if got.payload.UserID != ownerID || got.payload.Scope != scope || got.payload.Action != action || !reflect.DeepEqual(got.payload.ItemIDs, wantIDs) {
					t.Fatalf("wrong planning payload: %+v; want %s/%s %v", got.payload, scope, action, wantIDs)
				}
				var fields map[string]any
				if err := json.Unmarshal(got.event.Payload, &fields); err != nil || len(fields) != 4 {
					t.Fatalf("planning event leaked content: %s", got.event.Payload)
				}
			case <-time.After(2 * time.Second):
				t.Fatalf("missing %s/%s event", scope, action)
			}
			assertQuiet(events, "owner (duplicate or unrelated event)")
		}
		assertQuiet(teammateEvents, "workspace teammate")
	}
	goal := call(http.MethodPost, "/goals", ownerToken, map[string]any{"title": "Socket goal"}, http.StatusCreated)["id"].(string)
	expect(api.PlanningScopeGoals, api.PlanningActionCreated, goal)
	call(http.MethodPatch, "/goals/"+goal, ownerToken, map[string]any{"title": "Updated goal"}, http.StatusOK)
	expect(api.PlanningScopeGoals, api.PlanningActionUpdated, goal)
	task := call(http.MethodPost, "/microtasks", ownerToken, map[string]any{"title": "Socket task", "goalId": goal}, http.StatusCreated)["id"].(string)
	expect(api.PlanningScopeMicrotasks, api.PlanningActionCreated, task)
	call(http.MethodPatch, "/microtasks/"+task, ownerToken, map[string]any{"completed": true}, http.StatusOK)
	expect(api.PlanningScopeMicrotasks, api.PlanningActionUpdated, task)
	batch := call(http.MethodPost, "/microtasks/batch", ownerToken, map[string]any{"items": []any{map[string]any{"title": "First batch task"}, map[string]any{"title": "Second batch task"}}}, http.StatusCreated)["items"].([]any)
	expect(api.PlanningScopeMicrotasks, api.PlanningActionBatchCreated, batch[0].(map[string]any)["id"].(string), batch[1].(map[string]any)["id"].(string))
	mood := call(http.MethodPost, "/mood/entries", ownerToken, map[string]any{"emotion": "Serene", "note": "Private journal"}, http.StatusCreated)["id"].(string)
	expect(api.PlanningScopeMood, api.PlanningActionCreated, mood)
	focusStart := time.Now().UTC().Add(-time.Minute)
	focusBody := api.RecordFocusSessionRequest{Title: "Socket focus", Mode: "countdown", StartedAt: focusStart, EndedAt: focusStart.Add(time.Minute), DurationSeconds: 60}
	focusID := call(http.MethodPost, "/focus/sessions", ownerToken, focusBody, http.StatusCreated, "socket-segment")["id"].(string)
	expect(api.PlanningScopeFocus, api.PlanningActionCreated, focusID)
	call(http.MethodPost, "/focus/sessions", ownerToken, focusBody, http.StatusCreated, "socket-segment")
	assertQuiet(ownerOne, "idempotent focus retry")
	assertQuiet(ownerTwo, "idempotent focus retry on second socket")
	focusBody.Title = "Different payload"
	call(http.MethodPost, "/focus/sessions", ownerToken, focusBody, http.StatusConflict, "socket-segment")
	assertQuiet(ownerOne, "conflicting focus retry")
	assertQuiet(ownerTwo, "conflicting focus retry on second socket")
	prefBody := api.UpdateUserPreferencesRequest{AutoStartScheduledFocus: true, FocusLeadNoticeMinutes: 5, DefaultFocusMinutes: 45, ShortBreakMinutes: 5, LongBreakMinutes: 15, LongBreakInterval: 4, QuietDuringFocus: true}
	call(http.MethodPut, "/auth/preferences", ownerToken, prefBody, http.StatusOK)
	expect(api.PlanningScopePreferences, api.PlanningActionUpdated, ownerID.String())
	call(http.MethodPut, "/auth/preferences", ownerToken, prefBody, http.StatusOK)
	assertQuiet(ownerOne, "unchanged preferences")
	assertQuiet(ownerTwo, "unchanged preferences on second socket")
	for _, operation := range []struct {
		method, path string
		body         any
		status       int
	}{
		{http.MethodGet, "/goals", nil, 200},
		{http.MethodGet, "/microtasks", nil, 200},
		{http.MethodGet, "/mood/entries", nil, 200},
		{http.MethodGet, "/focus/sessions", nil, 200},
		{http.MethodGet, "/auth/preferences", nil, 200},
		{http.MethodPost, "/focus/sessions", map[string]any{"title": "invalid"}, 422},
		{http.MethodPut, "/auth/preferences", map[string]any{}, 422},
		{http.MethodPost, "/goals", map[string]any{"title": "   "}, 422},
		{http.MethodPatch, "/goals/" + foreignGoal, map[string]any{"title": "Steal"}, 404},
		{http.MethodDelete, "/goals/" + foreignGoal, nil, 404},
		{http.MethodPost, "/microtasks", map[string]any{"title": "Foreign link", "goalId": foreignGoal}, 422},
		{http.MethodPatch, "/microtasks/" + task, map[string]any{"goalId": foreignGoal}, 422},
		{http.MethodDelete, "/microtasks/" + uuid.NewString(), nil, 404},
		{http.MethodPost, "/microtasks/batch", map[string]any{"items": []any{map[string]any{"title": "Must roll back"}, map[string]any{"title": "Forbidden", "goalId": foreignGoal}}}, 422},
		{http.MethodPost, "/mood/entries", map[string]any{"emotion": "invalid"}, 422},
		{http.MethodDelete, "/mood/entries/" + uuid.NewString(), nil, 404},
	} {
		call(operation.method, operation.path, ownerToken, operation.body, operation.status)
		assertQuiet(ownerOne, "read or failed write")
		assertQuiet(ownerTwo, "read or failed write on second connection")
	}
	var rolledBack int
	if err := pool.QueryRow(context.Background(), "SELECT count(*) FROM microtasks WHERE user_id=$1 AND title='Must roll back'", ownerID).Scan(&rolledBack); err != nil || rolledBack != 0 {
		t.Fatalf("failed batch persisted rows: count=%d err=%v", rolledBack, err)
	}
	// These deferred triggers allow valid SQL writes and reject only when the
	// transaction commits. A DTO returned alongside a commit error is not success.
	if _, err := pool.Exec(context.Background(), `
		CREATE FUNCTION reject_planning_commit() RETURNS trigger LANGUAGE plpgsql AS $body$
		BEGIN
			RAISE EXCEPTION 'test rejected planning commit' USING ERRCODE = '23514';
			RETURN NEW;
		END
		$body$;
		CREATE CONSTRAINT TRIGGER reject_goal_commit AFTER INSERT OR UPDATE OR DELETE ON goals
		DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_planning_commit();
		CREATE CONSTRAINT TRIGGER reject_task_commit AFTER INSERT OR UPDATE OR DELETE ON microtasks
		DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_planning_commit();
		CREATE CONSTRAINT TRIGGER reject_mood_commit AFTER INSERT OR UPDATE OR DELETE ON mood_entries
		DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_planning_commit();
		CREATE CONSTRAINT TRIGGER reject_focus_commit AFTER INSERT ON focus_sessions
		DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_planning_commit();
		CREATE CONSTRAINT TRIGGER reject_preferences_commit AFTER INSERT OR UPDATE ON user_preferences
		DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_planning_commit();
	`); err != nil {
		t.Fatal(err)
	}
	for _, operation := range []struct {
		method, path string
		body         any
	}{
		{http.MethodPost, "/goals", map[string]any{"title": "Rejected goal commit"}},
		{http.MethodPatch, "/goals/" + goal, map[string]any{"title": "Rejected goal update"}},
		{http.MethodDelete, "/goals/" + goal, nil},
		{http.MethodPost, "/microtasks", map[string]any{"title": "Rejected task commit"}},
		{http.MethodPost, "/microtasks/batch", map[string]any{"items": []any{map[string]any{"title": "Rejected batch one"}, map[string]any{"title": "Rejected batch two"}}}},
		{http.MethodPatch, "/microtasks/" + task, map[string]any{"completed": false}},
		{http.MethodDelete, "/microtasks/" + task, nil},
		{http.MethodPost, "/mood/entries", map[string]any{"emotion": "Anxious"}},
		{http.MethodDelete, "/mood/entries/" + mood, nil},
		{http.MethodPost, "/focus/sessions", focusBody},
		{http.MethodPut, "/auth/preferences", api.UpdateUserPreferencesRequest{AutoStartScheduledFocus: true, FocusLeadNoticeMinutes: 5, DefaultFocusMinutes: 60, ShortBreakMinutes: 5, LongBreakMinutes: 15, LongBreakInterval: 4}},
	} {
		call(operation.method, operation.path, ownerToken, operation.body, http.StatusInternalServerError)
		assertQuiet(ownerOne, "rejected transaction commit")
		assertQuiet(ownerTwo, "rejected transaction commit on second connection")
	}
	var goalCount, taskCount, moodCount int
	var unchangedGoal, unchangedTask bool
	if err := pool.QueryRow(context.Background(), `
		SELECT (SELECT count(*) FROM goals WHERE user_id=$1),
		       (SELECT count(*) FROM microtasks WHERE user_id=$1),
		       (SELECT count(*) FROM mood_entries WHERE user_id=$1),
		       (SELECT title='Updated goal' FROM goals WHERE id=$2),
		       (SELECT completed FROM microtasks WHERE id=$3)`, ownerID, goal, task).Scan(&goalCount, &taskCount, &moodCount, &unchangedGoal, &unchangedTask); err != nil {
		t.Fatal(err)
	}
	if goalCount != 1 || taskCount != 3 || moodCount != 1 || !unchangedGoal || !unchangedTask {
		t.Fatalf("commit rejection changed stored state: goals=%d tasks=%d mood=%d goalUnchanged=%v taskUnchanged=%v", goalCount, taskCount, moodCount, unchangedGoal, unchangedTask)
	}
	var focusCount, focusMinutes int
	if err := pool.QueryRow(context.Background(), "SELECT (SELECT count(*) FROM focus_sessions WHERE user_id=$1),(SELECT default_focus_minutes FROM user_preferences WHERE user_id=$1)", ownerID).Scan(&focusCount, &focusMinutes); err != nil || focusCount != 1 || focusMinutes != 45 {
		t.Fatalf("commit rejection persisted focus/preferences: %d %d %v", focusCount, focusMinutes, err)
	}
	if _, err := pool.Exec(context.Background(), `
		DROP TRIGGER reject_goal_commit ON goals;
		DROP TRIGGER reject_task_commit ON microtasks;
		DROP TRIGGER reject_mood_commit ON mood_entries;
		DROP TRIGGER reject_focus_commit ON focus_sessions;
		DROP TRIGGER reject_preferences_commit ON user_preferences;
	`); err != nil {
		t.Fatal(err)
	}
	call(http.MethodDelete, "/goals/"+goal, ownerToken, nil, http.StatusNoContent)
	expect(api.PlanningScopeGoals, api.PlanningActionDeleted, goal)
	var linkedGoal *uuid.UUID
	if err := pool.QueryRow(context.Background(), "SELECT goal_id FROM microtasks WHERE id=$1", task).Scan(&linkedGoal); err != nil || linkedGoal != nil {
		t.Fatalf("goal delete did not commit unlinking: %v %v", linkedGoal, err)
	}
	call(http.MethodDelete, "/microtasks/"+task, ownerToken, nil, http.StatusNoContent)
	expect(api.PlanningScopeMicrotasks, api.PlanningActionDeleted, task)
	call(http.MethodDelete, "/mood/entries/"+mood, ownerToken, nil, http.StatusNoContent)
	expect(api.PlanningScopeMood, api.PlanningActionDeleted, mood)
	assertQuiet(teammateEvents, "workspace teammate after all operations")
}
