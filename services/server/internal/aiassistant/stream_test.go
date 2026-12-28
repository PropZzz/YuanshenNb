package aiassistant

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
)

func TestStreamAgentEmitsDeltasAndToolProgressInOrder(t *testing.T) {
	for _, kind := range []string{"gemini", "openai_compat", "openai_json"} {
		t.Run(kind, func(t *testing.T) {
			requests := 0
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				requests++
				var body map[string]any
				if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
					t.Error(err)
				}
				raw, _ := json.Marshal(body)
				if !strings.Contains(string(raw), "2026-12-08") || !strings.Contains(string(raw), "非权威") {
					t.Error("missing structured untrusted UI context")
				}
				if kind == "gemini" {
					if !strings.HasSuffix(r.URL.Path, ":streamGenerateContent") || r.URL.Query().Get("alt") != "sse" {
						t.Error("not Gemini SSE endpoint")
					}
					w.Header().Set("Content-Type", "text/event-stream")
					if requests == 1 {
						fmt.Fprint(w, "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"functionCall\":{\"name\":\"list_schedules\",\"args\":{}},\"thoughtSignature\":\"keep\"}]},\"finishReason\":\"STOP\"}]}\n\n")
						return
					}
					if !strings.Contains(string(raw), "keep") {
						t.Error("thought signature lost")
					}
					fmt.Fprint(w, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"你\"}]}}]}\n\ndata: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"好\"}]},\"finishReason\":\"STOP\"}]}\n\n")
				} else {
					if body["stream"] != true {
						t.Error("stream flag missing")
					}
					if kind == "openai_json" {
						if requests == 1 {
							fmt.Fprint(w, `{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"c1","type":"function","function":{"name":"list_schedules","arguments":"{}"}}]}}]}`)
						} else {
							fmt.Fprint(w, `{"choices":[{"message":{"role":"assistant","content":"你好"}}]}`)
						}
						return
					}
					w.Header().Set("Content-Type", "text/event-stream")
					if requests == 1 {
						fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"list_schedules\",\"arguments\":\"{\"}}]}}]}\n\ndata: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\ndata: [DONE]\n\n")
						return
					}
					fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"好\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
				}
			}))
			defer server.Close()
			provider := kind
			if kind == "openai_json" {
				provider = "openai_compat"
			}
			resolved := aicapture.ResolvedProvider{Config: config.Config{AIProvider: provider, AIGeminiBaseURL: server.URL, AIGeminiModel: "m", AIGeminiAPIKey: "k", AIOpenAIBaseURL: server.URL, AIOpenAIModel: "m", AIOpenAIAPIKey: "k"}, Client: server.Client()}
			var events []string
			var content string
			result, err := runAgentStream(t.Context(), resolved, nil, api.AssistantSendMessageRequest{Text: "这个日程", ClientNow: time.Now(), Timezone: "UTC", UIContext: &api.AssistantUIContext{FocusedDay: "2026-12-08"}}, &fakeTools{}, func(e api.AssistantStreamEvent) error {
				events = append(events, e.Type)
				content += e.Payload.Content
				return nil
			})
			if err != nil || result.Content != "你好" || content != "你好" {
				t.Fatalf("result=%+v content=%q err=%v", result, content, err)
			}
			if strings.Join(events[:2], ",") != "tool_start,tool_done" {
				t.Fatalf("events %v", events)
			}
		})
	}
}

func TestStreamAgentCallbackFailureStopsUpstream(t *testing.T) {
	stopped := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"hello\"}}]}\n\n")
		w.(http.Flusher).Flush()
		<-r.Context().Done()
		close(stopped)
	}))
	defer server.Close()
	expected := errors.New("client gone")
	_, err := runAgentStream(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "x"}, &fakeTools{}, func(api.AssistantStreamEvent) error { return expected })
	if !errors.Is(err, expected) {
		t.Fatalf("error %v", err)
	}
	select {
	case <-stopped:
	case <-time.After(time.Second):
		t.Fatal("upstream not cancelled")
	}
}

func TestStreamAgentRejectsTruncatedCompletion(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n")
	}))
	defer server.Close()
	_, err := runAgentStream(context.Background(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "x"}, &fakeTools{}, func(api.AssistantStreamEvent) error { return nil })
	if err == nil {
		t.Fatal("truncated response accepted")
	}
}

func TestStreamAgentEmitsBeforeUpstreamCompletes(t *testing.T) {
	release := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"first\"}}]}\n\n")
		w.(http.Flusher).Flush()
		select {
		case <-release:
		case <-r.Context().Done():
			return
		}
		fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"second\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
	}))
	defer server.Close()
	first := make(chan struct{}, 1)
	done := make(chan error, 1)
	go func() {
		_, err := runAgentStream(t.Context(), aicapture.ResolvedProvider{Config: config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL}, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Text: "x"}, &fakeTools{}, func(e api.AssistantStreamEvent) error {
			if e.Payload.Content == "first" {
				first <- struct{}{}
			}
			return nil
		})
		done <- err
	}()
	select {
	case <-first:
	case <-time.After(time.Second):
		close(release)
		t.Fatal("delta was buffered until completion")
	}
	close(release)
	if err := <-done; err != nil {
		t.Fatal(err)
	}
}

