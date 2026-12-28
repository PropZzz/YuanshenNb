package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestConflictFreeScheduleHeaderAllowedByCORS(t *testing.T) {
	cfg := config.Load()
	cfg.CORSAllowedOrigins = []string{"https://workspace.example"}
	router := NewRouter(cfg, RouterDeps{})
	req := httptest.NewRequest("OPTIONS", "/api/v1/schedule/items", nil)
	req.Header.Set("Origin", "https://workspace.example")
	req.Header.Set("Access-Control-Request-Method", "POST")
	req.Header.Set("Access-Control-Request-Headers", "X-Require-Conflict-Free")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != 204 || !strings.Contains(res.Header().Get("Access-Control-Allow-Headers"), "X-Require-Conflict-Free") {
		t.Fatalf("strict batch header missing from CORS preflight: %d %+v", res.Code, res.Header())
	}
}

func TestPostgresConflictFreeScheduleHTTP(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(method, path, token string, body any, headers map[string]string) *httptest.ResponseRecorder {
		raw, _ := json.Marshal(body)
		req := httptest.NewRequest(method, "/api/v1"+path, bytes.NewReader(raw))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		for k, v := range headers {
			req.Header.Set(k, v)
		}
		out := httptest.NewRecorder()
		router.ServeHTTP(out, req)
		return out
	}
	expect := func(res *httptest.ResponseRecorder, status int) {
		t.Helper()
		if res.Code != status {
			t.Errorf("expected %d got %d: %s", status, res.Code, res.Body.String())
		}
	}
	register := func(email string) api.AuthTokensResponse {
		res := call("POST", "/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: email, DisplayName: "strict", Password: "strict-test-password", Timezone: "UTC"}), nil)
		expect(res, 201)
		var tokens api.AuthTokensResponse
		if err := json.Unmarshal(res.Body.Bytes(), &tokens); err != nil {
			t.Fatal(err)
		}
		return tokens
	}
	owner, other := register("strict@example.com"), register("other-strict@example.com")
	start := time.Date(2026, 12, 9, 9, 0, 0, 0, time.UTC)
	input := func(at time.Time) api.CreateScheduleItemRequest {
		return api.CreateScheduleItemRequest{Title: "flexible", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: at, EndAt: at.Add(time.Hour)}
	}
	decode := func(res *httptest.ResponseRecorder) api.ScheduleItemDTO {
		var out api.ScheduleMutationResponse
		if err := json.Unmarshal(res.Body.Bytes(), &out); err != nil {
			t.Fatal(err)
		}
		return out.Item
	}
	strict := map[string]string{"X-Require-Conflict-Free": "true"}
	t.Run("ImportRetryAfterLostResponse", func(t *testing.T) {
		headers := map[string]string{"Idempotency-Key": "import-row-1"}
		body := input(start.Add(72 * time.Hour))
		post := func(token string, status int) api.ScheduleItemDTO {
			t.Helper()
			res := call("POST", "/schedule/items", token, body, headers)
			if res.Code != status {
				t.Fatalf("expected %d, got %d: %s", status, res.Code, res.Body)
			}
			return decode(res)
		}
		// A proxy loses the first successful response after commit.
		original := post(owner.AccessToken, 201)
		independent := post(other.AccessToken, 201)
		replay := post(owner.AccessToken, 200)
		if replay.ID != original.ID || independent.ID == original.ID || independent.UserID == original.UserID {
			t.Fatal("import replay did not respect owner boundaries")
		}
		body.Title = "changed row"
		expect(call("POST", "/schedule/items", owner.AccessToken, body, headers), 409)
		var count int
		err := pool.QueryRow(t.Context(), "SELECT count(*) FROM schedule_items WHERE idempotency_key=$1", headers["Idempotency-Key"]).Scan(&count)
		if err != nil || count != 2 {
			t.Fatalf("expected one row per owner, got %d: %v", count, err)
		}
	})
	t.Run("FoldImportAndMove", func(t *testing.T) {
		for i, offset := range []string{"-04:00", "-05:00"} {
			at, err := time.Parse(time.RFC3339, "2026-11-01T01:15:17"+offset)
			if err != nil {
				t.Fatal(err)
			}
			body := input(at)
			body.EndAt = at.Add(30 * time.Minute)
			res := call("POST", "/schedule/items", owner.AccessToken, body, strict)
			expect(res, 201)
			item := decode(res)
			if !item.StartAt.Equal(at) || !item.EndAt.Equal(body.EndAt) {
				t.Fatal("import lost the occurrence or seconds")
			}
			if i == 0 {
				continue
			}
			move := time.Date(2026, 11, 1, 6, 30, 0, 0, time.UTC)
			end := move.Add(30 * time.Minute)
			headers := map[string]string{"X-Expected-Updated-At": item.UpdatedAt.Format(time.RFC3339Nano)}
			path := "/schedule/items/" + item.ID.String()
			update := api.UpdateScheduleItemRequest{StartAt: &move, EndAt: &end}
			expect(call("PATCH", path, owner.AccessToken, update, headers), 200)
			expect(call("PATCH", path, owner.AccessToken, body, headers), 409)
			var from, to time.Time
			err = pool.QueryRow(t.Context(), "SELECT start_at,end_at FROM schedule_items WHERE id=$1", item.ID).Scan(&from, &to)
			if err != nil || !from.Equal(move) || !to.Equal(end) {
				t.Fatalf("stored interval %v–%v: %v", from, to, err)
			}
		}
	})
	first := call("POST", "/schedule/items", owner.AccessToken, input(start), map[string]string{"Idempotency-Key": "first", "X-Require-Conflict-Free": "true"})
	expect(first, 201)
	firstItem := decode(first)
	// Ordinary scheduling retains its existing permission to overlap flexible items.
	ordinary := call("POST", "/schedule/items", owner.AccessToken, input(start.Add(15*time.Minute)), nil)
	expect(ordinary, 201)
	expect(call("POST", "/schedule/items", owner.AccessToken, input(start.Add(30*time.Minute)), strict), 409)
	forced := input(start.Add(30 * time.Minute))
	forced.AllowOverlap = true
	expect(call("POST", "/schedule/items", owner.AccessToken, forced, strict), 409)
	// A replay resolves before checking newly appeared overlap and keeps its resource.
	replay := call("POST", "/schedule/items", owner.AccessToken, input(start), map[string]string{"Idempotency-Key": "first", "X-Require-Conflict-Free": "true"})
	expect(replay, 200)
	if got := decode(replay); got.ID != firstItem.ID {
		t.Errorf("replay changed resource: %s != %s", got.ID, firstItem.ID)
	}
	changed := input(start)
	changed.Title = "changed"
	expect(call("POST", "/schedule/items", owner.AccessToken, changed, map[string]string{"Idempotency-Key": "first", "X-Require-Conflict-Free": "true"}), 409)
	expect(call("POST", "/schedule/items", other.AccessToken, input(start), strict), 201)
	// The last ordinary interval ends at10:15; adjacency remains half-open.
	expect(call("POST", "/schedule/items", owner.AccessToken, input(start.Add(75*time.Minute)), strict), 201)
	expect(call("POST", "/schedule/items", owner.AccessToken, input(start.Add(8*time.Hour)), map[string]string{"X-Require-Conflict-Free": "invalid"}), 422)
	free := call("POST", "/schedule/items", owner.AccessToken, input(start.Add(4*time.Hour)), strict)
	expect(free, 201)
	freeItem := decode(free)
	move := start.Add(20 * time.Minute)
	end := move.Add(time.Hour)
	allow := true
	update := api.UpdateScheduleItemRequest{StartAt: &move, EndAt: &end, AllowOverlap: &allow}
	versioned := map[string]string{"X-Require-Conflict-Free": "true", "X-Expected-Updated-At": freeItem.UpdatedAt.Format(time.RFC3339Nano)}
	expect(call("PATCH", "/schedule/items/"+freeItem.ID.String(), owner.AccessToken, update, versioned), 409)
	expect(call("PATCH", "/schedule/items/"+freeItem.ID.String(), other.AccessToken, update, strict), 404)
	// Failed strict validation must not mutate the resource/version.
	var stored time.Time
	if err := pool.QueryRow(t.Context(), "SELECT start_at FROM schedule_items WHERE id=$1", freeItem.ID).Scan(&stored); err != nil || !stored.Equal(freeItem.StartAt) {
		t.Errorf("rejected update mutated resource %v %v", stored, err)
	}
	newTitle := "ordinary update"
	ordinaryUpdate := call("PATCH", "/schedule/items/"+freeItem.ID.String(), owner.AccessToken, api.UpdateScheduleItemRequest{Title: &newTitle}, nil)
	expect(ordinaryUpdate, 200)
	expect(call("PATCH", "/schedule/items/"+freeItem.ID.String(), owner.AccessToken, api.UpdateScheduleItemRequest{Title: &newTitle}, versioned), 409)
	// The same target can still use the ordinary endpoint's soft overlap behavior.
	expect(call("PATCH", "/schedule/items/"+freeItem.ID.String(), owner.AccessToken, update, nil), 200)
	// Concurrent strict creates share the owner lock even on a previously empty interval.
	var wg sync.WaitGroup
	statuses := make(chan int, 2)
	for i := range 2 {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			res := call("POST", "/schedule/items", owner.AccessToken, input(start.Add(24*time.Hour)), map[string]string{"X-Require-Conflict-Free": "true", "Idempotency-Key": fmt.Sprintf("concurrent-%d", i)})
			statuses <- res.Code
		}(i)
	}
	wg.Wait()
	close(statuses)
	created, conflicts := 0, 0
	for status := range statuses {
		if status == 201 {
			created++
		} else if status == 409 {
			conflicts++
		} else {
			t.Errorf("concurrent strict status %d", status)
		}
	}
	if created != 1 || conflicts != 1 {
		t.Errorf("strict creates did not serialize: created%d conflicts%d", created, conflicts)
	}
}
