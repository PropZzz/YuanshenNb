package aicapture

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strings"
	"testing"
	"time"

	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
)

const validModelJSON = `{"transcript":"明天开会","drafts":[{"title":"Meeting","notes":"","category":"meeting","cognitiveLoad":"medium","flexibility":"hard_locked","startAt":"2026-12-07T09:00:00+08:00","endAt":"2026-12-07T10:00:00+08:00","deadlineAt":null,"reminderMinutes":10,"presentation":{"attributeTag":"meeting"},"missingFields":[]}],"warnings":[]}`

func TestGeminiWireAndStrictDecode(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1beta/models/gemini-2.5-flash:generateContent" || r.Header.Get("x-goog-api-key") != "secret" {
			t.Errorf("unexpected Gemini request %s", r.URL)
		}
		var body map[string]any
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Error(err)
		}
		raw, _ := json.Marshal(body)
		for _, want := range []string{"inlineData", "image/jpeg", "audio/wav", "responseSchema", "application/json", "Sunday", "Asia/Shanghai"} {
			if !strings.Contains(string(raw), want) {
				t.Errorf("missing %s", want)
			}
		}
		json.NewEncoder(w).Encode(map[string]any{"candidates": []any{map[string]any{"content": map[string]any{"parts": []any{map[string]any{"text": validModelJSON}}}}}})
	}))
	defer ts.Close()
	cfg := config.Load()
	cfg.AIProvider = "gemini"
	cfg.AIGeminiAPIKey = "secret"
	cfg.AIGeminiBaseURL = ts.URL
	p := NewProvider(cfg, ts.Client())
	out, err := p.Parse(context.Background(), ParseInput{Text: "meeting", ClientNow: time.Date(2026, 12, 6, 0, 0, 0, 0, time.UTC), Timezone: "Asia/Shanghai", Attachments: []Attachment{{Kind: "image", MimeType: "image/jpeg", Data: []byte("image")}, {Kind: "audio", MimeType: "audio/wav", Data: []byte("audio")}}})
	if err != nil || len(out.Drafts) != 1 {
		t.Fatalf("parse failed %+v %v", out, err)
	}
	for _, bad := range []string{strings.Replace(validModelJSON, `"medium"`, `"bogus"`, 1), strings.Replace(validModelJSON, `"title":"Meeting"`, `"title":"Meeting","conflicts":[]`, 1), validModelJSON + ` {}`} {
		if _, err := decodeModel([]byte(bad)); err == nil {
			t.Fatalf("accepted invalid model output %s", bad)
		}
	}
}

