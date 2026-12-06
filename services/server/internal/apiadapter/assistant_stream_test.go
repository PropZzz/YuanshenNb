package apiadapter

import (
	"context"
	"encoding/json"
	"github.com/danielgtaylor/huma/v2"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

type streamFunc func(context.Context, uuid.UUID, uuid.UUID, api.AssistantSendMessageRequest, func(api.AssistantStreamEvent) error) error

func (f streamFunc) StreamMessage(ctx context.Context, u, id uuid.UUID, in api.AssistantSendMessageRequest, emit func(api.AssistantStreamEvent) error) error {
	return f(ctx, u, id, in, emit)
}
func streamTestAuth(ctx huma.Context, next func(huma.Context)) {
	if ctx.Header("Authorization") != "Bearer test" {
		reject(ctx)
		return
	}
	next(huma.WithContext(ctx, auth.WithUser(ctx.Context(), uuid.MustParse("11111111-1111-1111-1111-111111111111"))))
}
func streamTestRouter(h http.Handler) http.Handler {
	r := chi.NewRouter()
	r.Method("POST", "/api/v1/assistant/sessions/{id}/messages/stream", h)
	return r
}
func TestAssistantStreamAuthValidationAndFrames(t *testing.T) {
	calls := 0
	handler := NewAssistantStreamHandler(streamFunc(func(ctx context.Context, u, id uuid.UUID, in api.AssistantSendMessageRequest, emit func(api.AssistantStreamEvent) error) error {
		calls++
		if u == uuid.Nil || in.UIContext == nil || in.UIContext.FocusedDay != "2026-12-08" {
			t.Error("identity/context lost")
		}
		return emit(api.AssistantStreamEvent{Type: "delta", Payload: api.AssistantStreamPayload{Content: "a\nb"}})
	}), streamTestAuth, 6<<20)
	path := "/api/v1/assistant/sessions/11111111-1111-1111-1111-111111111111/messages/stream"
	for _, tc := range []struct {
		auth, body string
		status     int
	}{{"", `{}`, 401}, {"Bearer test", `{"timezone":"UTC"}`, 422}, {"Bearer test", `{"text":"x","timezone":"UTC","clientNow":"2026-12-06T00:00:00Z","uiContext":{"focusedDay":"bad"}}`, 422}, {"Bearer test", `{"text":"x","timezone":"UTC","clientNow":"2026-12-06T00:00:00Z","uiContext":{"focusedDay":"2026-12-08"}}`, 200}, {"Bearer test", `{} {}`, 400}} {
		req := httptest.NewRequest("POST", path, strings.NewReader(tc.body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", tc.auth)
		rec := httptest.NewRecorder()
		streamTestRouter(handler).ServeHTTP(rec, req)
		if rec.Code != tc.status {
			t.Fatalf("status %d want %d: %s", rec.Code, tc.status, rec.Body.String())
		}
		if tc.status == 200 {
			if rec.Header().Get("Content-Type") != "text/event-stream; charset=utf-8" || !rec.Flushed || !strings.Contains(rec.Body.String(), "event: delta\ndata: {\"type\":\"delta\"") {
				t.Fatalf("not flushed SSE %s", rec.Body.String())
			}
			var event api.AssistantStreamEvent
			data := strings.TrimSuffix(strings.SplitN(rec.Body.String(), "data: ", 2)[1], "\n\n")
			if json.Unmarshal([]byte(data), &event) != nil || event.Payload.Content != "a\nb" {
				t.Fatal("invalid envelope")
			}
		}
	}
	if calls != 1 {
		t.Fatalf("unvalidated calls=%d", calls)
	}
}

func TestAssistantStreamHeartbeatsAndDisconnectCancellation(t *testing.T) {
	handler := NewAssistantStreamHandler(streamFunc(func(ctx context.Context, _ uuid.UUID, _ uuid.UUID, _ api.AssistantSendMessageRequest, _ func(api.AssistantStreamEvent) error) error {
		<-ctx.Done()
		return ctx.Err()
	}), streamTestAuth, 6<<20)
	handler.heartbeat = 5 * time.Millisecond
	srv := httptest.NewServer(streamTestRouter(handler))
	defer srv.Close()
	ctx, cancel := context.WithCancel(t.Context())
	req, _ := http.NewRequestWithContext(ctx, "POST", srv.URL+"/api/v1/assistant/sessions/11111111-1111-1111-1111-111111111111/messages/stream", strings.NewReader(`{"text":"x","timezone":"UTC","clientNow":"2026-12-06T00:00:00Z"}`))
	req.Header.Set("Authorization", "Bearer test")
	req.Header.Set("Content-Type", "application/json")
	res, err := srv.Client().Do(req)
	if err != nil {
		cancel()
		t.Fatal(err)
	}
	buffer := make([]byte, 13)
	n, err := res.Body.Read(buffer)
	cancel()
	res.Body.Close()
	if err != nil || string(buffer[:n]) != ": keepalive\n\n" {
		t.Fatalf("heartbeat %q %v", buffer[:n], err)
	}
}
