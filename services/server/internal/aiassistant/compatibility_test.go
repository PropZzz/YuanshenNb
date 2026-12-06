package aiassistant

import (
	"context"
	"encoding/json"
	"fmt"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

type proposalTools struct{}

func (proposalTools) Execute(context.Context, string, json.RawMessage) (any, []api.AssistantActionProposal, error) {
	return map[string]any{"items": []any{strings.Repeat("汉🙂", 20000)}}, []api.AssistantActionProposal{{ID: uuid.New(), Kind: "create_schedule", Status: "pending", Summary: "待确认"}}, nil
}

func TestAgentMissingCallIDLargeOutputAndEmptyFinalFallback(t *testing.T) {
	for _, gemini := range []bool{false, true} {
		for _, stream := range []bool{false, true} {
			t.Run(fmt.Sprintf("gemini=%v/stream=%v", gemini, stream), func(t *testing.T) {
				round := 0
				server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
					round++
					var body map[string]any
					if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
						t.Error(err)
					}
					if round == 1 {
						raw, _ := json.Marshal(body)
						if strings.Contains(string(raw), "oldest-secret") || !strings.Contains(string(raw), historyOmittedNotice) {
							t.Error("wire history was not bounded")
						}
						if gemini {
							fmt.Fprint(w, `{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"propose_actions","args":{}}}]}}]}`)
						} else if stream {
							for _, chunk := range []any{
								map[string]any{"delta": map[string]any{"content": nil, "reasoning_content": "keep-reasoning", "tool_calls": []any{map[string]any{"index": 0, "function": map[string]any{"name": "propose_", "arguments": "{"}}}}},
								map[string]any{"finish_reason": "tool_calls", "delta": map[string]any{}},
								map[string]any{"delta": map[string]any{"tool_calls": []any{map[string]any{"index": 0, "function": map[string]any{"name": "actions", "arguments": "}"}}}}},
							} {
								raw, _ := json.Marshal(map[string]any{"choices": []any{chunk}})
								fmt.Fprintf(w, "data: %s\n\n", raw)
							}
							fmt.Fprint(w, "data: [DONE]\n\n")
						} else {
							fmt.Fprint(w, `{"choices":[{"message":{"role":"assistant","content":null,"reasoning_content":"keep-reasoning","tool_calls":[{"type":"function","function":{"name":"propose_actions","arguments":"{}"}}]}}]}`)
						}
						return
					}
					if gemini {
						contents := body["contents"].([]any)
						last := contents[len(contents)-1].(map[string]any)["parts"].([]any)[0].(map[string]any)["functionResponse"].(map[string]any)["response"].(map[string]any)["result"]
						raw, _ := json.Marshal(last)
						if len(raw) > 16<<10 || last.(map[string]any)["truncated"] != true {
							t.Error("unbounded Gemini tool output")
						}
						fmt.Fprint(w, `{"candidates":[{"content":{"role":"model","parts":[]}}]}`)
					} else {
						messages := body["messages"].([]any)
						last := messages[len(messages)-1].(map[string]any)
						prior := messages[len(messages)-2].(map[string]any)
						call := prior["tool_calls"].([]any)[0].(map[string]any)
						if last["tool_call_id"] == "" || last["tool_call_id"] != call["id"] || prior["reasoning_content"] != "keep-reasoning" {
							t.Error("tool call pairing/native context lost")
						}
						content := last["content"].(string)
						if len(content) > 16<<10 || !strings.Contains(content, `"truncated":true`) {
							t.Error("unbounded tool output")
						}
						fmt.Fprint(w, `{"choices":[{"message":{"role":"assistant","content":null}}]}`)
					}
				}))
				defer server.Close()
				cfg := config.Config{AIProvider: "openai_compat", AIOpenAIBaseURL: server.URL, AIOpenAIModel: "m", AIGeminiBaseURL: server.URL, AIGeminiModel: "m"}
				if gemini {
					cfg.AIProvider = "gemini"
				}
				history := make([]api.AssistantMessageDTO, 20)
				for i := range history {
					history[i] = api.AssistantMessageDTO{Role: "user", Content: "recent"}
				}
				history[0].Content = "oldest-secret"
				var emit func(api.AssistantStreamEvent) error
				deltas := ""
				if stream {
					emit = func(e api.AssistantStreamEvent) error {
						if e.Type == "delta" {
							deltas += e.Payload.Content
						}
						return nil
					}
				}
				out, err := runAgentStream(t.Context(), aicapture.ResolvedProvider{Config: cfg, Client: server.Client()}, history, api.AssistantSendMessageRequest{Text: "查询"}, proposalTools{}, emit)
				if err != nil || len(out.Proposals) != 1 || out.Content == "" || !strings.Contains(out.Content, "尚未执行") || (stream && deltas != out.Content) {
					t.Fatalf("compatibility failed %+v %v deltas=%s", out, err, deltas)
				}
			})
		}
	}
}
