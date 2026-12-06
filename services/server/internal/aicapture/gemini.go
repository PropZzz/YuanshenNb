package aicapture

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
)

type geminiProvider struct {
	client           *http.Client
	key, base, model string
}

func (*geminiProvider) Name() string { return "gemini" }
func (*geminiProvider) Capabilities() Capabilities {
	return Capabilities{Text: true, Image: true, Audio: true, AudioMimeTypes: allAudioMimeTypes()}
}
func (p *geminiProvider) Parse(ctx context.Context, in ParseInput) (ParseResult, error) {
	parts := []any{map[string]any{"text": in.Text}}
	for _, a := range in.Attachments {
		parts = append(parts, map[string]any{"inlineData": map[string]any{"mimeType": a.MimeType, "data": base64.StdEncoding.EncodeToString(a.Data)}})
	}
	body := map[string]any{"systemInstruction": map[string]any{"parts": []any{map[string]any{"text": systemPrompt(in)}}}, "contents": []any{map[string]any{"role": "user", "parts": parts}}, "generationConfig": map[string]any{"responseMimeType": "application/json", "responseSchema": geminiSchema(modelSchema()), "temperature": 0.1}}
	raw, status, err := requestJSON(ctx, p.client, strings.TrimRight(p.base, "/")+"/v1beta/models/"+url.PathEscape(p.model)+":generateContent", body, map[string]string{"x-goog-api-key": p.key})
	if err != nil {
		return ParseResult{}, err
	}
	if status < 200 || status >= 300 {
		return ParseResult{}, ErrUpstream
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
		return ParseResult{}, ErrUpstream
	}
	candidate := response.Candidates[0]
	if candidate.FinishReason != "" && candidate.FinishReason != "STOP" {
		return ParseResult{}, ErrUpstream
	}
	text := ""
	for _, part := range candidate.Content.Parts {
		text += part.Text
	}
	return decodeModel([]byte(text))
}
