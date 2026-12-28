package aiassistant

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/config"
)

type ProviderManager struct {
	publisher    EventPublisher
	pool         *pgxpool.Pool
	config       config.Config
	cipher       *KeyCipher
	client       *http.Client
	allowPrivate bool
	probeRate    int
	probeMu      sync.Mutex
	probeBuckets map[uuid.UUID]assistantBucket
}

func NewProviderManager(pool *pgxpool.Pool, cfg config.Config, client *http.Client) (*ProviderManager, error) {
	if cfg.AITimeout <= 0 {
		cfg.AITimeout = 20 * time.Second
	}
	if cfg.AIRateLimitPerMinute <= 0 {
		cfg.AIRateLimitPerMinute = 12
	}
	encoded := cfg.AIConfigEncryptionKey
	if encoded == "" && !strings.EqualFold(cfg.AppEnv, "production") {
		encoded = config.DefaultAIConfigEncryptionKey
	}
	cipher, err := NewKeyCipher(encoded)
	if err != nil {
		return nil, err
	}
	allowPrivate := cfg.AIAllowPrivateURLs && !strings.EqualFold(cfg.AppEnv, "production")
	if client == nil {
		client = aicapture.NewGuardedHTTPClient(cfg.AITimeout, allowPrivate)
	} else {
		copy := *client
		copy.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
		client = &copy
	}
	return &ProviderManager{pool: pool, config: cfg, cipher: cipher, client: client, allowPrivate: allowPrivate, probeRate: cfg.AIRateLimitPerMinute, probeBuckets: map[uuid.UUID]assistantBucket{}}, nil
}

func (m *ProviderManager) allowProbe(user uuid.UUID) bool {
	m.probeMu.Lock()
	defer m.probeMu.Unlock()
	now := time.Now()
	for id, bucket := range m.probeBuckets {
		if now.Sub(bucket.at) > time.Minute {
			delete(m.probeBuckets, id)
		}
	}
	bucket, exists := m.probeBuckets[user]
	if !exists {
		bucket = assistantBucket{tokens: float64(m.probeRate), at: now}
	}
	bucket.tokens = min(float64(m.probeRate), bucket.tokens+now.Sub(bucket.at).Minutes()*float64(m.probeRate))
	bucket.at = now
	allowed := bucket.tokens >= 1
	if allowed {
		bucket.tokens--
	}
	m.probeBuckets[user] = bucket
	return allowed
}

type storedProvider struct {
	api.AIProviderConfigDTO
	keyCipher, keyNonce, asrCipher, asrNonce []byte
}

const providerColumns = "id,name,is_active,provider_kind,base_url,model,api_key_mask,supports_vision,supports_audio,asr_base_url,asr_model,asr_api_key_mask,created_at,updated_at,api_key_ciphertext,api_key_nonce,asr_api_key_ciphertext,asr_api_key_nonce"

func scanProvider(row pgx.Row) (storedProvider, error) {
	var p storedProvider
	err := row.Scan(&p.ID, &p.Name, &p.IsActive, &p.ProviderKind, &p.BaseURL, &p.Model, &p.APIKeyMask, &p.SupportsVision, &p.SupportsAudio, &p.ASRBaseURL, &p.ASRModel, &p.ASRAPIKeyMask, &p.CreatedAt, &p.UpdatedAt, &p.keyCipher, &p.keyNonce, &p.asrCipher, &p.asrNonce)
	if errors.Is(err, pgx.ErrNoRows) {
		return p, ErrNotFound
	}
	return p, err
}

func (m *ProviderManager) List(ctx context.Context, user uuid.UUID) (api.AIProviderListResponse, error) {
	out := api.AIProviderListResponse{Items: []api.AIProviderConfigDTO{}, SystemDefaultAvailable: m.systemAvailable(), ConfigSource: "none"}
	if out.SystemDefaultAvailable {
		out.ConfigSource = "system_default"
	}
	if user == uuid.Nil {
		return out, ErrValidation
	}
	rows, err := m.pool.Query(ctx, "SELECT "+providerColumns+" FROM user_ai_provider_configs WHERE user_id=$1 ORDER BY created_at,id", user)
	if err != nil {
		return out, err
	}
	defer rows.Close()
	for rows.Next() {
		p, err := scanProvider(rows)
		if err != nil {
			return out, err
		}
		out.Items = append(out.Items, p.AIProviderConfigDTO)
		if p.IsActive {
			id := p.ID
			out.ActiveProfileID = &id
			out.ConfigSource = "user_profile"
		}
	}
	return out, rows.Err()
}

