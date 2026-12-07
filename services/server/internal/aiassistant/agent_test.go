package aiassistant

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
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

type fakeTools struct{ calls int }

func TestToolDefinitionsRequiredFieldsSerializeAsArrays(t *testing.T) {
	raw, err := json.Marshal(toolDefinitions())
	if err != nil {
		t.Fatal(err)
	}
	var document any
	if err = json.Unmarshal(raw, &document); err != nil {
		t.Fatal(err)
	}
	var inspect func(any, string)
	inspect = func(value any, path string) {
		switch node := value.(type) {
		case map[string]any:
			if required, exists := node["required"]; exists {
				fields, ok := required.([]any)
				if !ok {
					t.Fatalf("%s.required must serialize as a JSON array, got %#v", path, required)
				}
				for _, field := range fields {
					if _, ok := field.(string); !ok {
						t.Fatalf("%s.required contains non-string %#v", path, field)
					}
				}
			}
			for key, child := range node {
				inspect(child, path+"."+key)
			}
		case []any:
			for _, child := range node {
				inspect(child, path+"[]")
			}
		}
	}
	inspect(document, "tools")
}

func (f *fakeTools) Execute(_ context.Context, name string, args json.RawMessage) (any, []api.AssistantActionProposal, error) {
	f.calls++
	return map[string]any{"items": []any{}}, nil, nil
}
func TestNativeToolProtocolsPreserveCallContext(t *testing.T) {
	for _, kind := range []string{"gemini", "openai_compat"} {
		t.Run(kind, func(t *testing.T) {
			count := 0
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				count++
				var body map[string]any
				json.NewDecoder(r.Body).Decode(&body)
				raw, _ := json.Marshal(body)
				if count == 1 {
					if kind == "gemini" {
						w.Write([]byte(`{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"list_schedules","args":{"from":"2026-12-06T00:00:00Z","to":"2026-12-07T00:00:00Z"}},"thoughtSignature":"keep-me"}]}}]}`))
					} else {
						w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":null,"reasoning_content":"keep-me","tool_calls":[{"id":"call_1","type":"function","function":{"name":"list_schedules","arguments":"{}"}}]}}]}`))
					}
					return
				}
				if !strings.Contains(string(raw), "keep-me") {
					t.Error("native call context lost")
				}
				if kind == "gemini" {
					w.Write([]byte(`{"candidates":[{"content":{"role":"model","parts":[{"text":"今天没有日程"}]}}]}`))
				} else {
					w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"今天没有日程"}}]}`))
				}
			}))
			defer server.Close()
			cfg := config.Config{AIProvider: kind, AIGeminiAPIKey: "key", AIGeminiBaseURL: server.URL, AIGeminiModel: "test", AIOpenAIAPIKey: "key", AIOpenAIBaseURL: server.URL, AIOpenAIModel: "test"}
			tools := &fakeTools{}
			out, err := runAgent(context.Background(), aicapture.ResolvedProvider{Config: cfg, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "今天日程", ClientNow: time.Now(), Timezone: "UTC"}, tools)
			if err != nil || out.Content != "今天没有日程" || tools.calls != 1 || len(out.ToolTraces) != 1 {
				t.Fatalf("invalid tool loop %+v %v calls=%d", out, err, tools.calls)
			}
		})
	}
}
func TestNativeToolLoopBoundedAndTimeout(t *testing.T) {
	count := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		count++
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"again","type":"function","function":{"name":"list_schedules","arguments":"{}"}}]}}]}`))
	}))
	defer server.Close()
	tools := &fakeTools{}
	_, err := runAgent(context.Background(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "key", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "x"}, tools)
	if err == nil || count != maxToolRounds+1 || tools.calls != maxToolRounds {
		t.Fatalf("unbounded calls=%d tools=%d err=%v", count, tools.calls, err)
	}
}

func TestAssistantASRTranscriptFeedsNativeToolConversation(t *testing.T) {
	transcribed, chat := false, false
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/audio/transcriptions" {
			transcribed = true
			if !strings.Contains(r.Header.Get("Content-Type"), "multipart/form-data") || r.Header.Get("Authorization") != "Bearer asr-key" {
				t.Error("ASR configuration not used")
			}
			w.Write([]byte(`{"text":"看看我今天精力"}`))
			return
		}
		chat = true
		var body map[string]any
		json.NewDecoder(r.Body).Decode(&body)
		raw, _ := json.Marshal(body)
		if !strings.Contains(string(raw), "看看我今天精力") || strings.Contains(string(raw), "input_audio") {
			t.Errorf("transcript not applied: %s", raw)
		}
		w.Write([]byte(`{"choices":[{"message":{"role":"assistant","content":"我会查询你的精力"}}]}`))
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "key", AIOpenAIModel: "m", AIASRBaseURL: server.URL, AIASRModel: "whisper", AIASRAPIKey: "asr-key"}
	out, e := runAgent(t.Context(), aicapture.ResolvedProvider{Config: cfg, Client: server.Client()}, nil, api.AssistantSendMessageRequest{ClientNow: time.Now(), Timezone: "UTC", Attachments: []api.CaptureAttachment{{Kind: "audio", MimeType: "audio/webm", DataBase64: base64.StdEncoding.EncodeToString([]byte("ephemeral-audio"))}}}, &fakeTools{})
	if e != nil || out.Transcript != "看看我今天精力" || !transcribed || !chat {
		t.Fatalf("ASR failed %+v %v", out, e)
	}
}

