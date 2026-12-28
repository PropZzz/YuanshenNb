package main

import (
	"bufio"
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

func TestPostgresDeviceAssistantUsesRealToolsAndSingleUseReplies(t *testing.T) {
	pool := testutil.Postgres(t)
	cfg := config.Load()
	cfg.AIProvider = "disabled"
	cfg.AITimeout = 8 * time.Second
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
	register := call("/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: uuid.NewString() + "@stream.test", Password: "assistant-test-password", DisplayName: "Stream", Timezone: "Asia/Shanghai"}))
	if register.Code != 201 {
		t.Fatalf("register%d %s", register.Code, register.Body.String())
	}
	var login api.AuthTokensResponse
	json.Unmarshal(register.Body.Bytes(), &login)
	otherReg := call("/api/v1/auth/register", "", verifiedFixture(t, pool, cfg, api.RegisterRequest{Email: uuid.NewString() + "@stream.test", Password: "assistant-test-password", DisplayName: "Other", Timezone: "UTC"}))
	var other api.AuthTokensResponse
	if otherReg.Code != 201 || json.Unmarshal(otherReg.Body.Bytes(), &other) != nil || other.AccessToken == "" {
		t.Fatal("missing other account")
	}

	at := time.Date(2027, 1, 15, 1, 0, 0, 0, time.UTC)
	item := call("/api/v1/schedule/items", login.AccessToken, api.CreateScheduleItemRequest{Title: "蓝鲸实验课", Category: "routine", CognitiveLoad: "low", Flexibility: "flexible", StartAt: at, EndAt: at.Add(time.Hour)})
	if item.Code >= 300 {
		t.Fatal(item.Code, item.Body.String())
	}

	create := call("/api/v1/assistant/sessions", login.AccessToken, map[string]any{})
	var session api.AssistantSessionDTO
	if json.Unmarshal(create.Body.Bytes(), &session) != nil || session.ID == uuid.Nil {
		t.Fatal("no session")
	}
	path := "/api/v1/assistant/sessions/" + session.ID.String() + "/messages/stream"
	srv := httptest.NewServer(router)
	defer srv.Close()
	input, _ := json.Marshal(map[string]any{"directProtocol": "openai_compat", "input": api.AssistantSendMessageRequest{Text: "查询日程", ClientNow: at, Timezone: "Asia/Shanghai"}})
	req, _ := http.NewRequest("POST", srv.URL+path, bytes.NewReader(input))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+login.AccessToken)
	resp, err := srv.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	scan := bufio.NewScanner(resp.Body)
	rounds := 0
	for scan.Scan() {
		line := scan.Text()
		if line == "event: done" {
			if rounds != 2 {
				t.Fatal("wrong number of requests")
			}
			var count int
			if err := pool.QueryRow(t.Context(), "select count(*) from ai_assistant_messages where session_id=$1", session.ID).Scan(&count); err != nil || count != 2 {
				t.Fatal("missing atomic pair")
			}
			return
		}
		if line != "event: device_request" {
			continue
		}
		if !scan.Scan() {
			t.Fatal("missing device payload")
		}
		var frame struct {
			ID     string
			Stream bool
			Body   json.RawMessage
		}
		if json.Unmarshal([]byte(strings.TrimPrefix(scan.Text(), "data: ")), &frame) != nil || !frame.Stream || frame.ID == "" {
			t.Fatal("malformed request")
		}
		rounds++
		raw := `{"choices":[{"message":{"role":"assistant","content":"上午九点有实验课"}}]}`
		if rounds == 1 {
			if !strings.Contains(string(frame.Body), "list_schedules") {
				t.Fatal("missing tools")
			}
			raw = `{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"list_schedules","arguments":"{\"from\":\"2027-01-15T00:00:00Z\",\"to\":\"2027-01-16T00:00:00Z\"}"}}]}}]}`
		} else if rounds != 2 || !strings.Contains(string(frame.Body), "蓝鲸实验课") {
			t.Fatal("did not read fixture")
		}
		reply := map[string]string{"replyId": frame.ID, "raw": raw}
		if call(path, "", reply).Code != 401 || call(path, other.AccessToken, reply).Code != 409 || call(strings.Replace(path, session.ID.String(), uuid.NewString(), 1), login.AccessToken, reply).Code != 409 {
			t.Fatal("accepted wrong session")
		}
		if call(path, login.AccessToken, reply).Code != 204 || call(path, login.AccessToken, reply).Code != 409 {
			t.Fatal("reply must be accepted once")
		}
	}
	t.Fatalf("incomplete response HTTP %d after %d rounds", resp.StatusCode, rounds)
}
