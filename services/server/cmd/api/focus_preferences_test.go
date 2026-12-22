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

func TestPostgresFocusPreferencesHTTP(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(method, path, token, key string, body any, status int) map[string]any {
		t.Helper()
		raw, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		req := httptest.NewRequest(method, "/api/v1"+path, bytes.NewReader(raw))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		if key != "" {
			req.Header.Set("Idempotency-Key", key)
		}
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != status {
			t.Fatalf("%s %s: want %d got %d: %s", method, path, status, res.Code, res.Body.String())
		}
		out := map[string]any{}
		if err = json.Unmarshal(res.Body.Bytes(), &out); err != nil {
			t.Fatal(err)
		}
		if status >= 400 && (!strings.HasPrefix(res.Header().Get("Content-Type"), "application/problem+json") || out["status"] != float64(status) || out["code"] == nil) {
			t.Fatalf("invalid problem: %v", out)
		}
		return out
	}
	for _, op := range [][2]string{{"GET", "/focus/sessions"}, {"POST", "/focus/sessions"}, {"GET", "/auth/preferences"}, {"PUT", "/auth/preferences"}} {
		call(op[0], op[1], "", "", nil, 401)
	}
	register := func(email string) map[string]any {
		return call("POST", "/auth/register", "", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: email, DisplayName: "Focus", Password: "focus-preferences-pass", Timezone: "America/New_York"}), 201)
	}
	owner, other := register("focus-owner@example.com"), register("focus-other@example.com")
	token, foreignToken := owner["accessToken"].(string), other["accessToken"].(string)
	user := owner["user"].(map[string]any)["id"]
	defaults := call("GET", "/auth/preferences", token, "", nil, 200)
	if defaults["autoStartScheduledFocus"] != true || defaults["focusLeadNoticeMinutes"] != float64(5) || defaults["userId"] != user || defaults["defaultFocusMinutes"] != float64(25) || defaults["shortBreakMinutes"] != float64(5) || defaults["longBreakMinutes"] != float64(15) || defaults["longBreakInterval"] != float64(4) || defaults["autoStartNextFocus"] != false || defaults["quietDuringFocus"] != false || defaults["browserNotificationsEnabled"] != false || defaults["updatedAt"] != nil {
		t.Fatalf("unsafe defaults %v", defaults)
	}
	var n int
	if err := pool.QueryRow(context.Background(), "SELECT count(*) FROM user_preferences").Scan(&n); err != nil || n != 0 {
		t.Fatalf("GET should not create preferences %d %v", n, err)
	}
	prefs := map[string]any{"autoStartScheduledFocus": true, "focusLeadNoticeMinutes": 1, "defaultFocusMinutes": 45, "shortBreakMinutes": 7, "longBreakMinutes": 20, "longBreakInterval": 5, "autoStartNextFocus": true, "quietDuringFocus": true, "browserNotificationsEnabled": true}
	saved := call("PUT", "/auth/preferences", token, "", prefs, 200)
	if saved["updatedAt"] == nil || saved["defaultFocusMinutes"] != float64(45) {
		t.Fatalf("preferences not saved %v", saved)
	}
	if call("GET", "/auth/preferences", foreignToken, "", nil, 200)["defaultFocusMinutes"] != float64(25) {
		t.Fatal("preferences leaked")
	}
	prefs["focusLeadNoticeMinutes"] = 30
	prefs["autoStartScheduledFocus"] = false
	leadSaved := call("PUT", "/auth/preferences", token, "", prefs, 200)
	if leadSaved["focusLeadNoticeMinutes"] != float64(30) || leadSaved["autoStartScheduledFocus"] != false {
		t.Fatal("new fields did not persist")
	}
	if again := call("PUT", "/auth/preferences", token, "", prefs, 200); again["updatedAt"] != leadSaved["updatedAt"] {
		t.Fatal("unchanged update is not idempotent")
	}
	prefs["defaultFocusMinutes"] = 60
	call("PUT", "/auth/preferences", token, "", prefs, 200)
	if call("GET", "/auth/preferences", token, "", nil, 200)["defaultFocusMinutes"] != float64(60) {
		t.Fatal("upsert did not replace")
	}
	for _, field := range []struct {
		name  string
		value int
	}{{"focusLeadNoticeMinutes", 0}, {"focusLeadNoticeMinutes", 31}, {"defaultFocusMinutes", 14}, {"shortBreakMinutes", 31}, {"longBreakMinutes", 4}, {"longBreakInterval", 9}} {
		invalid := map[string]any{}
		for k, v := range prefs {
			invalid[k] = v
		}
		invalid[field.name] = field.value
		call("PUT", "/auth/preferences", token, "", invalid, 422)
	}
	call("PUT", "/auth/preferences", token, "", map[string]any{}, 422)
	if len(call("GET", "/focus/sessions", token, "", nil, 200)["items"].([]any)) != 0 {
		t.Fatal("new account has focus data")
	}
	goal := call("POST", "/goals", token, "", map[string]any{"title": "Owned goal"}, 201)["id"]
	foreignGoal := call("POST", "/goals", foreignToken, "", map[string]any{"title": "Foreign goal"}, 201)["id"]
	start := time.Date(2026, 11, 1, 4, 30, 0, 0, time.UTC)
	schedule := call("POST", "/schedule/items", token, "", map[string]any{"title": "Owned schedule", "category": "deep_work", "cognitiveLoad": "high", "flexibility": "flexible", "startAt": start.Format(time.RFC3339), "endAt": start.Add(time.Hour).Format(time.RFC3339)}, 201)["item"].(map[string]any)["id"]
	foreignSchedule := call("POST", "/schedule/items", foreignToken, "", map[string]any{"title": "Foreign schedule", "category": "deep_work", "cognitiveLoad": "high", "flexibility": "flexible", "startAt": start.Format(time.RFC3339), "endAt": start.Add(time.Hour).Format(time.RFC3339)}, 201)["item"].(map[string]any)["id"]
	body := map[string]any{"title": "  Measured focus  ", "mode": "flow", "startedAt": start.Format(time.RFC3339), "endedAt": start.Add(90 * time.Second).Format(time.RFC3339), "durationSeconds": 61, "completedTask": true, "goalId": goal, "scheduleItemId": schedule}
	first := call("POST", "/focus/sessions", token, "segment-1", body, 201)
	if first["durationSeconds"] != float64(61) || first["title"] != "Measured focus" || first["userId"] != user || first["idempotencyKey"] != nil {
		t.Fatalf("bad focus DTO %v", first)
	}
	if again := call("POST", "/focus/sessions", token, "segment-1", body, 201); again["id"] != first["id"] || again["createdAt"] != first["createdAt"] {
		t.Fatal("retry created duplicate")
	}
	body["durationSeconds"] = 62
	call("POST", "/focus/sessions", token, "segment-1", body, 409)
	body["durationSeconds"] = 61
	for _, link := range []struct {
		name  string
		value any
	}{{"goalId", foreignGoal}, {"scheduleItemId", foreignSchedule}} {
		valid := body[link.name]
		body[link.name] = link.value
		call("POST", "/focus/sessions", token, "", body, 422)
		body[link.name] = valid
	}
	for _, invalid := range []struct {
		name  string
		value any
	}{{"title", "  "}, {"mode", "rest"}, {"durationSeconds", 0}, {"durationSeconds", 91}, {"durationSeconds", 86401}, {"endedAt", start.Format(time.RFC3339)}} {
		valid := body[invalid.name]
		body[invalid.name] = invalid.value
		call("POST", "/focus/sessions", token, "", body, 422)
		body[invalid.name] = valid
	}
	if len(call("GET", "/focus/sessions", foreignToken, "", nil, 200)["items"].([]any)) != 0 {
		t.Fatal("focus leaked")
	}
	for _, suffix := range []string{"?limit=501", "?from=bad", "?from=2026-11-02T00:00:00Z&to=2026-11-01T00:00:00Z", "?from=2026-11-01T00:00:00Z&to=2026-11-01T00:00:00Z"} {
		call("GET", "/focus/sessions"+suffix, token, "", nil, 422)
	}
	items := call("GET", "/focus/sessions?from=2026-11-01T04:30:00Z&to=2026-11-01T04:30:01Z", token, "", nil, 200)["items"].([]any)
	if len(items) != 1 {
		t.Fatal("startedAt inclusive/exclusive filter failed")
	}
	if len(call("GET", "/focus/sessions?to=2026-11-01T04:30:00Z", token, "", nil, 200)["items"].([]any)) != 0 {
		t.Fatal("to must be exclusive")
	}
	// Same key is private to each account.
	body["goalId"], body["scheduleItemId"] = nil, nil
	call("POST", "/focus/sessions", foreignToken, "segment-1", body, 201)
	if err := pool.QueryRow(context.Background(), "SELECT count(*) FROM focus_sessions WHERE user_id=$1", user).Scan(&n); err != nil || n != 1 {
		t.Fatalf("duplicate/rejected write persisted %d %v", n, err)
	}
}
