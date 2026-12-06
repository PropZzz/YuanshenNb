// Package aicapture parses ephemeral user media into read-only calendar drafts.
package aicapture

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
)

var (
	ErrDisabled    = errors.New("AI capture disabled")
	ErrValidation  = errors.New("invalid capture input")
	ErrRateLimited = errors.New("capture rate limit exceeded")
	ErrUpstream    = errors.New("AI provider failed")
	ErrTimeout     = errors.New("AI provider timed out")
	ErrPayload     = errors.New("capture attachment exceeds limit")
)

type Capabilities struct {
	Text, Image, Audio bool
	AudioMimeTypes     []string
}

func allAudioMimeTypes() []string {
	return []string{"audio/mp4", "audio/m4a", "audio/mpeg", "audio/webm", "audio/ogg", "audio/wav"}
}

type Attachment struct {
	Kind, MimeType string
	Data           []byte
}
type ParseInput struct {
	Text           string
	Attachments    []Attachment
	ClientNow      time.Time
	Timezone       string
	PreviousDrafts []RawDraft
}

// RawDraft deliberately has no conflicts, energy or suggested-action properties.
type RawDraft struct {
	Title           string                    `json:"title"`
	Notes           string                    `json:"notes"`
	Category        api.ScheduleCategory      `json:"category"`
	CognitiveLoad   api.CognitiveLoad         `json:"cognitiveLoad"`
	Flexibility     api.Flexibility           `json:"flexibility"`
	StartAt         time.Time                 `json:"startAt"`
	EndAt           time.Time                 `json:"endAt"`
	DeadlineAt      *time.Time                `json:"deadlineAt"`
	ReminderMinutes *int                      `json:"reminderMinutes"`
	Presentation    *api.SchedulePresentation `json:"presentation"`
	MissingFields   []string                  `json:"missingFields"`
}
type ParseResult struct {
	Transcript string     `json:"transcript"`
	Drafts     []RawDraft `json:"drafts"`
	Warnings   []string   `json:"warnings"`
}
type Provider interface {
	Name() string
	Capabilities() Capabilities
	Parse(context.Context, ParseInput) (ParseResult, error)
}
type Transcriber interface {
	Transcribe(context.Context, Attachment) (string, error)
}
type disabledProvider struct{}

func (disabledProvider) Name() string               { return "disabled" }
func (disabledProvider) Capabilities() Capabilities { return Capabilities{} }
func (disabledProvider) Parse(context.Context, ParseInput) (ParseResult, error) {
	return ParseResult{}, ErrDisabled
}

func NewProvider(c config.Config, client *http.Client) Provider {
	if client == nil {
		client = NewGuardedHTTPClient(c.AITimeout, c.AIAllowPrivateURLs && !strings.EqualFold(c.AppEnv, "production"))
	}
	safeClient := *client
	safeClient.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	client = &safeClient
	switch c.AIProvider {
	case "gemini":
		if c.AIGeminiAPIKey != "" {
			return &geminiProvider{client: client, key: c.AIGeminiAPIKey, base: c.AIGeminiBaseURL, model: c.AIGeminiModel}
		}
	case "openai_compat":
		if c.AIOpenAIAPIKey != "" {
			var asr Transcriber
			if c.AIASRAPIKey != "" {
				asr = &asrTranscriber{client: client, key: c.AIASRAPIKey, base: c.AIASRBaseURL, model: c.AIASRModel}
			}
			return &openAIProvider{client: client, key: c.AIOpenAIAPIKey, base: c.AIOpenAIBaseURL, model: c.AIOpenAIModel, vision: c.AIOpenAISupportsVision, audio: c.AIOpenAISupportsAudio, asr: asr}
		}
	}
	return disabledProvider{}
}

const maxProviderResponseBytes = 2 << 20