func TestAssistantNativeRequestHonorsTotalDeadline(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		select {
		case <-r.Context().Done():
		case <-time.After(200 * time.Millisecond):
		}
	}))
	defer server.Close()
	ctx, cancel := context.WithTimeout(t.Context(), 30*time.Millisecond)
	defer cancel()
	_, e := runAgent(ctx, aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "timeout"}, &fakeTools{})
	if !errors.Is(e, aicapture.ErrTimeout) {
		t.Fatalf("deadline ignored %v", e)
	}
}

func TestPostgresNativeAudioTranscriptPersistsIntoNextTurnWithoutBinary(t *testing.T) {
	for _, kind := range []string{"gemini", "openai_compat"} {
		t.Run(kind, func(t *testing.T) {
			pool := testutil.Postgres(t)
			user := assistantUser(t, pool)
			calls := 0
			binary := base64.StdEncoding.EncodeToString([]byte("do-not-persist-native-audio"))
			sawHistory := false
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				calls++
				raw, _ := io.ReadAll(r.Body)
				var text string
				if calls == 1 {
					if !strings.Contains(string(raw), binary) {
						t.Error("native transcription omitted ephemeral audio")
					}
					text = "帮我查询今天的精力"
				} else {
					if strings.Contains(string(raw), binary) {
						t.Error("audio processed twice")
					}
					if calls == 3 {
						sawHistory = strings.Contains(string(raw), "帮我查询今天的精力")
					}
					text = "收到，我会使用真实服务"
				}
				if kind == "gemini" {
					json.NewEncoder(w).Encode(map[string]any{"candidates": []any{map[string]any{"content": map[string]any{"role": "model", "parts": []any{map[string]any{"text": text}}}}}})
				} else {
					json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": text}}}})
				}
			}))
			defer server.Close()
			cfg := config.Config{AIProvider: kind, AIGeminiBaseURL: server.URL, AIGeminiAPIKey: "k", AIGeminiModel: "m", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m", AIOpenAISupportsAudio: true}
			resolver := fixedResolver{aicapture.ResolvedProvider{Config: cfg, Client: server.Client(), Provider: aicapture.NewProvider(cfg, server.Client())}}
			s := NewService(pool, resolver, 5*time.Second, 12)
			session, e := s.CreateSession(t.Context(), user, "")
			if e != nil {
				t.Fatal(e)
			}
			first, e := s.Send(t.Context(), user, session.ID, api.AssistantSendMessageRequest{ClientNow: time.Now(), Timezone: "UTC", Attachments: []api.CaptureAttachment{{Kind: "audio", MimeType: "audio/wav", DataBase64: binary}}})
			if e != nil || first.UserMessage.Transcript != "帮我查询今天的精力" {
				t.Fatalf("native transcript not retained %+v %v", first, e)
			}
			if _, e = s.Send(t.Context(), user, session.ID, api.AssistantSendMessageRequest{Text: "继续", ClientNow: time.Now(), Timezone: "UTC"}); e != nil {
				t.Fatal(e)
			}
			history, e := s.Messages(t.Context(), user, session.ID)
			raw, _ := json.Marshal(history)
			if e != nil || len(history) != 4 || strings.Contains(string(raw), binary) || !sawHistory || calls != 3 {
				t.Fatalf("native continuity failed calls=%d history=%s err=%v saw=%v", calls, raw, e, sawHistory)
			}
		})
	}
}

type stubErrTools struct {
	err   error
	calls int
}

func (s *stubErrTools) Execute(_ context.Context, _ string, _ json.RawMessage) (any, []api.AssistantActionProposal, error) {
	s.calls++
	if s.calls == 1 {
		return nil, nil, s.err
	}
	return map[string]any{"items": []any{}}, nil, nil
}