func TestOpenAIASRSchemaFallbackAndVision(t *testing.T) {
	calls := 0
	asrCalls := 0
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/v1/audio/transcriptions" {
			asrCalls++
			if r.Header.Get("Authorization") != "Bearer asr-secret" {
				t.Error("ASR auth missing")
			}
			if mt, _, _ := mime.ParseMediaType(r.Header.Get("Content-Type")); mt != "multipart/form-data" {
				t.Error("ASR multipart missing")
			}
			reader, err := r.MultipartReader()
			if err != nil {
				t.Error(err)
				return
			}
			values := map[string]string{}
			for {
				part, e := reader.NextPart()
				if e == io.EOF {
					break
				}
				if e != nil {
					t.Error(e)
					break
				}
				data, _ := io.ReadAll(part)
				values[part.FormName()] = string(data)
				if part.FormName() == "file" && (part.FileName() != "capture.webm" || part.Header.Get("Content-Type") != "audio/webm") {
					t.Error("wrong ASR media container")
				}
			}
			if values["model"] != "whisper-1" || values["file"] != "audio-memory" {
				t.Errorf("wrong ASR upload %+v", values)
			}
			io.WriteString(w, `{"text":"明天上午九点开会"}`)
			return
		}
		if r.URL.Path != "/v1/chat/completions" || r.Header.Get("Authorization") != "Bearer llm-secret" {
			t.Errorf("wrong OpenAI endpoint %s", r.URL)
		}
		calls++
		raw, _ := io.ReadAll(r.Body)
		if !strings.Contains(string(raw), "data:image/jpeg;base64,") || !strings.Contains(string(raw), "明天上午九点开会") {
			t.Error("multimodal input missing")
		}
		if calls == 1 {
			if !strings.Contains(string(raw), `"type":"json_schema"`) {
				t.Error("schema absent")
			}
			w.WriteHeader(400)
			io.WriteString(w, `{"error":{"message":"response_format json_schema is not supported","param":"response_format","code":"unsupported_value"}}`)
			return
		}
		if !strings.Contains(string(raw), `"type":"json_object"`) {
			t.Error("fallback absent")
		}
		if !strings.Contains(string(raw), "Required output JSON schema") || !strings.Contains(string(raw), "additionalProperties") {
			t.Error("json_object fallback lost its output schema prompt")
		}
		json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"content": validModelJSON}, "finish_reason": "stop"}}})
	}))
	defer ts.Close()
	cfg := config.Load()
	cfg.AIProvider = "openai_compat"
	cfg.AIOpenAIAPIKey = "llm-secret"
	cfg.AIOpenAIBaseURL = ts.URL + "/v1"
	cfg.AIASRAPIKey = "asr-secret"
	cfg.AIASRBaseURL = ts.URL + "/v1"
	provider := NewProvider(cfg, ts.Client())
	input := ParseInput{Text: "please parse", ClientNow: time.Now(), Timezone: "UTC", Attachments: []Attachment{{Kind: "image", MimeType: "image/jpeg", Data: []byte("image-memory")}, {Kind: "audio", MimeType: "audio/webm", Data: []byte("audio-memory")}}}
	out, err := provider.Parse(context.Background(), input)
	if err != nil || len(out.Drafts) != 1 || out.Transcript != "明天上午九点开会" || calls != 2 || asrCalls != 1 {
		t.Fatalf("OpenAI ASR/fallback failed %+v %v calls%d asr%d", out, err, calls, asrCalls)
	}
}

func TestOpenAINativeAudioAndNonSchemaErrorsNeverRetry(t *testing.T) {
	for _, tc := range []struct {
		name, message string
		status        int
	}{{"native", "", 200}, {"auth", "invalid API key", 401}, {"rate", "rate limit exceeded", 429}, {"bad-schema", "json_schema has an invalid property", 400}, {"ambiguous400", "invalid image", 400}} {
		t.Run(tc.name, func(t *testing.T) {
			calls := 0
			ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				calls++
				raw, _ := io.ReadAll(r.Body)
				if !strings.Contains(string(raw), "input_audio") || !strings.Contains(string(raw), `"format":"wav"`) {
					t.Error("native WAV input missing")
				}
				w.WriteHeader(tc.status)
				if tc.status == 200 {
					json.NewEncoder(w).Encode(map[string]any{"choices": []any{map[string]any{"message": map[string]any{"content": validModelJSON}}}})
				} else {
					json.NewEncoder(w).Encode(map[string]any{"error": map[string]any{"message": tc.message}})
				}
			}))
			defer ts.Close()
			cfg := config.Load()
			cfg.AIProvider = "openai_compat"
			cfg.AIOpenAIAPIKey = "key"
			cfg.AIOpenAIBaseURL = ts.URL
			cfg.AIOpenAISupportsAudio = true
			p := NewProvider(cfg, ts.Client())
			_, err := p.Parse(context.Background(), ParseInput{Timezone: "UTC", ClientNow: time.Now(), Attachments: []Attachment{{Kind: "audio", MimeType: "audio/wav", Data: []byte("wav")}}})
			if calls != 1 || (tc.status != 200 && !errors.Is(err, ErrUpstream)) || (tc.status == 200 && err != nil) {
				t.Fatalf("unexpected calls%d error%v", calls, err)
			}
		})
	}
}

