package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresMoodHTTPPaginationAndInvalidCursor(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	user, other := uuid.New(), uuid.New()
	ctx := context.Background()
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Mood','test')", id, id.String()+"@example.com"); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := pool.Exec(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) SELECT $1,'Serene','2026-12-04T12:00:00Z' FROM generate_series(1,501)", user); err != nil {
		t.Fatal(err)
	}
	if _, err := pool.Exec(ctx, "INSERT INTO mood_entries(user_id,emotion,recorded_at) VALUES($1,'Focused','2026-12-04T12:00:00Z')", other); err != nil {
		t.Fatal(err)
	}
	access, err := auth.SignAccessToken(user, cfg.JWTSecret, time.Now(), cfg.AccessTokenTTL)
	if err != nil {
		t.Fatal(err)
	}
	call := func(cursor string, status int) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest("GET", "/api/v1/mood/entries?limit=500&cursor="+url.QueryEscape(cursor), nil)
		req.Header.Set("Authorization", "Bearer "+access)
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != status {
			t.Fatalf("mood page expected %d got %d: %s", status, res.Code, res.Body.String())
		}
		return res
	}
	var first, second api.MoodEntryListResponse
	if err = json.Unmarshal(call("", 200).Body.Bytes(), &first); err != nil || len(first.Items) != 500 || first.NextCursor == "" {
		t.Fatalf("first page incorrect: %d %q %v", len(first.Items), first.NextCursor, err)
	}
	if err = json.Unmarshal(call(first.NextCursor, 200).Body.Bytes(), &second); err != nil || len(second.Items) != 1 || second.NextCursor != "" {
		t.Fatalf("last page incorrect: %+v %v", second, err)
	}
	seen := map[uuid.UUID]bool{}
	for _, item := range append(first.Items, second.Items...) {
		if item.UserID != user || seen[item.ID] {
			t.Fatalf("foreign or repeated mood: %+v", item)
		}
		seen[item.ID] = true
	}
	invalid := call("broken-cursor", 422)
	var problem api.ProblemDetail
	if err = json.Unmarshal(invalid.Body.Bytes(), &problem); err != nil || problem.Code != api.ErrValidationFailed || invalid.Header().Get("Content-Type") != "application/problem+json" {
		t.Fatalf("invalid cursor lost RFC 9457 validation response: %s %v", invalid.Body.String(), err)
	}
	if problem.Status != http.StatusUnprocessableEntity {
		t.Fatalf("invalid cursor problem status: %d", problem.Status)
	}
}
