package aicapture

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
)

// JSONCompletionResult carries a validated JSON object returned by the configured
// LLM provider along with honest provenance metadata.
type JSONCompletionResult struct {
	RawJSON      []byte
	Model        string
	Provider     string
	ConfigSource string
}

// CompleteJSON runs a single structured-JSON completion against either Gemini or
// an OpenAI-compatible provider, reusing the guarded HTTP client and schema
// conversion helpers from aicapture.
func CompleteJSON(
	ctx context.Context,
	resolved ResolvedProvider,
	systemPrompt, userPrompt, schemaName string,
	schema map[string]any,
	temperature float64,
) (JSONCompletionResult, error) {
	if resolved.Provider == nil || !resolved.Provider.Capabilities().Text || resolved.Client == nil {
		return JSONCompletionResult{}, ErrDisabled
	}
	cfg := resolved.Config
	if schemaName == "" {
		schemaName = "structured_response"
	}
	if temperature < 0 {
		temperature = 0
	}
	if temperature > 1 {
		temperature = 1
	}

	var text string
	var model string
	switch cfg.AIProvider {
	case "gemini":
		model = cfg.AIGeminiModel
		body := map[string]any{
			"systemInstruction": map[string]any{
				"parts": []any{map[string]any{"text": systemPrompt}},
			},
			"contents": []any{
				map[string]any{
					"role":  "user",
					"parts": []any{map[string]any{"text": userPrompt}},
				},
			},
			"generationConfig": map[string]any{
				"responseMimeType": "application/json",
				"responseSchema":   geminiSchema(schema),
				"temperature":      temperature,
			},
		}
		endpoint := strings.TrimRight(cfg.AIGeminiBaseURL, "/") + "/v1beta/models/" + url.PathEscape(cfg.AIGeminiModel) + ":generateContent"
		raw, status, err := requestJSON(ctx, resolved.Client, endpoint, body, map[string]string{"x-goog-api-key": cfg.AIGeminiAPIKey})
		if err != nil {
			return JSONCompletionResult{}, err
		}
		if status < 200 || status >= 300 {
			return JSONCompletionResult{}, ErrUpstream
		}
		var response struct {
			Candidates []struct {
				Content struct {
					Parts []struct {
						Text string `json:"text"`
					} `json:"parts"`
				} `json:"content"`
				FinishReason string `json:"finishReason"`
			} `json:"candidates"`
		}
		if json.Unmarshal(raw, &response) != nil || len(response.Candidates) != 1 {
			return JSONCompletionResult{}, ErrUpstream
		}
		candidate := response.Candidates[0]
		if candidate.FinishReason != "" && candidate.FinishReason != "STOP" {
			return JSONCompletionResult{}, ErrUpstream
		}
		for _, part := range candidate.Content.Parts {
			text += part.Text
		}

	case "openai_compat":
		model = cfg.AIOpenAIModel
		endpoint := strings.TrimRight(cfg.AIOpenAIBaseURL, "/") + "/chat/completions"
		headers := map[string]string{"Authorization": "Bearer " + cfg.AIOpenAIAPIKey}
		body := map[string]any{
			"model":       cfg.AIOpenAIModel,
			"temperature": temperature,
			"messages": []any{
				map[string]any{"role": "system", "content": systemPrompt},
				map[string]any{"role": "user", "content": userPrompt},
			},
			"response_format": map[string]any{
				"type": "json_schema",
				"json_schema": map[string]any{
					"name":   schemaName,
					"strict": true,
					"schema": schema,
				},
			},
		}
		raw, status, err := requestJSON(ctx, resolved.Client, endpoint, body, headers)
		if err != nil {
			return JSONCompletionResult{}, err
		}
		if (status == http.StatusBadRequest || status == http.StatusUnprocessableEntity) && unsupportedSchema(raw) {
			schemaJSON, _ := json.Marshal(schema)
			body["response_format"] = map[string]any{"type": "json_object"}
			body["messages"] = []any{
				map[string]any{"role": "system", "content": systemPrompt + "\nRequired output JSON schema:\n" + string(schemaJSON)},
				map[string]any{"role": "user", "content": userPrompt},
			}
			raw, status, err = requestJSON(ctx, resolved.Client, endpoint, body, headers)
			if err != nil {
				return JSONCompletionResult{}, err
			}
		}
		if status < 200 || status >= 300 {
			return JSONCompletionResult{}, ErrUpstream
		}
		var response struct {
			Choices []struct {
				Message struct {
					Content string  `json:"content"`
					Refusal *string `json:"refusal"`
				} `json:"message"`
				FinishReason string `json:"finish_reason"`
			} `json:"choices"`
		}
		if json.Unmarshal(raw, &response) != nil || len(response.Choices) != 1 {
			return JSONCompletionResult{}, ErrUpstream
		}
		choice := response.Choices[0]
		if choice.Message.Refusal != nil || (choice.FinishReason != "" && choice.FinishReason != "stop") {
			return JSONCompletionResult{}, ErrUpstream
		}
		text = choice.Message.Content

	default:
		return JSONCompletionResult{}, ErrDisabled
	}

	cleaned := stripJSONCodeFence(text)
	if len(cleaned) == 0 || !bytes.HasPrefix(cleaned, []byte("{")) || !json.Valid(cleaned) {
		return JSONCompletionResult{}, ErrUpstream
	}
	if err := rejectDuplicateKeys(cleaned); err != nil {
		return JSONCompletionResult{}, ErrUpstream
	}
	return JSONCompletionResult{
		RawJSON:      cleaned,
		Model:        model,
		Provider:     cfg.AIProvider,
		ConfigSource: resolved.ConfigSource,
	}, nil
}

func stripJSONCodeFence(raw string) []byte {
	s := strings.TrimSpace(raw)
	if strings.HasPrefix(s, "```") {
		if idx := strings.IndexByte(s, '\n'); idx >= 0 {
			s = s[idx+1:]
		} else {
			s = strings.TrimPrefix(s, "```")
		}
		if end := strings.LastIndex(s, "```"); end >= 0 {
			s = s[:end]
		}
		s = strings.TrimSpace(s)
	}
	return []byte(s)
}
