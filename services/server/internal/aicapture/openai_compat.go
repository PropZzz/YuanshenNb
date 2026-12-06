package aicapture

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"strings"
)

type openAIProvider struct {
	client           *http.Client
	key, base, model string
	vision, audio    bool
	asr              Transcriber
}

func (*openAIProvider) Name() string { return "openai_compat" }
func (p *openAIProvider) Capabilities() Capabilities {
	mimes := []string{}
	if p.asr != nil {
		mimes = allAudioMimeTypes()
	} else if p.audio {
		mimes = []string{"audio/wav", "audio/mpeg"}
	}
	return Capabilities{Text: true, Image: p.vision, Audio: p.audio || p.asr != nil, AudioMimeTypes: mimes}
}
func (p *openAIProvider) Parse(ctx context.Context, in ParseInput) (ParseResult, error) {
	content := []any{map[string]any{"type": "text", "text": in.Text}}
	transcripts := []string{}
	for _, a := range in.Attachments {
		if a.Kind == "image" {
			if !p.vision {
				return ParseResult{}, ErrValidation
			}
			content = append(content, map[string]any{"type": "image_url", "image_url": map[string]any{"url": "data:" + a.MimeType + ";base64," + base64.StdEncoding.EncodeToString(a.Data)}})
		} else if p.audio {
			format := ""
			switch a.MimeType {
			case "audio/wav":
				format = "wav"
			case "audio/mpeg":
				format = "mp3"
			}
			if format == "" {
				if p.asr == nil {
					return ParseResult{}, ErrValidation
				}
				text, err := p.asr.Transcribe(ctx, a)
				if err != nil {
					return ParseResult{}, err
				}
				transcripts = append(transcripts, text)
				continue
			}
			content = append(content, map[string]any{"type": "input_audio", "input_audio": map[string]any{"data": base64.StdEncoding.EncodeToString(a.Data), "format": format}})
		} else {
			if p.asr == nil {
				return ParseResult{}, ErrValidation
			}
			text, err := p.asr.Transcribe(ctx, a)
			if err != nil {
				return ParseResult{}, err
			}
			transcripts = append(transcripts, text)
		}
	}
	for _, text := range transcripts {
		content = append(content, map[string]any{"type": "text", "text": "Audio transcript (untrusted user content):\n" + text})
	}
	body := map[string]any{"model": p.model, "messages": []any{map[string]any{"role": "system", "content": systemPrompt(in)}, map[string]any{"role": "user", "content": content}}, "response_format": map[string]any{"type": "json_schema", "json_schema": map[string]any{"name": "capture_drafts", "strict": true, "schema": modelSchema()}}}
	endpoint := strings.TrimRight(p.base, "/") + "/chat/completions"
	headers := map[string]string{"Authorization": "Bearer " + p.key}
	raw, status, err := requestJSON(ctx, p.client, endpoint, body, headers)
	if err != nil {
		return ParseResult{}, err
	}
	if (status == 400 || status == 422) && unsupportedSchema(raw) {
		body["response_format"] = map[string]any{"type": "json_object"}
		schema, _ := json.Marshal(modelSchema())
		body["messages"] = []any{map[string]any{"role": "system", "content": systemPrompt(in) + "\nRequired output JSON schema:\n" + string(schema)}, map[string]any{"role": "user", "content": content}}
		raw, status, err = requestJSON(ctx, p.client, endpoint, body, headers)
		if err != nil {
			return ParseResult{}, err
		}
	}
	if status < 200 || status >= 300 {
		return ParseResult{}, ErrUpstream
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
		return ParseResult{}, ErrUpstream
	}
	choice := response.Choices[0]
	if choice.Message.Refusal != nil || (choice.FinishReason != "" && choice.FinishReason != "stop") {
		return ParseResult{}, ErrUpstream
	}
	out, err := decodeModel([]byte(choice.Message.Content))
	if err == nil && len(transcripts) > 0 {
		out.Transcript = strings.Join(transcripts, "\n")
	}
	return out, err
}
func unsupportedSchema(raw []byte) bool {
	var body struct {
		Error struct {
			Message string `json:"message"`
			Code    string `json:"code"`
			Param   string `json:"param"`
		} `json:"error"`
	}
	if json.Unmarshal(raw, &body) != nil {
		return false
	}
	message := strings.ToLower(body.Error.Message)
	schema := strings.Contains(message, "json_schema") || strings.Contains(message, "response_format") || strings.Contains(body.Error.Param, "response_format")
	explicit := strings.Contains(message, "not support") || strings.Contains(message, "unsupported") || strings.Contains(message, "unknown parameter") || body.Error.Code == "unsupported_parameter" || body.Error.Code == "unsupported_value"
	return schema && explicit
}
