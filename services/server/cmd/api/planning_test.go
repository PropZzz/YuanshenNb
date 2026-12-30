package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresPlanningHTTPCRUDIsolationAndAtomicBatch(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(method, path, token string, body any, status int) map[string]any {
		t.Helper()
		data, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		req := httptest.NewRequest(method, path, bytes.NewReader(data))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != status {
			t.Fatalf("%s %s expected %d, got %d: %s", method, path, status, res.Code, res.Body.String())
		}
		out := map[string]any{}
		if status != 204 {
			if err = json.Unmarshal(res.Body.Bytes(), &out); err != nil {
				t.Fatal(err)
			}
		}
		if status >= 400 && !strings.HasPrefix(res.Header().Get("Content-Type"), "application/problem+json") {
			t.Fatal("error lost RFC 9457 content type")
		}
		if status >= 400 {
			if out["status"] != float64(status) || out["type"] == "" || out["type"] == nil || out["title"] == "" || out["title"] == nil || out["code"] == "" || out["code"] == nil {
				t.Fatalf("incomplete RFC 9457 problem: %v", out)
			}
		}
		return out
	}
	id := "00000000-0000-0000-0000-000000000001"
	operations := [][2]string{{"GET", "/goals"}, {"POST", "/goals"}, {"PATCH", "/goals/" + id}, {"DELETE", "/goals/" + id}, {"GET", "/microtasks"}, {"POST", "/microtasks"}, {"POST", "/microtasks/batch"}, {"PATCH", "/microtasks/" + id}, {"DELETE", "/microtasks/" + id}, {"GET", "/mood/entries"}, {"POST", "/mood/entries"}, {"DELETE", "/mood/entries/" + id}}
	for _, op := range operations {
		call(op[0], "/api/v1"+op[1], "", nil, 401)
	}
	register := func(email string) string {
		return call("POST", "/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: email, DisplayName: "Planning", Password: "planning-password", Timezone: "UTC"}), 201)["accessToken"].(string)
	}
	owner, other := register("planning-owner@example.com"), register("planning-other@example.com")
	goal := call("POST", "/api/v1/goals", owner, map[string]any{"title": "  Research goal  ", "deadline": "2027-02-15", "steps": []any{map[string]any{"id": "step-1", "title": "Read paper", "completed": false}}}, 201)
	goalID := goal["id"].(string)
	if goal["title"] != "Research goal" || goal["priority"] != "P1" || goal["createdAt"] == nil {
		t.Fatalf("goal defaults/normalization missing: %v", goal)
	}
	if len(call("GET", "/api/v1/goals", other, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("goals leaked across users")
	}
	call("PATCH", "/api/v1/goals/"+goalID, other, map[string]any{"title": "stolen"}, 404)
	call("DELETE", "/api/v1/goals/"+goalID, other, nil, 404)
	patched := call("PATCH", "/api/v1/goals/"+goalID, owner, map[string]any{"deadline": nil, "steps": []any{}}, 200)
	if patched["deadline"] != nil || len(patched["steps"].([]any)) != 0 {
		t.Fatal("goal PATCH must clear deadline and replace steps")
	}
	foreign := call("POST", "/api/v1/goals", other, map[string]any{"title": "Other goal"}, 201)["id"].(string)
	call("POST", "/api/v1/microtasks", owner, map[string]any{"title": "bad link", "goalId": foreign}, 422)
	task := call("POST", "/api/v1/microtasks", owner, map[string]any{"title": "  Read  ", "goalId": goalID, "tags": []string{" work ", "work", "study", "   "}, "completed": true}, 201)
	taskID := task["id"].(string)
	if task["durationMinutes"] != float64(15) || task["completedAt"] == nil || len(task["tags"].([]any)) != 2 {
		t.Fatalf("microtask defaults/normalization missing: %v", task)
	}
	stale := map[string]any{"title": "stale draft", "expectedUpdatedAt": task["updatedAt"]}
	call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"title": "new title", "expectedUpdatedAt": task["updatedAt"]}, 200)
	call("PATCH", "/api/v1/microtasks/"+taskID, other, stale, 404)
	call("PATCH", "/api/v1/microtasks/"+taskID, owner, stale, 409)
	recompleted := call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"completed": true}, 200)
	if recompleted["title"] != "new title" {
		t.Fatal("stale edit replaced newer title")
	}
	if recompleted["completedAt"] != task["completedAt"] {
		t.Fatal("repeating completed=true must retain the first completion time")
	}
	call("PATCH", "/api/v1/microtasks/"+taskID, other, map[string]any{"completed": false}, 404)
	call("DELETE", "/api/v1/microtasks/"+taskID, other, nil, 404)
	call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"goalId": foreign}, 422)
	patchedTask := call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"completed": false, "goalId": nil, "archived": true}, 200)
	if patchedTask["completedAt"] != nil || patchedTask["goalId"] != nil {
		t.Fatal("task PATCH did not clear completion or goal")
	}
	if len(call("GET", "/api/v1/microtasks?includeArchived=false", owner, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("includeArchived=false included archived task")
	}
	if len(call("GET", "/api/v1/microtasks", owner, nil, 200)["items"].([]any)) != 1 {
		t.Fatal("default listing must include archived tasks")
	}
	if len(call("GET", "/api/v1/microtasks", other, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("microtasks leaked across users")
	}
	call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"completed": true}, 200)
	for attempt := 0; attempt < 2; attempt++ {
		restored := call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"completed": false, "archived": false}, 200)
		if restored["completed"] != false || restored["archived"] != false || restored["completedAt"] != nil {
			t.Fatal("restoring an archived task must clear completion and archive together")
		}
	}
	if len(call("GET", "/api/v1/microtasks?includeArchived=false", owner, nil, 200)["items"].([]any)) != 1 {
		t.Fatal("restored task missing from active list")
	}
	call("PATCH", "/api/v1/microtasks/"+taskID, owner, map[string]any{"goalId": goalID}, 200)
	call("DELETE", "/api/v1/goals/"+goalID, owner, nil, 204)
	afterDelete := call("GET", "/api/v1/microtasks", owner, nil, 200)["items"].([]any)[0].(map[string]any)
	if afterDelete["goalId"] != nil {
		t.Fatal("deleting goal must retain task and clear its goal")
	}
	call("POST", "/api/v1/microtasks/batch", owner, map[string]any{"items": []any{map[string]any{"title": "must rollback"}, map[string]any{"title": "bad goal", "goalId": foreign}}}, 422)
	if len(call("GET", "/api/v1/microtasks", owner, nil, 200)["items"].([]any)) != 1 {
		t.Fatal("batch failure left partial writes")
	}
	batch := call("POST", "/api/v1/microtasks/batch", owner, map[string]any{"items": []any{map[string]any{"title": "Imported", "completed": true, "archived": true}, map[string]any{"title": "Second"}}}, 201)
	if len(batch["items"].([]any)) != 2 {
		t.Fatal("batch must return each committed item")
	}
	for _, item := range batch["items"].([]any) {
		call("DELETE", "/api/v1/microtasks/"+item.(map[string]any)["id"].(string), owner, nil, 204)
	}
	call("DELETE", "/api/v1/microtasks/"+taskID, owner, nil, 204)
	overBatch := make([]map[string]any, 101)
	overSteps := make([]map[string]any, 101)
	for index := range overBatch {
		overBatch[index] = map[string]any{"title": "Valid item"}
		overSteps[index] = map[string]any{"id": strings.Repeat("s", index+1), "title": "Valid step", "completed": false}
	}
	for _, bad := range []struct {
		path string
		body any
	}{
		{"/goals", map[string]any{"title": "   "}}, {"/goals", map[string]any{"title": "valid", "deadline": "2026-02-30"}},
		{"/goals", map[string]any{"title": ""}}, {"/goals", map[string]any{"title": "valid", "priority": "P4"}},
		{"/goals", map[string]any{"title": "valid", "description": strings.Repeat("a", 4001)}}, {"/goals", map[string]any{"title": "valid", "steps": overSteps}},
		{"/goals", map[string]any{"title": "valid", "steps": []any{map[string]any{"id": "x", "title": " ", "completed": false}}}},
		{"/microtasks", map[string]any{"title": "x", "durationMinutes": 0}}, {"/microtasks", map[string]any{"title": "x", "tags": []string{strings.Repeat("a", 41)}}},
		{"/microtasks", map[string]any{"title": "   "}}, {"/microtasks", map[string]any{"title": "x", "cognitiveLoad": "extreme"}},
		{"/microtasks", map[string]any{"title": "x", "priority": "P4"}}, {"/microtasks/batch", map[string]any{"items": overBatch}},
		{"/microtasks/batch", map[string]any{"items": []any{}}}, {"/mood/entries", map[string]any{"emotion": "invalid"}},
		{"/mood/entries", map[string]any{"emotion": "Serene", "note": strings.Repeat("a", 1001)}},
		{"/mood/entries", map[string]any{"emotion": "Serene", "kind": "invalid"}},
	} {
		call("POST", "/api/v1"+bad.path, owner, bad.body, 422)
	}
	if len(call("GET", "/api/v1/microtasks", owner, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("rejected batch or invalid task must not persist any items")
	}
	call("GET", "/api/v1/mood/entries?from=2026-12-04T12:00:00Z&to=2026-12-03T12:00:00Z", owner, nil, 422)
	call("GET", "/api/v1/mood/entries?limit=501", owner, nil, 422)
	// V3 integrates mood check-ins & breathing into energy calibration while keeping dataFreshness strictly honest.
	before := call("GET", "/api/v1/energy/today", owner, nil, 200)
	var snapshotCount int
	if err := pool.QueryRow(context.Background(), "SELECT count(*) FROM energy_snapshots").Scan(&snapshotCount); err != nil {
		t.Fatal(err)
	}
	recorded := time.Now().UTC().Add(-time.Hour).Truncate(time.Second)
	mood := call("POST", "/api/v1/mood/entries", owner, map[string]any{"emotion": "Exhausted", "kind": "checkin", "note": "A short pause", "recordedAt": recorded.Format(time.RFC3339)}, 201)
	if mood["recordedAt"] != recorded.Format(time.RFC3339) || mood["createdAt"] == mood["recordedAt"] {
		t.Fatal("mood import must preserve recordedAt but assign createdAt on server")
	}
	var afterCount int
	if err := pool.QueryRow(context.Background(), "SELECT count(*) FROM energy_snapshots").Scan(&afterCount); err != nil {
		t.Fatal(err)
	}
	if afterCount <= snapshotCount {
		t.Fatal("mood write should persist a recalibrated energy snapshot")
	}
	after := call("GET", "/api/v1/energy/today", owner, nil, 200)
	if before["dataFreshness"] != after["dataFreshness"] {
		t.Fatalf("mood entry must never fake wearable dataFreshness: before=%v after=%v", before["dataFreshness"], after["dataFreshness"])
	}
	driversAfter, _ := after["drivers"].(map[string]any)
	moodAdj, ok := driversAfter["moodAdjustmentScore"].(float64)
	if !ok || moodAdj >= 0 {
		t.Fatalf("expected negative moodAdjustmentScore after Exhausted check-in, got %+v", driversAfter)
	}
	moodID := mood["id"].(string)
	if len(call("GET", "/api/v1/mood/entries", other, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("mood leaked across users")
	}
	call("DELETE", "/api/v1/mood/entries/"+moodID, other, nil, 404)
	list := call("GET", "/api/v1/mood/entries?from="+recorded.Add(-time.Minute).Format(time.RFC3339)+"&to="+recorded.Add(time.Minute).Format(time.RFC3339), owner, nil, 200)
	if len(list["items"].([]any)) != 1 {
		t.Fatal("mood range did not return imported record")
	}
	call("DELETE", "/api/v1/mood/entries/"+moodID, owner, nil, 204)
	if len(call("GET", "/api/v1/mood/entries", owner, nil, 200)["items"].([]any)) != 0 {
		t.Fatal("mood delete failed")
	}
}