func requestJSON(ctx context.Context, client *http.Client, url string, body any, headers map[string]string) ([]byte, int, error) {
	raw, err := json.Marshal(body)
	if err != nil {
		return nil, 0, ErrUpstream
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, bytes.NewReader(raw))
	if err != nil {
		return nil, 0, ErrUpstream
	}
	req.Header.Set("Content-Type", "application/json")
	for key, value := range headers {
		req.Header.Set(key, value)
	}
	return perform(client, req)
}
func perform(client *http.Client, req *http.Request) ([]byte, int, error) {
	resp, err := client.Do(req)
	if err != nil {
		if errors.Is(err, context.DeadlineExceeded) {
			return nil, 0, ErrTimeout
		}
		return nil, 0, ErrUpstream
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxProviderResponseBytes+1))
	if err != nil || len(raw) > maxProviderResponseBytes {
		return nil, resp.StatusCode, ErrUpstream
	}
	return raw, resp.StatusCode, nil
}
func decodeModel(raw []byte) (ParseResult, error) {
	var out ParseResult
	if err := rejectDuplicateKeys(raw); err != nil {
		return out, ErrUpstream
	}
	if err := validateModelShape(raw); err != nil {
		return out, ErrUpstream
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&out); err != nil {
		return out, ErrUpstream
	}
	var extra any
	if dec.Decode(&extra) != io.EOF || len(out.Drafts) == 0 || len(out.Drafts) > 20 {
		return out, ErrUpstream
	}
	if len(out.Transcript) > 24000 || len(out.Warnings) > 20 {
		return out, ErrUpstream
	}
	for i := range out.Drafts {
		draft := &out.Drafts[i]
		if draft.EndAt.IsZero() && !draft.StartAt.IsZero() {
			minutes := 30
			switch draft.Category {
			case "meeting":
				minutes = 60
			case "deep_work":
				minutes = 90
			}
			draft.EndAt = draft.StartAt.Add(time.Duration(minutes) * time.Minute)
			if !slices.Contains(draft.MissingFields, "endAt") {
				draft.MissingFields = append(draft.MissingFields, "endAt")
			}
		}
		if draft.ReminderMinutes == nil {
			v := 10
			draft.ReminderMinutes = &v
			if !slices.Contains(draft.MissingFields, "reminderMinutes") {
				draft.MissingFields = append(draft.MissingFields, "reminderMinutes")
			}
		}
		if validateDraft(*draft) != nil {
			return out, ErrUpstream
		}
	}
	if out.Warnings == nil {
		out.Warnings = []string{}
	}
	return out, nil
}

func validateModelShape(raw []byte) error {
	var root map[string]json.RawMessage
	if json.Unmarshal(raw, &root) != nil {
		return ErrUpstream
	}
	for _, key := range []string{"transcript", "drafts", "warnings"} {
		if _, ok := root[key]; !ok || bytes.Equal(bytes.TrimSpace(root[key]), []byte("null")) {
			return ErrUpstream
		}
	}
	var drafts []map[string]json.RawMessage
	if json.Unmarshal(root["drafts"], &drafts) != nil {
		return ErrUpstream
	}
	for _, draft := range drafts {
		for _, key := range []string{"title", "notes", "category", "cognitiveLoad", "flexibility", "startAt", "endAt", "deadlineAt", "reminderMinutes", "presentation", "missingFields"} {
			value, ok := draft[key]
			if !ok {
				return ErrUpstream
			}
			if key != "endAt" && key != "deadlineAt" && key != "reminderMinutes" && key != "presentation" && bytes.Equal(bytes.TrimSpace(value), []byte("null")) {
				return ErrUpstream
			}
		}
		if !bytes.Equal(bytes.TrimSpace(draft["presentation"]), []byte("null")) {
			var presentation map[string]json.RawMessage
			if json.Unmarshal(draft["presentation"], &presentation) != nil {
				return ErrUpstream
			}
			if len(presentation) != 1 || presentation["attributeTag"] == nil {
				return ErrUpstream
			}
		}
	}
	return nil
}
func rejectDuplicateKeys(raw []byte) error {
	d := json.NewDecoder(bytes.NewReader(raw))
	var walk func() error
	walk = func() error {
		tok, err := d.Token()
		if err != nil {
			return err
		}
		delim, ok := tok.(json.Delim)
		if !ok {
			return nil
		}
		switch delim {
		case '{':
			keys := map[string]bool{}
			for d.More() {
				key, e := d.Token()
				if e != nil {
					return e
				}
				s, ok := key.(string)
				if !ok || keys[s] {
					return fmt.Errorf("duplicate key")
				}
				keys[s] = true
				if e = walk(); e != nil {
					return e
				}
			}
		case '[':
			for d.More() {
				if err = walk(); err != nil {
					return err
				}
			}
		default:
			return ErrUpstream
		}
		_, err = d.Token()
		return err
	}
	if err := walk(); err != nil {
		return err
	}
	if _, err := d.Token(); err != io.EOF {
		return ErrUpstream
	}
	return nil
}