func TestAgentReturnsActionableHintForToolInputErrorAndRedactsInternalError(t *testing.T) {
	t.Run("input_hint_allows_self_correction", func(t *testing.T) {
		round := 0
		sawHint := false
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			round++
			raw, _ := io.ReadAll(r.Body)
			if round == 1 {
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "c1", "type": "function", "function": map[string]any{"name": "list_schedules", "arguments": `{"from":"bad"}`}}}}}}})
				return
			}
			if round == 2 {
				sawHint = strings.Contains(string(raw), "invalid_tool_arguments") && strings.Contains(string(raw), "RFC3339")
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "c2", "type": "function", "function": map[string]any{"name": "list_schedules", "arguments": `{"from":"2026-12-06","to":"2026-12-06"}`}}}}}}})
				return
			}
			json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "已查完日程"}}}})
		}))
		defer server.Close()
		tools := &stubErrTools{err: invalidInput("from must be RFC3339 or YYYY-MM-DD")}
		out, err := runAgent(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "查日程", ClientNow: time.Now(), Timezone: "Asia/Shanghai"}, tools)
		if err != nil || !sawHint || tools.calls != 2 || out.Content != "已查完日程" {
			t.Fatalf("expected self-correction via hint: err=%v sawHint=%v calls=%d out=%+v", err, sawHint, tools.calls, out)
		}
	})

	t.Run("internal_error_stays_redacted", func(t *testing.T) {
		round := 0
		leaked := false
		sawRedacted := false
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			round++
			raw, _ := io.ReadAll(r.Body)
			if round == 1 {
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "c1", "type": "function", "function": map[string]any{"name": "list_schedules", "arguments": `{}`}}}}}}})
				return
			}
			leaked = strings.Contains(string(raw), "secret_sql_error")
			sawRedacted = strings.Contains(string(raw), "tool request rejected")
			json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "暂时无法访问"}}}})
		}))
		defer server.Close()
		tools := &stubErrTools{err: errors.New("secret_sql_error")}
		_, err := runAgent(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "查日程", ClientNow: time.Now(), Timezone: "Asia/Shanghai"}, tools)
		if err != nil || leaked || !sawRedacted {
			t.Fatalf("redaction failed: err=%v leaked=%v sawRedacted=%v", err, leaked, sawRedacted)
		}
	})
}

type hallucinationGuardTools struct {
	called []string
}

func (h *hallucinationGuardTools) Execute(_ context.Context, name string, _ json.RawMessage) (any, []api.AssistantActionProposal, error) {
	h.called = append(h.called, name)
	if name == "propose_actions" {
		p := api.AssistantActionProposal{ID: uuid.New(), Kind: "create_schedule", Status: "pending", Summary: "新建日程：六级训练"}
		return map[string]any{"proposals": []any{p}}, []api.AssistantActionProposal{p}, nil
	}
	return map[string]any{"available": true, "score": 68}, nil, nil
}

func TestAgentAntiHallucinationGuardrails(t *testing.T) {
	t.Run("nudges_missing_propose_actions_card_claim", func(t *testing.T) {
		round := 0
		sawNudge := false
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			round++
			raw, _ := io.ReadAll(r.Body)
			switch round {
			case 1:
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "卡片已经生成，请查看下面的方案卡片。"}}}})
			case 2:
				sawNudge = strings.Contains(string(raw), "尚未成功调用 propose_actions")
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "p1", "type": "function", "function": map[string]any{"name": "propose_actions", "arguments": `{"actions":[{"kind":"create_schedule"}]}`}}}}}}})
			default:
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "**明天上午 9:00 安排六级训练**，方案在下面卡片里，确认后生效。"}}}})
			}
		}))
		defer server.Close()
		tools := &hallucinationGuardTools{}
		out, err := runAgent(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "帮我排一下六级", ClientNow: time.Now(), Timezone: "Asia/Shanghai"}, tools)
		if err != nil || !sawNudge || len(out.Proposals) != 1 {
			t.Fatalf("missing card claim not recovered: err=%v sawNudge=%v proposals=%+v", err, sawNudge, out.Proposals)
		}
	})

	t.Run("discloses_when_still_no_card_after_nudge", func(t *testing.T) {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "卡片已经生成，请查看下面的方案卡片。"}}}})
		}))
		defer server.Close()
		out, err := runAgent(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "帮我排日程", ClientNow: time.Now(), Timezone: "Asia/Shanghai"}, &hallucinationGuardTools{})
		if err != nil || len(out.Proposals) != 0 || !strings.Contains(out.Content, "未能生成可点击的日程提案卡片") {
			t.Fatalf("stubborn card hallucination not disclosed: err=%v content=%q", err, out.Content)
		}
	})

	t.Run("nudges_unverified_energy_score_claim", func(t *testing.T) {
		round := 0
		sawNudge := false
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			round++
			raw, _ := io.ReadAll(r.Body)
			switch round {
			case 1:
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "你现在精力 85 分，状态很好。"}}}})
			case 2:
				sawNudge = strings.Contains(string(raw), "get_energy_context")
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "tool_calls": []any{map[string]any{"id": "e1", "type": "function", "function": map[string]any{"name": "get_energy_context", "arguments": `{"day":"2026-12-07"}`}}}}}}})
			default:
				json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"role": "assistant", "content": "**当前精力 68 分**，整体状态比较稳。"}}}})
			}
		}))
		defer server.Close()
		tools := &hallucinationGuardTools{}
		out, err := runAgent(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIAPIKey: "k", AIOpenAIModel: "m"}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "我现在精力怎么样", ClientNow: time.Now(), Timezone: "Asia/Shanghai"}, tools)
		if err != nil || !sawNudge || len(tools.called) != 1 || tools.called[0] != "get_energy_context" || !strings.Contains(out.Content, "68 分") {
			t.Fatalf("unverified energy claim not caught: err=%v sawNudge=%v called=%v out=%+v", err, sawNudge, tools.called, out)
		}
	})
}
