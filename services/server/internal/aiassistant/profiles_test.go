package aiassistant

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresProviderOwnerEncryptionActivationAndBlankKeyEdit(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user, other := uuid.New(), uuid.New()
	for _, id := range []uuid.UUID{user, other} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", id, id.String()+"@providers.test"); err != nil {
			t.Fatal(err)
		}
	}
	cfg := config.Load()
	cfg.AIProvider = "disabled"
	manager, err := NewProviderManager(pool, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	request := api.AIProviderConfigRequest{Name: "Personal", ProviderKind: "openai_compat", BaseURL: "https://api.example.com/v1", Model: "test-model", APIKey: "sk-private-provider-1234", Activate: true}
	first, err := manager.Create(ctx, user, request)
	if err != nil {
		t.Fatal(err)
	}
	if !first.IsActive || first.APIKeyMask != "sk-****1234" {
		t.Fatalf("invalid created profile: %+v", first)
	}
	var cipherBefore, nonceBefore []byte
	if err = pool.QueryRow(ctx, "SELECT api_key_ciphertext,api_key_nonce FROM user_ai_provider_configs WHERE id=$1 AND user_id=$2", first.ID, user).Scan(&cipherBefore, &nonceBefore); err != nil {
		t.Fatal(err)
	}
	if bytes.Contains(cipherBefore, []byte(request.APIKey)) {
		t.Fatal("plaintext key stored")
	}
	request.APIKey = ""
	request.Name = "Renamed"
	request.Activate = false
	updated, err := manager.Update(ctx, user, first.ID, request)
	if err != nil || updated.APIKeyMask != first.APIKeyMask {
		t.Fatalf("blank edit lost key: %v", err)
	}
	var cipherAfter, nonceAfter []byte
	if err = pool.QueryRow(ctx, "SELECT api_key_ciphertext,api_key_nonce FROM user_ai_provider_configs WHERE id=$1 AND user_id=$2", first.ID, user).Scan(&cipherAfter, &nonceAfter); err != nil || !bytes.Equal(cipherBefore, cipherAfter) || !bytes.Equal(nonceBefore, nonceAfter) {
		t.Fatalf("blank key overwrote ciphertext: %v", err)
	}
	resolved, err := manager.Resolve(ctx, user)
	if err != nil || resolved.Config.AIOpenAIAPIKey != "sk-private-provider-1234" || resolved.ConfigSource != "user_profile" || resolved.ActiveProfileID == nil || *resolved.ActiveProfileID != first.ID {
		t.Fatalf("bad active provider resolution: %v", err)
	}
	listed, err := manager.List(ctx, user)
	if err != nil {
		t.Fatal(err)
	}
	encoded, _ := json.Marshal(listed)
	if strings.Contains(string(encoded), "private-provider") {
		t.Fatal("list disclosed secret")
	}
	if _, err = manager.Update(ctx, other, first.ID, request); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-user update: %v", err)
	}
	if err = manager.Activate(ctx, other, first.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-user activate: %v", err)
	}
	if err = manager.Delete(ctx, other, first.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-user delete: %v", err)
	}
	if _, err = manager.Test(ctx, other, api.AIProviderTestRequest{ProviderID: &first.ID}); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross-user probe: %v", err)
	}
	request.APIKey = "sk-another-provider-5678"
	request.Name = "Second"
	second, err := manager.Create(ctx, user, request)
	if err != nil {
		t.Fatal(err)
	}
	var wg sync.WaitGroup
	errorsCh := make(chan error, 12)
	for i := range 12 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			id := first.ID
			if i%2 == 0 {
				id = second.ID
			}
			errorsCh <- manager.Activate(ctx, user, id)
		}()
	}
	wg.Wait()
	close(errorsCh)
	for err := range errorsCh {
		if err != nil {
			t.Fatal(err)
		}
	}
	var active int
	if err = pool.QueryRow(ctx, "SELECT COUNT(*) FROM user_ai_provider_configs WHERE user_id=$1 AND is_active", user).Scan(&active); err != nil || active != 1 {
		t.Fatalf("expected one active profile: %d %v", active, err)
	}
	if err = manager.UseSystemDefault(ctx, user); err != nil {
		t.Fatal(err)
	}
	resolved, err = manager.Resolve(ctx, user)
	if err != nil || resolved.ConfigSource != "none" || resolved.Provider.Capabilities().Text {
		t.Fatalf("disabled fallback failed: %v", err)
	}
	if err = manager.Delete(ctx, user, first.ID); err != nil {
		t.Fatal(err)
	}
	if err = manager.Delete(ctx, user, first.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("missing profile delete: %v", err)
	}
}

