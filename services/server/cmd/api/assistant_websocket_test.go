package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/gorilla/websocket"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresAssistantWebSocketPrivateCommittedEvents(t *testing.T) {
	pool := testutil.Postgres(t)
	model := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		io.WriteString(w, `{"choices":[{"message":{"role":"assistant","content":"已核对真实数据"}}]}`)
	}))
	defer model.Close()
	cfg := config.Load()
	cfg.AIProvider = "openai_compat"
	cfg.AIOpenAIBaseURL = model.URL
	cfg.AIOpenAIAPIKey = "never-broadcast-key"
	cfg.AIOpenAIModel = "test"
	cfg.AIAllowPrivateURLs = true
	server := httptest.NewServer(NewRouter(cfg, newRuntimeDeps(cfg, pool)))
	defer server.Close()
	call := func(method, path, token string, body any, status int) map[string]any {
		t.Helper()
		raw, _ := json.Marshal(body)
		req, _ := http.NewRequest(method, server.URL+"/api/v1"+path, bytes.NewReader(raw))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res, err := server.Client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		data, _ := io.ReadAll(res.Body)
		if res.StatusCode != status {
			t.Fatalf("%s %s: %d %s", method, path, res.StatusCode, data)
		}
		out := map[string]any{}
		if len(data) > 0 && !strings.HasSuffix(path, "/stream") {
			if err = json.Unmarshal(data, &out); err != nil {
				t.Fatal(err)
			}
		}
		if strings.HasSuffix(path, "/stream") && !strings.Contains(string(data), "event: done") {
			t.Fatalf("incomplete SSE %s", data)
		}
		return out
	}
	register := func(email string) map[string]any {
		return call("POST", "/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: email, DisplayName: "Socket test", Password: "assistant-sockets-test", Timezone: "UTC"}), 201)
	}
	owner, other := register("assistant-owner@example.com"), register("assistant-other@example.com")
	token := owner["accessToken"].(string)
	user := uuid.MustParse(owner["user"].(map[string]any)["id"].(string))
	type observation struct {
		event     api.WsEnvelope
		committed bool
		err       error
	}
	connect := func(token string) <-chan observation {
		t.Helper()
		ticket := call("POST", "/auth/ws-ticket", token, map[string]any{}, 200)["ticket"].(string)
		conn, res, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/api/v1/ws?ticket="+ticket, http.Header{"Origin": []string{"http://localhost:5173"}})
		if err != nil {
			if res != nil {
				res.Body.Close()
			}
			t.Fatal(err)
		}
		t.Cleanup(func() { conn.Close() })
		ready := make(chan struct{}, 1)
		events := make(chan observation, 16)
		conn.SetPongHandler(func(string) error {
			select {
			case ready <- struct{}{}:
			default:
			}
			return nil
		})
		go func() {
			for {
				var e api.WsEnvelope
				if conn.ReadJSON(&e) != nil {
					return
				}
				got := observation{event: e, committed: true}
				if e.Type == api.WsAssistantUpdated {
					var p api.WsAssistantUpdatedPayload
					got.err = json.Unmarshal(e.Payload, &p)
					if p.Scope == "messages" {
						got.err = pool.QueryRow(t.Context(), "SELECT EXISTS(SELECT 1 FROM ai_assistant_messages WHERE session_id=$1 AND user_id=$2 AND role='assistant')", p.SessionID, p.UserID).Scan(&got.committed)
					}
				}
				events <- got
			}
		}()
		if err = conn.WriteControl(websocket.PingMessage, []byte("ready"), time.Now().Add(time.Second)); err != nil {
			t.Fatal(err)
		}
		select {
		case <-ready:
		case <-time.After(2 * time.Second):
			t.Fatal("socket readiness timed out")
		}
		return events
	}
	first, second, outsider := connect(token), connect(token), connect(other["accessToken"].(string))
	expect := func(scope string, session *uuid.UUID) {
		t.Helper()
		for _, ch := range []<-chan observation{first, second} {
			select {
			case got := <-ch:
				if got.err != nil || !got.committed || got.event.Type != api.WsAssistantUpdated {
					t.Fatalf("invalid/uncommitted event %+v", got)
				}
				var payload map[string]any
				json.Unmarshal(got.event.Payload, &payload)
				if payload["userId"] != user.String() || payload["scope"] != scope || len(payload) > 3 {
					t.Fatalf("unsafe payload %s", got.event.Payload)
				}
				if session != nil && payload["sessionId"] != session.String() {
					t.Fatalf("wrong session %v", payload)
				}
				for key := range payload {
					if key != "userId" && key != "scope" && key != "sessionId" {
						t.Fatal("private payload field")
					}
				}
			case <-time.After(3 * time.Second):
				t.Fatalf("missing %s event", scope)
			}
		}
	}
	call("GET", "/assistant/preferences", "", nil, 401)
	call("PUT", "/assistant/preferences", "", api.AssistantPreferencesRequest{SchedulingHabits: []string{}, VoiceAutoSend: false}, 401)
	defaults := call("GET", "/assistant/preferences", token, nil, 200)
	if defaults["voiceAutoSend"] != false || len(defaults["schedulingHabits"].([]any)) != 0 {
		t.Fatalf("unsafe defaults %+v", defaults)
	}
	call("PUT", "/assistant/preferences", token, api.AssistantPreferencesRequest{SchedulingHabits: []string{"private-habit"}, VoiceAutoSend: true}, 200)
	expect("preferences", nil)
	foreignDefaults := call("GET", "/assistant/preferences", other["accessToken"].(string), nil, 200)
	if foreignDefaults["voiceAutoSend"] != false || len(foreignDefaults["schedulingHabits"].([]any)) != 0 {
		t.Fatalf("preference data leaked %+v", foreignDefaults)
	}
	for _, habits := range [][]string{{""}, {"   "}, {strings.Repeat("惯", 81)}, {"1", "2", "3", "4", "5", "6", "7", "8", "9"}} {
		call("PUT", "/assistant/preferences", token, api.AssistantPreferencesRequest{SchedulingHabits: habits}, 422)
	}
	session := call("POST", "/assistant/sessions", token, map[string]any{"title": "private-title"}, 200)
	expect("sessions", nil)
	id := uuid.MustParse(session["id"].(string))
	call("PATCH", "/assistant/sessions/"+id.String(), "", api.AssistantRenameSessionRequest{Title: "private-renamed"}, 401)
	call("PATCH", "/assistant/sessions/"+id.String(), other["accessToken"].(string), api.AssistantRenameSessionRequest{Title: "private-renamed"}, 404)
	for _, title := range []string{"", "   ", strings.Repeat("字", 101)} {
		call("PATCH", "/assistant/sessions/"+id.String(), token, api.AssistantRenameSessionRequest{Title: title}, 422)
	}
	renamed := call("PATCH", "/assistant/sessions/"+id.String(), token, api.AssistantRenameSessionRequest{Title: strings.Repeat("字", 100)}, 200)
	if renamed["title"] != strings.Repeat("字", 100) {
		t.Fatalf("rename failed %+v", renamed)
	}
	expect("sessions", &id)
	message := api.AssistantSendMessageRequest{Text: "never-broadcast-body", ClientNow: time.Now(), Timezone: "UTC"}
	call("POST", "/assistant/sessions/"+id.String()+"/messages", token, message, 200)
	expect("messages", &id)
	call("POST", "/assistant/sessions/"+id.String()+"/messages/stream", token, message, 200)
	expect("messages", &id)
	provider := call("POST", "/assistant/providers", token, api.AIProviderConfigRequest{Name: "private-config", ProviderKind: "openai_compat", BaseURL: "https://api.example.com/v1", Model: "m", APIKey: "never-broadcast-key"}, 200)
	expect("providers", nil)
	call("POST", "/assistant/providers/"+provider["id"].(string)+"/activate", token, map[string]any{}, 204)
	expect("providers", nil)
	call("DELETE", "/assistant/sessions/"+id.String(), other["accessToken"].(string), nil, 404)
	call("DELETE", "/assistant/sessions/"+id.String(), token, nil, 204)
	expect("sessions", nil)
	select {
	case e := <-outsider:
		t.Fatalf("private event reached another account %+v", e)
	case <-time.After(100 * time.Millisecond):
	}
}