func (m *ProviderManager) get(ctx context.Context, user, id uuid.UUID) (storedProvider, error) {
	if user == uuid.Nil || id == uuid.Nil {
		return storedProvider{}, ErrNotFound
	}
	return scanProvider(m.pool.QueryRow(ctx, "SELECT "+providerColumns+" FROM user_ai_provider_configs WHERE user_id=$1 AND id=$2", user, id))
}

func (m *ProviderManager) mutation(ctx context.Context, user uuid.UUID, run func(pgx.Tx) error) error {
	if user == uuid.Nil {
		return ErrValidation
	}
	tx, err := m.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	var owner uuid.UUID
	// Every per-user mutation shares this row lock, including profile creation.
	// This serializes deactivate+activate around the partial unique index.
	if err = tx.QueryRow(ctx, "SELECT id FROM users WHERE id=$1 FOR UPDATE", user).Scan(&owner); errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	} else if err != nil {
		return err
	}
	if err = run(tx); err != nil {
		return err
	}
	if err = tx.Commit(ctx); err != nil {
		return err
	}
	publishAssistant(m.publisher, user, "providers", nil)
	return nil
}

func trimPasted(value string) string {
	return strings.TrimFunc(value, func(r rune) bool {
		return unicode.IsSpace(r) || strings.ContainsRune("\u200b\u200c\u200d\u2060\ufeff", r)
	})
}

func providerBase(raw, kind string) string {
	base := strings.TrimRight(trimPasted(raw), "/")
	if tail, ok := strings.CutPrefix(base, "https\\://"); ok {
		base = "https://" + tail
	}
	if kind == "gemini" {
		return strings.TrimSuffix(base, "/v1beta")
	}
	return strings.TrimSuffix(base, "/chat/completions")
}

func validModel(value string) bool {
	return strings.TrimSpace(value) != "" && len(value) <= 200 && !strings.ContainsAny(value, "\r\n?#")
}

func (m *ProviderManager) prepare(request api.AIProviderConfigRequest, existing *storedProvider) (storedProvider, error) {
	var p storedProvider
	if existing != nil {
		p = *existing
	}
	p.Name = strings.TrimSpace(request.Name)
	p.ProviderKind = request.ProviderKind
	p.BaseURL = providerBase(request.BaseURL, p.ProviderKind)
	p.Model = trimPasted(request.Model)
	if p.Name == "" || utf8.RuneCountInString(p.Name) > 100 || (p.ProviderKind != "gemini" && p.ProviderKind != "openai_compat") || len(p.BaseURL) > 2048 || !validModel(p.Model) || aicapture.ValidateProviderURL(p.BaseURL, m.allowPrivate) != nil {
		return p, ErrValidation
	}
	if existing == nil {
		p.SupportsVision = true
		p.SupportsAudio = false
	}
	if request.SupportsVision != nil {
		p.SupportsVision = *request.SupportsVision
	}
	if request.SupportsAudio != nil {
		p.SupportsAudio = *request.SupportsAudio
	}
	key := trimPasted(request.APIKey)
	if existing != nil && key == "" && (existing.ProviderKind != p.ProviderKind || providerBase(existing.BaseURL, existing.ProviderKind) != p.BaseURL) {
		return p, ErrValidation
	}
	if len(key) > 4096 || strings.ContainsAny(key, " \t\r\n\u200b\u200c\u200d\u2060\ufeff") {
		return p, ErrValidation
	}
	if key != "" {
		var err error
		p.keyCipher, p.keyNonce, err = m.cipher.Encrypt(key)
		if err != nil {
			return p, err
		}
		p.APIKeyMask = MaskAPIKey(key)
	}
	if len(p.keyCipher) == 0 {
		return p, ErrValidation
	}
	p.ASRBaseURL = strings.TrimRight(strings.TrimSpace(request.ASRBaseURL), "/")
	p.ASRModel = strings.TrimSpace(request.ASRModel)
	asrKey := trimPasted(request.ASRAPIKey)
	if existing != nil && asrKey == "" && p.ASRBaseURL != "" && existing.ASRBaseURL != p.ASRBaseURL {
		return p, ErrValidation
	}
	if len(asrKey) > 4096 || strings.ContainsAny(asrKey, "\r\n") {
		return p, ErrValidation
	}
	if asrKey != "" {
		var err error
		p.asrCipher, p.asrNonce, err = m.cipher.Encrypt(asrKey)
		if err != nil {
			return p, err
		}
		p.ASRAPIKeyMask = MaskAPIKey(asrKey)
	}
	if p.ASRBaseURL != "" {
		if len(p.ASRBaseURL) > 2048 || aicapture.ValidateProviderURL(p.ASRBaseURL, m.allowPrivate) != nil || !validModel(p.ASRModel) || len(p.asrCipher) == 0 {
			return p, ErrValidation
		}
	} else if p.ASRModel != "" || asrKey != "" {
		return p, ErrValidation
	}
	return p, nil
}