func TestProviderProbeUsesRealTinyRequestAndSanitizesErrors(t *testing.T) {
	secret := "sk-never-return-provider-secret"
	var fail atomic.Bool
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1/chat/completions" || r.Header.Get("Authorization") != "Bearer "+secret {
			t.Error("wrong probe request")
		}
		body, _ := io.ReadAll(r.Body)
		if len(body) > 1024 || !bytes.Contains(body, []byte("max_tokens")) {
			t.Error("probe is not lightweight")
		}
		if fail.Load() {
			w.WriteHeader(http.StatusUnauthorized)
			io.WriteString(w, secret)
			return
		}
		io.WriteString(w, `{"model":"actual-model","choices":[{"message":{"content":"OK"}}]}`)
	}))
	defer server.Close()
	cfg := config.Load()
	cfg.AIAllowPrivateURLs = true
	manager, err := NewProviderManager(nil, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	request := api.AIProviderTestRequest{Config: &api.AIProviderConfigRequest{Name: "Probe", ProviderKind: "openai_compat", BaseURL: server.URL + "/v1", Model: "test-model", APIKey: secret}}
	result, err := manager.Test(context.Background(), uuid.New(), request)
	if err != nil || !result.OK || result.ResolvedModel != "actual-model" || result.LatencyMs < 0 {
		t.Fatalf("probe failed: %+v %v", result, err)
	}
	fail.Store(true)
	result, err = manager.Test(context.Background(), uuid.New(), request)
	if err != nil || result.OK || result.ErrorMessage == "" || strings.Contains(result.ErrorMessage, secret) {
		t.Fatalf("unsafe failure: %+v %v", result, err)
	}
}

func TestPostgresSavedProviderProbeMergesEditsAndRetainsASRKey(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'test','unused')", user, user.String()+"@probe.test"); err != nil {
		t.Fatal(err)
	}
	var expectedModel atomic.Value
	expectedModel.Store("saved-model")
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer sk-owner-1234" {
			t.Error("saved key not merged")
		}
		var payload struct {
			Model string `json:"model"`
		}
		if json.NewDecoder(r.Body).Decode(&payload) != nil || payload.Model != expectedModel.Load().(string) {
			t.Error("edited model not sent")
		}
		io.WriteString(w, `{"choices":[{"message":{"content":"OK"}}]}`)
	}))
	defer server.Close()
	cfg := config.Load()
	cfg.AIAllowPrivateURLs = true
	cfg.AIProvider = "openai_compat"
	cfg.AIOpenAIAPIKey = "system-key"
	cfg.AIASRAPIKey = "system-asr-must-not-leak"
	manager, err := NewProviderManager(pool, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	request := api.AIProviderConfigRequest{Name: "Saved", ProviderKind: "openai_compat", BaseURL: server.URL, Model: "saved-model", APIKey: "sk-owner-1234", ASRBaseURL: server.URL + "/asr", ASRModel: "whisper-1", ASRAPIKey: "asr-owner-5678", Activate: true}
	profile, err := manager.Create(ctx, user, request)
	if err != nil {
		t.Fatal(err)
	}
	if result, err := manager.Test(ctx, user, api.AIProviderTestRequest{ProviderID: &profile.ID}); err != nil || !result.OK {
		t.Fatalf("saved probe: %+v %v", result, err)
	}
	request.APIKey = ""
	request.ASRAPIKey = ""
	request.Model = "edited-model"
	expectedModel.Store(request.Model)
	if result, err := manager.Test(ctx, user, api.AIProviderTestRequest{ProviderID: &profile.ID, Config: &request}); err != nil || !result.OK {
		t.Fatalf("edited probe: %+v %v", result, err)
	}
	resolved, err := manager.Resolve(ctx, user)
	if err != nil || resolved.Config.AIOpenAIModel != "saved-model" || resolved.Config.AIASRAPIKey != "asr-owner-5678" {
		t.Fatalf("probe changed saved profile or lost ASR: %v", err)
	}
	updated, err := manager.Update(ctx, user, profile.ID, request)
	if err != nil || updated.ASRAPIKeyMask != "asr****5678" {
		t.Fatalf("blank ASR edit lost saved key: %+v %v", updated, err)
	}
	if err = manager.UseSystemDefault(ctx, user); err != nil {
		t.Fatal(err)
	}
	resolved, err = manager.Resolve(ctx, user)
	if err != nil || resolved.ConfigSource != "system_default" || resolved.Config.AIOpenAIAPIKey != "system-key" || !resolved.SystemDefaultAvailable {
		t.Fatalf("system fallback: %v", err)
	}
}

