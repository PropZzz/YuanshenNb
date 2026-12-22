package main

import (
	"bytes"
	"encoding/json"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestAssistantStreamBodyLimitIsScopedToExactPostPath(t *testing.T) {
	sink := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if _, err := io.Copy(io.Discard, r.Body); err != nil {
			w.WriteHeader(413)
			return
		}
		w.WriteHeader(204)
	})
	handler := captureAwareBodyMiddleware(2<<20, 6<<20)(sink)
	path := "/api/v1/assistant/sessions/" + uuid.NewString() + "/messages/stream"
	for _, tc := range []struct {
		method, path string
		size, status int
	}{{"POST", path, 3 << 20, 204}, {"POST", path, 7 << 20, 413}, {"PUT", path, 3 << 20, 413}, {"POST", path + "/extra", 3 << 20, 413}} {
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, httptest.NewRequest(tc.method, tc.path, strings.NewReader(strings.Repeat("x", tc.size))))
		if rec.Code != tc.status {
			t.Fatalf("%s %s got%d want%d", tc.method, tc.path, rec.Code, tc.status)
		}
	}
}

func TestPostgresAssistantRuntimeStreamUsesBearerAndStoresPair(t *testing.T) {
	pool := testutil.Postgres(t)
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		io.WriteString(w, "data: {\"choices\":[{\"delta\":{\"content\":\"流式完成\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
	}))
	defer upstream.Close()
	cfg := config.Load()
	cfg.AIProvider = "openai_compat"
	cfg.AIOpenAIBaseURL = upstream.URL
	cfg.AIOpenAIAPIKey = "test-key"
	cfg.AIOpenAIModel = "m"
	cfg.AIAllowPrivateURLs = true
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(path, token string, body any) *httptest.ResponseRecorder {
		raw, _ := json.Marshal(body)
		req := httptest.NewRequest("POST", path, bytes.NewReader(raw))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		return rec
	}
	register := call("/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: uuid.NewString() + "@stream.test", Password: "assistant-test-password", DisplayName: "Stream", Timezone: "UTC"}))
	if register.Code != 201 {
		t.Fatalf("register%d %s", register.Code, register.Body.String())
	}
	var login api.AuthTokensResponse
	json.Unmarshal(register.Body.Bytes(), &login)
	sessionRec := call("/api/v1/assistant/sessions", login.AccessToken, map[string]any{})
	var session api.AssistantSessionDTO
	json.Unmarshal(sessionRec.Body.Bytes(), &session)
	path := "/api/v1/assistant/sessions/" + session.ID.String() + "/messages/stream"
	unauthorized := call(path, "", map[string]any{})
	if unauthorized.Code != 401 || strings.Contains(unauthorized.Header().Get("Content-Type"), "event-stream") {
		t.Fatalf("stream auth%d %s", unauthorized.Code, unauthorized.Body.String())
	}
	response := call(path, login.AccessToken, api.AssistantSendMessageRequest{Text: "当前这天", ClientNow: time.Now(), Timezone: "UTC", UIContext: &api.AssistantUIContext{FocusedDay: "2026-12-08"}})
	if response.Code != 200 || !response.Flushed || !strings.Contains(response.Body.String(), "event: delta") || !strings.Contains(response.Body.String(), "event: done") {
		t.Fatalf("stream response%d %s", response.Code, response.Body.String())
	}
	var count int
	if err := pool.QueryRow(t.Context(), "SELECT count(*) FROM ai_assistant_messages WHERE session_id=$1", session.ID).Scan(&count); err != nil || count != 2 {
		t.Fatalf("pair count%d %v", count, err)
	}
}