func (m *ProviderManager) Create(ctx context.Context, user uuid.UUID, request api.AIProviderConfigRequest) (api.AIProviderConfigDTO, error) {
	p, err := m.prepare(request, nil)
	if err != nil {
		return p.AIProviderConfigDTO, err
	}
	err = m.mutation(ctx, user, func(tx pgx.Tx) error {
		if request.Activate {
			if _, err := tx.Exec(ctx, "UPDATE user_ai_provider_configs SET is_active=false WHERE user_id=$1 AND is_active", user); err != nil {
				return err
			}
		}
		created, err := scanProvider(tx.QueryRow(ctx, "INSERT INTO user_ai_provider_configs(user_id,name,is_active,provider_kind,base_url,model,api_key_ciphertext,api_key_nonce,api_key_mask,supports_vision,supports_audio,asr_base_url,asr_model,asr_api_key_ciphertext,asr_api_key_nonce,asr_api_key_mask) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16) RETURNING "+providerColumns, user, p.Name, request.Activate, p.ProviderKind, p.BaseURL, p.Model, p.keyCipher, p.keyNonce, p.APIKeyMask, p.SupportsVision, p.SupportsAudio, p.ASRBaseURL, p.ASRModel, p.asrCipher, p.asrNonce, p.ASRAPIKeyMask))
		p = created
		return err
	})
	return p.AIProviderConfigDTO, err
}

func (m *ProviderManager) Update(ctx context.Context, user, id uuid.UUID, request api.AIProviderConfigRequest) (api.AIProviderConfigDTO, error) {
	var p storedProvider
	err := m.mutation(ctx, user, func(tx pgx.Tx) error {
		existing, err := scanProvider(tx.QueryRow(ctx, "SELECT "+providerColumns+" FROM user_ai_provider_configs WHERE user_id=$1 AND id=$2", user, id))
		if err != nil {
			return err
		}
		p, err = m.prepare(request, &existing)
		if err != nil {
			return err
		}
		if request.Activate {
			if _, err = tx.Exec(ctx, "UPDATE user_ai_provider_configs SET is_active=false WHERE user_id=$1 AND is_active AND id<>$2", user, id); err != nil {
				return err
			}
			p.IsActive = true
		}
		p, err = scanProvider(tx.QueryRow(ctx, "UPDATE user_ai_provider_configs SET name=$3,is_active=$4,provider_kind=$5,base_url=$6,model=$7,api_key_ciphertext=$8,api_key_nonce=$9,api_key_mask=$10,supports_vision=$11,supports_audio=$12,asr_base_url=$13,asr_model=$14,asr_api_key_ciphertext=$15,asr_api_key_nonce=$16,asr_api_key_mask=$17 WHERE user_id=$1 AND id=$2 RETURNING "+providerColumns, user, id, p.Name, p.IsActive, p.ProviderKind, p.BaseURL, p.Model, p.keyCipher, p.keyNonce, p.APIKeyMask, p.SupportsVision, p.SupportsAudio, p.ASRBaseURL, p.ASRModel, p.asrCipher, p.asrNonce, p.ASRAPIKeyMask))
		return err
	})
	return p.AIProviderConfigDTO, err
}

func (m *ProviderManager) Delete(ctx context.Context, user, id uuid.UUID) error {
	return m.mutation(ctx, user, func(tx pgx.Tx) error {
		result, err := tx.Exec(ctx, "DELETE FROM user_ai_provider_configs WHERE user_id=$1 AND id=$2", user, id)
		if err == nil && result.RowsAffected() == 0 {
			return ErrNotFound
		}
		return err
	})
}