func TestStreamAgentEmitsTranscriptBeforeChatRequest(t *testing.T) {
	transcriptSeen := false
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/audio/transcriptions" {
			fmt.Fprint(w, `{"text":"今天精力如何"}`)
			return
		}
		if !transcriptSeen {
			t.Error("chat started before transcript emit")
		}
		fmt.Fprint(w, `{"choices":[{"message":{"role":"assistant","content":"查询中"}}]}`)
	}))
	defer server.Close()
	cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIASRBaseURL: server.URL, AIASRAPIKey: "k", AIASRModel: "asr"}
	result, err := runAgentStream(t.Context(), aicapture.ResolvedProvider{Config: cfg, Client: server.Client()}, nil, api.AssistantSendMessageRequest{Attachments: []api.CaptureAttachment{{Kind: "audio", MimeType: "audio/wav", DataBase64: base64.StdEncoding.EncodeToString([]byte("audio"))}}}, &fakeTools{}, func(e api.AssistantStreamEvent) error {
		if e.Type == "transcript" {
			transcriptSeen = true
			if e.Payload.Text != "今天精力如何" {
				t.Error("wrong transcript")
			}
		}
		return nil
	})
	if err != nil || result.Transcript != "今天精力如何" || !transcriptSeen {
		t.Fatalf("result %+v error %v", result, err)
	}
}

func TestGeminiStreamAggregatesFunctionCallPartsAndPreservesSignature(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"id\":\"g1\",\"name\":\"list_schedules\",\"args\":{\"from\":\"2026-12-08\"}}}]}}]}\n\ndata: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"id\":\"g1\",\"args\":{\"to\":\"2026-12-09\"}},\"thoughtSignature\":\"sig\"}]},\"finishReason\":\"STOP\"}]}\n\n")
	}))
	defer server.Close()
	raw, err := agentStreamRequest(t.Context(), server.Client(), server.URL, map[string]any{}, nil, true, func(string) error { return nil })
	if err != nil {
		t.Fatal(err)
	}
	_, calls, _, err := decodeAgentReply(raw, true)
	if err != nil || len(calls) != 1 || calls[0].Name != "list_schedules" || !strings.Contains(string(calls[0].Args), "from") || !strings.Contains(string(calls[0].Args), "to") || !strings.Contains(string(raw), "sig") {
		t.Fatalf("calls %+v raw%s error%v", calls, raw, err)
	}
}

func TestStreamNativeContextKeepsRoleAndHidesThoughtText(t *testing.T) {
	state := nativeStream{calls: map[int]*openAIStreamCall{}, message: map[string]any{"role": "assistant"}}
	if err := state.add([]byte(`{"choices":[{"delta":{"role":"assistant","content":"visible"},"finish_reason":"stop"}]}`), func(string) error { return nil }); err != nil {
		t.Fatal(err)
	}
	raw, err := state.reply()
	if err != nil {
		t.Fatal(err)
	}
	message, _, _, err := decodeAgentReply(raw, false)
	var native struct{ Role string }
	json.Unmarshal(message, &native)
	if err != nil || native.Role != "assistant" {
		t.Fatalf("invalid native role %s error %v", message, err)
	}
	_, _, answer, err := decodeAgentReply([]byte(`{"candidates":[{"content":{"role":"model","parts":[{"text":"internal thought","thought":true},{"text":"visible"}]}}]}`), true)
	if err != nil || answer != "visible" {
		t.Fatalf("thought text leaked: %q error %v", answer, err)
	}
}

func TestStreamTerminalFrameCompletesWithoutWaitingForHTTPEOF(t *testing.T) {
	for _, gemini := range []bool{false, true} {
		t.Run(fmt.Sprint(gemini), func(t *testing.T) {
			upstreamClosed := make(chan struct{})
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if gemini {
					fmt.Fprint(w, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"complete\"}]},\"finishReason\":\"STOP\"}]}\n\n")
				} else {
					fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"complete\"}}]}\n\ndata: [DONE]\n\n")
				}
				w.(http.Flusher).Flush()
				<-r.Context().Done()
				close(upstreamClosed)
			}))
			defer server.Close()
			ctx, cancel := context.WithTimeout(t.Context(), 250*time.Millisecond)
			defer cancel()
			raw, err := agentStreamRequest(ctx, server.Client(), server.URL, map[string]any{}, nil, gemini, func(string) error { return nil })
			if err != nil || !strings.Contains(string(raw), "complete") {
				t.Fatalf("terminal frame waited for EOF: %s %v", raw, err)
			}
			select {
			case <-upstreamClosed:
			case <-time.After(time.Second):
				t.Fatal("upstream body was not closed")
			}
		})
	}
}

func TestThinkTagFilterStripsSplitThinkingBlocksAndPreservesAngles(t *testing.T) {
	chunks := []string{
		"<th",
		"ink>先分析一下日程和精力...",
		"</thi",
		"nk>\n\n**明天 14:00 最合适**，耗时 < 30 分钟。",
		"<THINKING>hidden second block</THINKING>",
		"方案已放在下面。",
	}
	var filter thinkTagFilter
	var streamed strings.Builder
	for _, c := range chunks {
		streamed.WriteString(filter.Push(c))
	}
	streamed.WriteString(filter.Flush())
	want := "**明天 14:00 最合适**，耗时 < 30 分钟。方案已放在下面。"
	if streamed.String() != want {
		t.Fatalf("streamed=%q want %q", streamed.String(), want)
	}
	if got := stripThinkTags("<think>secret</think>\n  **直接给结论**  "); got != "**直接给结论**" {
		t.Fatalf("stripThinkTags=%q", got)
	}
	if got := stripThinkTags("<think>unclosed reasoning"); got != "" {
		t.Fatalf("unclosed think leaked: %q", got)
	}
}

func TestMediaRejection(t *testing.T) {
	for _, tc := range []struct {
		status   int
		message  string
		rejected bool
	}{
		{400, "This model does not support image_url", true},
		{422, "Unsupported input_audio", true},
		{400, "模型不支持语音", true},
		{401, "unsupported audio", false},
		{400, "invalid image size", false},
	} {
		if (mediaRejection(tc.status, []byte(tc.message)) == ErrUnsupportedMedia) != tc.rejected {
			t.Error(tc)
		}
	}
}
