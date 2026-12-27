package aicapture

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/shixu-app/server/internal/config"
)

type staticTextProvider struct{}

func (staticTextProvider) Name() string               { return "test" }
func (staticTextProvider) Capabilities() Capabilities { return Capabilities{Text: true} }
func (staticTextProvider) Parse(context.Context, ParseInput) (ParseResult, error) {
	return ParseResult{}, ErrDisabled
}

func TestCompleteJSON_DisabledWhenProviderMissing(t *testing.T) {
	_, err := CompleteJSON(context.Background(), ResolvedProvider{}, "sys", "usr", "demo", map[string]any{"type": "object"}, 0.2)
	if !errors.Is(err, ErrDisabled) {
		t.Fatalf("expected ErrDisabled, got %v", err)
	}
}

func TestCompleteJSON_GeminiStripsCodeFenceAndValidatesJSON(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("x-goog-api-key") != "gem-key" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		if !strings.Contains(r.URL.Path, "/v1beta/models/gemini-2.5-flash:generateContent") {
			t.Errorf("unexpected path %s", r.URL.Path)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"candidates":[{"content":{"parts":[{"text":"` + "```json\\n{\\\"headline\\\":\\\"先休息再攻坚\\\"}\\n```" + `"}]},"finishReason":"STOP"}]}`))
	}))
	defer srv.Close()

	res, err := CompleteJSON(context.Background(), ResolvedProvider{
		Config: config.Config{
			AIProvider:      "gemini",
			AIGeminiAPIKey:  "gem-key",
			AIGeminiBaseURL: srv.URL,
			AIGeminiModel:   "gemini-2.5-flash",
		},
		Client:       srv.Client(),
		Provider:     staticTextProvider{},
		ConfigSource: "user_profile",
	}, "sys", "usr", "rescue_ai", map[string]any{"type": "object", "properties": map[string]any{"headline": map[string]any{"type": "string"}}, "required": []string{"headline"}}, 0.2)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	var out struct{ Headline string }
	if err := json.Unmarshal(res.RawJSON, &out); err != nil || out.Headline != "先休息再攻坚" {
		t.Fatalf("unexpected json %s err=%v", string(res.RawJSON), err)
	}
	if res.Model != "gemini-2.5-flash" || res.Provider != "gemini" || res.ConfigSource != "user_profile" {
		t.Fatalf("unexpected metadata %+v", res)
	}
}

func TestCompleteJSON_OpenAIFallbackAndDuplicateKeyRejection(t *testing.T) {
	calls := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls++
		w.Header().Set("Content-Type", "application/json")
		if calls == 1 {
			w.WriteHeader(http.StatusBadRequest)
			_, _ = w.Write([]byte(`{"error":{"message":"response_format json_schema is not supported","code":"unsupported_parameter"}}`))
			return
		}
		if calls == 2 {
			_, _ = w.Write([]byte(`{"choices":[{"message":{"content":"{\"ok\":true}"},"finish_reason":"stop"}]}`))
			return
		}
		_, _ = w.Write([]byte(`{"choices":[{"message":{"content":"{\"ok\":true,\"ok\":false}"},"finish_reason":"stop"}]}`))
	}))
	defer srv.Close()

	resolved := ResolvedProvider{
		Config: config.Config{
			AIProvider:      "openai_compat",
			AIOpenAIAPIKey:  "sk-test",
			AIOpenAIBaseURL: srv.URL,
			AIOpenAIModel:   "gpt-test",
		},
		Client:       srv.Client(),
		Provider:     staticTextProvider{},
		ConfigSource: "system_default",
	}
	res, err := CompleteJSON(context.Background(), resolved, "sys", "usr", "schema_test", map[string]any{"type": "object", "properties": map[string]any{"ok": map[string]any{"type": "boolean"}}, "required": []string{"ok"}}, 0.2)
	if err != nil || calls != 2 || string(res.RawJSON) != `{"ok":true}` {
		t.Fatalf("fallback failed calls=%d err=%v raw=%s", calls, err, string(res.RawJSON))
	}
	if _, err := CompleteJSON(context.Background(), resolved, "sys", "usr", "schema_test", map[string]any{"type": "object"}, 0.2); !errors.Is(err, ErrUpstream) {
		t.Fatalf("expected duplicate keys rejected with ErrUpstream, got %v", err)
	}
}