func (m *ProviderManager) Activate(ctx context.Context, user, id uuid.UUID) error {
	return m.mutation(ctx, user, func(tx pgx.Tx) error {
		var owned uuid.UUID
		if err := tx.QueryRow(ctx, "SELECT id FROM user_ai_provider_configs WHERE user_id=$1 AND id=$2", user, id).Scan(&owned); errors.Is(err, pgx.ErrNoRows) {
			return ErrNotFound
		} else if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, "UPDATE user_ai_provider_configs SET is_active=false WHERE user_id=$1 AND is_active AND id<>$2", user, id); err != nil {
			return err
		}
		_, err := tx.Exec(ctx, "UPDATE user_ai_provider_configs SET is_active=true WHERE user_id=$1 AND id=$2", user, id)
		return err
	})
}

func (m *ProviderManager) UseSystemDefault(ctx context.Context, user uuid.UUID) error {
	return m.mutation(ctx, user, func(tx pgx.Tx) error {
		_, err := tx.Exec(ctx, "UPDATE user_ai_provider_configs SET is_active=false WHERE user_id=$1 AND is_active", user)
		return err
	})
}

func (m *ProviderManager) systemAvailable() bool {
	return aicapture.NewProvider(m.config, m.client).Capabilities().Text
}

func (m *ProviderManager) selectedConfig(p storedProvider) (config.Config, error) {
	cfg := m.config
	key, err := m.cipher.Decrypt(p.keyCipher, p.keyNonce)
	if err != nil {
		return cfg, err
	}
	cfg.AIProvider = p.ProviderKind
	// Never inherit independent system ASR credentials for a user's profile.
	cfg.AIASRAPIKey = ""
	cfg.AIASRBaseURL = p.ASRBaseURL
	cfg.AIASRModel = p.ASRModel
	cfg.AIOpenAISupportsVision = p.SupportsVision
	cfg.AIOpenAISupportsAudio = p.SupportsAudio
	if p.ProviderKind == "gemini" {
		cfg.AIGeminiAPIKey = key
		cfg.AIGeminiBaseURL = providerBase(p.BaseURL, p.ProviderKind)
		cfg.AIGeminiModel = p.Model
		cfg.AIOpenAIAPIKey = ""
	} else {
		cfg.AIOpenAIAPIKey = key
		cfg.AIOpenAIBaseURL = providerBase(p.BaseURL, p.ProviderKind)
		cfg.AIOpenAIModel = p.Model
		cfg.AIGeminiAPIKey = ""
	}
	if p.ASRBaseURL != "" {
		cfg.AIASRAPIKey, err = m.cipher.Decrypt(p.asrCipher, p.asrNonce)
		if err != nil {
			return cfg, err
		}
	}
	return cfg, nil
}

func (m *ProviderManager) Resolve(ctx context.Context, user uuid.UUID) (aicapture.ResolvedProvider, error) {
	if local, ok := aicapture.DeviceProvider(ctx, user); ok {
		return local, nil
	}
	resolved := aicapture.ResolvedProvider{Config: m.config, Client: m.client, Provider: aicapture.NewProvider(m.config, m.client), ConfigSource: "none", SystemDefaultAvailable: m.systemAvailable()}
	if resolved.SystemDefaultAvailable {
		resolved.ConfigSource = "system_default"
	}
	if m.pool == nil || user == uuid.Nil {
		return resolved, nil
	}
	p, err := scanProvider(m.pool.QueryRow(ctx, "SELECT "+providerColumns+" FROM user_ai_provider_configs WHERE user_id=$1 AND is_active", user))
	if errors.Is(err, ErrNotFound) {
		return resolved, nil
	}
	if err != nil {
		return resolved, err
	}
	if aicapture.ValidateProviderURL(p.BaseURL, m.allowPrivate) != nil || (p.ASRBaseURL != "" && aicapture.ValidateProviderURL(p.ASRBaseURL, m.allowPrivate) != nil) {
		return resolved, ErrValidation
	}
	resolved.Config, err = m.selectedConfig(p)
	if err != nil {
		return resolved, err
	}
	resolved.Provider = aicapture.WithCapabilities(aicapture.NewProvider(resolved.Config, m.client), p.SupportsVision, p.SupportsAudio || p.ASRBaseURL != "")
	resolved.ConfigSource = "user_profile"
	resolved.ActiveProfileID = &p.ID
	resolved.ActiveProfileName = p.Name
	return resolved, nil
}