func TestProviderProbeRateLimit(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		io.WriteString(w, `{"choices":[{"message":{"content":"OK"}}]}`)
	}))
	defer server.Close()
	cfg := config.Load()
	cfg.AIAllowPrivateURLs = true
	cfg.AIRateLimitPerMinute = 1
	manager, err := NewProviderManager(nil, cfg, nil)
	if err != nil {
		t.Fatal(err)
	}
	request := api.AIProviderTestRequest{Config: &api.AIProviderConfigRequest{Name: "Probe", ProviderKind: "openai_compat", BaseURL: server.URL, Model: "test-model", APIKey: "test-secret"}}
	user := uuid.New()
	if result, err := manager.Test(context.Background(), user, request); err != nil || !result.OK {
		t.Fatalf("first probe failed: %v", err)
	}
	if _, err = manager.Test(context.Background(), user, request); !errors.Is(err, aicapture.ErrRateLimited) {
		t.Fatalf("probe limit not enforced: %v", err)
	}
}

func TestCustomProviderProtocolsAndSafeDiagnostics(t *testing.T) {
	for _, kind := range []string{"openai_compat", "gemini"} {
		t.Run(kind, func(t *testing.T) {
			var status atomic.Int32
			status.Store(200)
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if kind == "gemini" {
					if r.URL.Path != "/v1beta/models/test:generateContent" || r.Header.Get("x-goog-api-key") != "test-token" || r.Header.Get("Authorization") != "" {
						t.Error("wrong Gemini protocol")
					}
				} else if r.URL.Path != "/v1/chat/completions" || r.Header.Get("Authorization") != "Bearer test-token" || r.Header.Get("x-goog-api-key") != "" {
					t.Error("wrong OpenAI protocol")
				}
				if code := int(status.Load()); code != 200 {
					w.WriteHeader(code)
					io.WriteString(w, "test-token")
					return
				}
				io.WriteString(w, "{\"choices\":[{}],\"candidates\":[{}]}")
			}))
			defer server.Close()
			manager, err := NewProviderManager(nil, config.Config{AIAllowPrivateURLs: true}, nil)
			if err != nil {
				t.Fatal(err)
			}
			path := "/v1/chat/completions/"
			if kind == "gemini" {
				path = "/v1beta/"
			}
			form := api.AIProviderConfigRequest{Name: "Custom", ProviderKind: kind, BaseURL: server.URL + path + "\u200b", Model: "test\u200b", APIKey: "test-token\u00a0\u200b"}
			user := uuid.New()
			for _, code := range []int{200, 401, 403, 404} {
				status.Store(int32(code))
				out, err := manager.Test(context.Background(), user, api.AIProviderTestRequest{Config: &form})
				if err != nil || out.OK != (code == 200) || strings.Contains(out.ErrorMessage, "test-token") || (code != 200 && !strings.Contains(out.ErrorMessage, strconv.Itoa(code))) {
					t.Fatalf("status %d: %+v %v", code, out, err)
				}
			}
			saved, err := manager.prepare(form, nil)
			if err != nil {
				t.Fatal(err)
			}
			form.BaseURL = "https://different.example.com"
			form.APIKey = ""
			if _, err = manager.prepare(form, &saved); !errors.Is(err, ErrValidation) {
				t.Fatal("old key must not follow a new destination")
			}
		})
	}
}
