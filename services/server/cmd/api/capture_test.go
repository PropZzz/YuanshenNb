package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/apiadapter"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
)

func TestCaptureAuthDisabledAndScopedBodyLimit(t *testing.T) {
	cfg := config.Load()
	capture := apiadapter.NewCapture(aicapture.NewService(nil, nil, time.Second, 12))
	deps := RouterDeps{Pinger: stubPinger{}, Handlers: api.RouteHandlers{Capture: capture}, AuthMiddleware: func(ctx huma.Context, next func(huma.Context)) {
		if ctx.Header("Authorization") != "Bearer test" {
			ctx.SetStatus(401)
			return
		}
		next(huma.WithContext(ctx, auth.WithUser(ctx.Context(), uuid.MustParse("11111111-1111-1111-1111-111111111111"))))
	}}
	router := NewRouter(cfg, deps)
	for _, tc := range []struct {
		method, path, body string
		auth               bool
		status             int
	}{{"GET", "/api/v1/schedule/capture/capabilities", "", false, 401}, {"POST", api.CaptureParsePath, `{}`, false, 401}, {"GET", "/api/v1/schedule/capture/capabilities", "", true, 200}, {"POST", api.CaptureParsePath, `{"text":"meeting","timezone":"UTC","clientNow":"2026-12-06T00:00:00Z"}`, true, 503}} {
		req := httptest.NewRequest(tc.method, tc.path, strings.NewReader(tc.body))
		req.Header.Set("Content-Type", "application/json")
		if tc.auth {
			req.Header.Set("Authorization", "Bearer test")
		}
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		if rec.Code != tc.status {
			t.Fatalf("%s %s expected%d got%d %s", tc.method, tc.path, tc.status, rec.Code, rec.Body.String())
		}
		if tc.status == 503 {
			var p api.ProblemDetail
			json.Unmarshal(rec.Body.Bytes(), &p)
			if p.Code != api.ErrAICaptureDisabled {
				t.Fatal(p)
			}
		}
	}
	sink := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if json.NewDecoder(r.Body).Decode(&body) != nil {
			w.WriteHeader(413)
			return
		}
		w.WriteHeader(204)
	})
	scoped := captureAwareBodyMiddleware(2<<20, 6<<20)(sink)
	for _, tc := range []struct {
		method, path string
		size, status int
	}{{"POST", api.CaptureParsePath, 3 << 20, 204}, {"POST", api.CaptureParsePath, 7 << 20, 413}, {"POST", "/api/v1/assistant/sessions/11111111-1111-1111-1111-111111111111/messages", 3 << 20, 204}, {"POST", "/api/v1/assistant/sessions/11111111-1111-1111-1111-111111111111/messages", 7 << 20, 413}, {"POST", "/api/v1/assistant/providers", 3 << 20, 413}, {"POST", "/api/v1/schedule/items", 3 << 20, 413}, {"PUT", api.CaptureParsePath, 3 << 20, 413}} {
		req := httptest.NewRequest(tc.method, tc.path, strings.NewReader(`{"x":"`+strings.Repeat("x", tc.size)+`"}`))
		rec := httptest.NewRecorder()
		scoped.ServeHTTP(rec, req)
		if rec.Code != tc.status {
			t.Fatalf("scoped body %s %s got%d", tc.method, tc.path, rec.Code)
		}
	}
}
