package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresReviewSummaryHTTPRequiresStrictBoundedLocalDates(t *testing.T) {
	pool := testutil.Postgres(t)
	user := uuid.New()
	if _, err := pool.Exec(context.Background(), "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Review','hash','America/New_York')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	cfg := config.Load()
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	token, err := auth.SignAccessToken(user, cfg.JWTSecret, time.Now(), time.Hour)
	if err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct {
		query string
		code  api.ErrorCode
	}{
		{"", api.ErrValidationFailed},
		{"?from=2026-11-01", api.ErrValidationFailed},
		{"?to=2026-11-01", api.ErrValidationFailed},
		{"?from=2026-1-01&to=2026-11-01", api.ErrValidationFailed},
		{"?from=2026-02-29&to=2026-03-01", api.ErrValidationFailed},
		{"?from=0000-01-01&to=0000-01-02", api.ErrInvalidTimeRange},
		{"?from=2026-11-02&to=2026-11-01", api.ErrInvalidTimeRange},
		{"?from=2026-10-01&to=2026-12-02", api.ErrRangeTooLarge},
	} {
		t.Run(tc.query, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, "/api/v1/review/summary"+tc.query, nil)
			req.Header.Set("Authorization", "Bearer "+token)
			res := httptest.NewRecorder()
			router.ServeHTTP(res, req)
			var p api.ProblemDetail
			if err := json.Unmarshal(res.Body.Bytes(), &p); err != nil {
				t.Fatal(err)
			}
			if res.Code != 422 || p.Status != 422 || p.Code != tc.code || res.Header().Get("Content-Type") != "application/problem+json" {
				t.Fatalf("invalid local range must return RFC 9457 status 422 and %s: %d %s", tc.code, res.Code, res.Body.String())
			}
		})
	}
	// The calendar limit remains 62 even when elapsed UTC duration is 62 days + 1h.
	req := httptest.NewRequest(http.MethodGet, "/api/v1/review/summary?from=2026-10-01&to=2026-12-01", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != 200 {
		t.Fatalf("inclusive 62-day local period must be accepted: %d %s", res.Code, res.Body.String())
	}
	var body map[string]any
	if err := json.Unmarshal(res.Body.Bytes(), &body); err != nil {
		t.Fatal(err)
	}
	energy := body["energy"].(map[string]any)
	for _, field := range []string{"averageScore", "peakDay", "lowestDay"} {
		if value, exists := energy[field]; !exists || value != nil {
			t.Fatalf("empty energy field %s must be explicitly null: %s", field, res.Body.String())
		}
	}
}