func (m *ProviderManager) Test(ctx context.Context, user uuid.UUID, request api.AIProviderTestRequest) (api.AIProviderTestResponse, error) {
	out := api.AIProviderTestResponse{}
	if user == uuid.Nil || (request.ProviderID == nil && request.Config == nil) {
		return out, ErrValidation
	}
	if !m.allowProbe(user) {
		return out, aicapture.ErrRateLimited
	}
	var p storedProvider
	if request.ProviderID != nil {
		var err error
		p, err = m.get(ctx, user, *request.ProviderID)
		if err != nil {
			return out, err
		}
	}
	if request.Config != nil {
		form := *request.Config
		if strings.TrimSpace(form.Name) == "" {
			form.Name = "Connection test"
		}
		var existing *storedProvider
		if request.ProviderID != nil {
			existing = &p
		}
		var err error
		p, err = m.prepare(form, existing)
		if err != nil {
			return out, err
		}
	}
	if aicapture.ValidateProviderURL(p.BaseURL, m.allowPrivate) != nil {
		return out, ErrValidation
	}
	cfg, err := m.selectedConfig(p)
	if err != nil {
		return out, err
	}
	start := time.Now()
	probeCtx, cancel := context.WithTimeout(ctx, m.config.AITimeout)
	defer cancel()
	out.ResolvedModel = p.Model
	out.OK, out.ResolvedModel, out.ErrorMessage = probeProvider(probeCtx, m.client, cfg)
	out.LatencyMs = time.Since(start).Milliseconds()
	return out, nil
}

func probeProvider(ctx context.Context, client *http.Client, cfg config.Config) (bool, string, string) {
	model, endpoint, key := cfg.AIOpenAIModel, strings.TrimRight(cfg.AIOpenAIBaseURL, "/")+"/chat/completions", cfg.AIOpenAIAPIKey
	body := map[string]any{"model": model, "messages": []any{map[string]any{"role": "user", "content": "Reply OK"}}, "max_tokens": 4}
	if cfg.AIProvider == "gemini" {
		model = cfg.AIGeminiModel
		key = cfg.AIGeminiAPIKey
		endpoint = strings.TrimRight(cfg.AIGeminiBaseURL, "/") + "/v1beta/models/" + url.PathEscape(model) + ":generateContent"
		body = map[string]any{"contents": []any{map[string]any{"role": "user", "parts": []any{map[string]any{"text": "Reply OK"}}}}, "generationConfig": map[string]any{"maxOutputTokens": 4}}
	}
	raw, err := json.Marshal(body)
	if err != nil {
		return false, model, "Unable to prepare connection test"
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(raw))
	if err != nil {
		return false, model, "Invalid provider endpoint"
	}
	req.Header.Set("Content-Type", "application/json")
	if cfg.AIProvider == "gemini" {
		req.Header.Set("x-goog-api-key", key)
	} else {
		req.Header.Set("Authorization", "Bearer "+key)
	}
	resp, err := client.Do(req)
	if err != nil {
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			return false, model, "Provider connection timed out"
		}
		if errors.Is(err, aicapture.ErrUnsafeURL) {
			return false, model, "服务器无法解析域名或解析到受限地址，请检查 DNS 和网络环境。"
		}
		return false, model, "Provider connection failed or endpoint was blocked"
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		switch resp.StatusCode {
		case 401:
			return false, model, "HTTP 401：服务商未接受密钥，请确认密钥有效且与所选协议匹配。"
		case 403:
			return false, model, "HTTP 403：服务商拒绝访问，请核对模型权限和服务器出口 IP 限制。"
		case 404:
			return false, model, "HTTP 404：接口或模型不存在，请检查服务地址、版本路径和模型名称。"
		case 400, 422:
			return false, model, "服务商不接受请求参数，请检查模型名称和接口协议。"
		case 429:
			return false, model, "Provider rate limit reached"
		default:
			return false, model, "Provider returned an unsuccessful response"
		}
	}
	raw, err = io.ReadAll(io.LimitReader(resp.Body, 65537))
	if err != nil || len(raw) > 65536 {
		return false, model, "Provider returned an invalid response"
	}
	var result struct {
		Model      string            `json:"model"`
		Choices    []json.RawMessage `json:"choices"`
		Candidates []json.RawMessage `json:"candidates"`
	}
	if json.Unmarshal(raw, &result) != nil || (cfg.AIProvider == "gemini" && len(result.Candidates) == 0) || (cfg.AIProvider != "gemini" && len(result.Choices) == 0) {
		return false, model, "Provider returned an invalid response"
	}
	if result.Model != "" && len(result.Model) <= 200 && !strings.Contains(result.Model, key) {
		model = result.Model
	}
	return true, model, ""
}
