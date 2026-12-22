package main

import (
	"bytes"
	"encoding/json"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestPostgresAssistantAllProtectedOperations(t *testing.T) {
	pool := testutil.Postgres(t)
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var in map[string]any
		json.NewDecoder(r.Body).Decode(&in)
		if in["tools"] != nil && len(in["messages"].([]any)) < 3 {
			json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "p1", "type": "function", "function": map[string]any{"name": "propose_actions", "arguments": `{"actions":[{"kind":"create_schedule","create":{"title":"待确认","category":"routine","cognitiveLoad":"low","flexibility":"flexible","startAt":"2026-12-07T10:00:00Z","endAt":"2026-12-07T11:00:00Z"}}]}`}}}}}}})
			return
		}
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"已生成待确认提案"}}]}`))
	}))
	defer upstream.Close()
	cfg := config.Load()
	cfg.AIProvider = "disabled"
	cfg.AIAllowPrivateURLs = true
	router := NewRouter(cfg, newRuntimeDeps(cfg, pool))
	call := func(method, path, token string, body any) *httptest.ResponseRecorder {
		data, _ := json.Marshal(body)
		if body == nil {
			data = nil
		}
		req := httptest.NewRequest(method, "/api/v1"+path, bytes.NewReader(data))
		if body != nil {
			req.Header.Set("Content-Type", "application/json")
		}
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		return rec
	}
	expect := func(res *httptest.ResponseRecorder, status int) {
		t.Helper()
		if res.Code != status {
			t.Fatalf("expected %d got %d: %s", status, res.Code, res.Body.String())
		}
	}
	base := "/assistant"
	id := uuid.NewString()
	for _, route := range [][2]string{{"GET", "/providers"}, {"POST", "/providers"}, {"PATCH", "/providers/" + id}, {"DELETE", "/providers/" + id}, {"POST", "/providers/" + id + "/activate"}, {"POST", "/providers/use-system-default"}, {"POST", "/providers/test"}, {"GET", "/sessions"}, {"POST", "/sessions"}, {"DELETE", "/sessions/" + id}, {"GET", "/sessions/" + id + "/messages"}, {"POST", "/sessions/" + id + "/messages"}, {"PATCH", "/sessions/" + id + "/messages/" + id + "/proposals/" + id}} {
		expect(call(route[0], base+route[1], "", nil), 401)
	}
	register := call("POST", "/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: uuid.NewString() + "@assistant.test", Password: "assistant-test-password", DisplayName: "Assistant", Timezone: "UTC"}))
	expect(register, 201)
	var auth api.AuthTokensResponse
	json.Unmarshal(register.Body.Bytes(), &auth)
	token := auth.AccessToken
	expect(call("GET", base+"/providers", token, nil), 200)
	input := api.AIProviderConfigRequest{Name: "本地测试", ProviderKind: "openai_compat", BaseURL: upstream.URL, Model: "test", APIKey: "private-only-key", Activate: true}
	created := call("POST", base+"/providers", token, input)
	expect(created, 200)
	if strings.Contains(created.Body.String(), input.APIKey) {
		t.Fatal("plaintext provider key leaked")
	}
	var profile api.AIProviderConfigDTO
	json.Unmarshal(created.Body.Bytes(), &profile)
	input.APIKey = ""
	input.Name = "重命名"
	expect(call("PATCH", base+"/providers/"+profile.ID.String(), token, input), 200)
	expect(call("POST", base+"/providers/"+profile.ID.String()+"/activate", token, nil), 204)
	tested := call("POST", base+"/providers/test", token, api.AIProviderTestRequest{ProviderID: &profile.ID})
	expect(tested, 200)
	var probe api.AIProviderTestResponse
	json.Unmarshal(tested.Body.Bytes(), &probe)
	if !probe.OK {
		t.Fatalf("real probe failed %s", tested.Body.String())
	}
	sessionResponse := call("POST", base+"/sessions", token, map[string]any{})
	expect(sessionResponse, 200)
	var session api.AssistantSessionDTO
	json.Unmarshal(sessionResponse.Body.Bytes(), &session)
	expect(call("GET", base+"/sessions", token, nil), 200)
	sent := call("POST", base+"/sessions/"+session.ID.String()+"/messages", token, api.AssistantSendMessageRequest{Text: "安排明天任务", ClientNow: time.Now(), Timezone: "UTC"})
	expect(sent, 200)
	var turn api.AssistantSendMessageResponse
	json.Unmarshal(sent.Body.Bytes(), &turn)
	if len(turn.ActionProposals) != 1 {
		t.Fatalf("no typed proposal: %s", sent.Body.String())
	}
	expect(call("GET", base+"/sessions/"+session.ID.String()+"/messages", token, nil), 200)
	expect(call("PATCH", base+"/sessions/"+session.ID.String()+"/messages/"+turn.AssistantMessage.ID.String()+"/proposals/"+turn.ActionProposals[0].ID.String(), token, api.AssistantUpdateProposalRequest{Status: "dismissed"}), 200)
	expect(call("DELETE", base+"/sessions/"+session.ID.String(), token, nil), 204)
	expect(call("POST", base+"/providers/use-system-default", token, nil), 204)
	expect(call("DELETE", base+"/providers/"+profile.ID.String(), token, nil), 204)
	var count int
	if err := pool.QueryRow(t.Context(), "SELECT count(*) FROM schedule_items").Scan(&count); err != nil || count != 0 {
		t.Fatalf("conversation mutated schedule: %d %v", count, err)
	}
}