func TestProviderTimeoutAndDisabledCapabilities(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		select {
		case <-r.Context().Done():
		case <-time.After(100 * time.Millisecond):
		}
	}))
	defer ts.Close()
	cfg := config.Load()
	cfg.AIProvider = "gemini"
	cfg.AIGeminiBaseURL = ts.URL
	cfg.AIGeminiAPIKey = "key"
	p := NewProvider(cfg, ts.Client())
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Millisecond)
	defer cancel()
	if _, err := p.Parse(ctx, ParseInput{Timezone: "UTC", ClientNow: time.Now()}); !errors.Is(err, ErrTimeout) {
		t.Fatalf("timeout not mapped: %v", err)
	}
	cfg.AIGeminiAPIKey = ""
	if NewProvider(cfg, nil).Capabilities().Text {
		t.Fatal("missing key fabricated enabled provider")
	}
	cfg.AIProvider = "openai_compat"
	cfg.AIOpenAIAPIKey = "key"
	cfg.AIOpenAISupportsAudio = false
	cfg.AIASRAPIKey = ""
	if NewProvider(cfg, nil).Capabilities().Audio {
		t.Fatal("no native audio or ASR advertised audio")
	}
}

func TestModelRequiredFieldsAndDefaultDuration(t *testing.T) {
	for _, bad := range []string{strings.Replace(validModelJSON, `"missingFields":[]`, `"missingFields":null`, 1), strings.Replace(validModelJSON, `"notes":"",`, "", 1), strings.Replace(validModelJSON, `"transcript":"明天开会",`, "", 1), strings.Replace(validModelJSON, `"warnings":[]`, `"warnings":null`, 1), strings.Replace(validModelJSON, `"attributeTag":"meeting"`, `"attributeTag":"meeting","goalId":"invented"`, 1)} {
		if _, err := decodeModel([]byte(bad)); err == nil {
			t.Fatalf("accepted missing/invalid schema field %s", bad)
		}
	}
	raw := strings.Replace(validModelJSON, `"endAt":"2026-12-07T10:00:00+08:00"`, `"endAt":null`, 1)
	out, err := decodeModel([]byte(raw))
	if err != nil {
		t.Fatal(err)
	}
	if out.Drafts[0].EndAt.Sub(out.Drafts[0].StartAt) != time.Hour || len(out.Drafts[0].MissingFields) == 0 || out.Drafts[0].MissingFields[0] != "endAt" {
		t.Fatalf("duration default not marked %+v", out)
	}
}

func TestAudioCapabilitiesDescribeActualContainers(t *testing.T) {
	for _, tc := range []struct {
		name, provider, key string
		native, asr         bool
		want                []string
	}{
		{name: "disabled", provider: "disabled", want: []string{}},
		{name: "missing-key", provider: "gemini", want: []string{}},
		{name: "gemini", provider: "gemini", key: "key", want: allAudioMimeTypes()},
		{name: "text-only", provider: "openai_compat", key: "key", want: []string{}},
		{name: "native-only", provider: "openai_compat", key: "key", native: true, want: []string{"audio/wav", "audio/mpeg"}},
		{name: "asr", provider: "openai_compat", key: "key", asr: true, want: allAudioMimeTypes()},
	} {
		t.Run(tc.name, func(t *testing.T) {
			cfg := config.Load()
			cfg.AIProvider = tc.provider
			cfg.AIGeminiAPIKey = tc.key
			cfg.AIOpenAIAPIKey = tc.key
			cfg.AIOpenAISupportsAudio = tc.native
			cfg.AIASRAPIKey = ""
			if tc.asr {
				cfg.AIASRAPIKey = "asr"
			}
			p := NewProvider(cfg, nil)
			got := NewService(nil, p, time.Second, 12).Capabilities()
			if !reflect.DeepEqual(got.SupportedAudioMimeTypes, tc.want) || got.SupportsAudio != (len(tc.want) > 0) {
				t.Fatalf("dishonest capability %+v", got)
			}
			if tc.name == "native-only" {
				req := validInput()
				req.Attachments = []api.CaptureAttachment{{Kind: "audio", MimeType: "audio/webm", DataBase64: "AA=="}}
				if _, _, err := validateInput(req, p.Capabilities()); !errors.Is(err, ErrValidation) {
					t.Fatal("WebM accepted without ASR")
				}
			}
		})
	}
}
