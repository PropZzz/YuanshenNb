// Package config 负责加载并校验服务端环境变量与运行配置。
package config

import (
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"os"
	"strconv"
	"strings"
	"time"
)

const (
	// Development only. Production must supply an independently generated key.
	DefaultAIConfigEncryptionKey = "c861e5e7254b0254df35b7e44e389f27200e23472a68342b0e88625e9d5d3e5a"
	defaultAppEnv                = "development"
	defaultAddr                  = ":8080"
	defaultDatabaseURL           = "postgres://shixu:shixu_dev_password@127.0.0.1:5432/shixu_v2?sslmode=disable"
	defaultJWTSecret             = "change-me-dev-secret-at-least-32-bytes"
	defaultAccessTokenTTL        = 15 * time.Minute
	defaultRefreshTokenTTL       = 14 * 24 * time.Hour
	defaultWSTicketTTL           = 30 * time.Second
	defaultMaxRequestBodyBytes   = int64(2 << 20) // 2 MiB
)

type Config struct {
	MailRelay                                            bool
	SMTPHost, SMTPPort, SMTPUser, SMTPPassword, SMTPFrom string
	AppEnv                                               string
	Addr                                                 string
	DatabaseURL                                          string
	JWTSecret                                            string
	CookieSecure                                         bool
	CORSAllowedOrigins                                   []string
	AccessTokenTTL                                       time.Duration
	RefreshTokenTTL                                      time.Duration
	WSTicketTTL                                          time.Duration
	MaxRequestBodyBytes                                  int64
	AIProvider                                           string
	AIConfigEncryptionKey                                string
	AIAllowPrivateURLs                                   bool
	AITimeout                                            time.Duration
	AICaptureMaxBodyBytes                                int64
	AIRateLimitPerMinute                                 int
	AIGeminiAPIKey                                       string
	AIGeminiBaseURL                                      string
	AIGeminiModel                                        string
	AIOpenAIAPIKey                                       string
	AIOpenAIBaseURL                                      string
	AIOpenAIModel                                        string
	AIOpenAISupportsVision                               bool
	AIOpenAISupportsAudio                                bool
	AIASRAPIKey                                          string
	AIASRBaseURL                                         string
	AIASRModel                                           string
	loadErr                                              error
}

// Load 从进程环境变量加载配置，缺失项回退到开发环境安全默认值。
func Load() Config {
	var loadErrors []error
	appEnv := strings.TrimSpace(os.Getenv("APP_ENV"))
	if appEnv == "" {
		appEnv = defaultAppEnv
	}

	addr := strings.TrimSpace(os.Getenv("SERVER_ADDR"))
	if addr == "" {
		addr = defaultAddr
	}

	dbURL := strings.TrimSpace(os.Getenv("DATABASE_URL"))
	if dbURL == "" {
		dbURL = defaultDatabaseURL
	}

	jwtSecret := strings.TrimSpace(os.Getenv("JWT_SECRET"))
	if jwtSecret == "" {
		jwtSecret = defaultJWTSecret
	}

	cookieSecure := false
	if raw := strings.TrimSpace(os.Getenv("COOKIE_SECURE")); raw != "" {
		if parsed, err := strconv.ParseBool(raw); err == nil {
			cookieSecure = parsed
		} else {
			loadErrors = append(loadErrors, errors.New("COOKIE_SECURE must be a valid boolean"))
		}
	}

	origins := parseCSV(os.Getenv("CORS_ALLOWED_ORIGINS"))
	if len(origins) == 0 {
		if strings.TrimSpace(os.Getenv("CORS_ALLOWED_ORIGINS")) != "" {
			loadErrors = append(loadErrors, errors.New("CORS_ALLOWED_ORIGINS must contain an origin"))
		}
		origins = []string{"http://localhost:5173"}
	}
	accessTTL, accessErr := parseDurationEnv("ACCESS_TOKEN_TTL", defaultAccessTokenTTL)
	refreshTTL, refreshErr := parseDurationEnv("REFRESH_TOKEN_TTL", defaultRefreshTokenTTL)
	ticketTTL, ticketErr := parseDurationEnv("WS_TICKET_TTL", defaultWSTicketTTL)
	maxBody, bodyErr := parseInt64Env("MAX_REQUEST_BODY_BYTES", defaultMaxRequestBodyBytes)
	loadErrors = append(loadErrors, accessErr, refreshErr, ticketErr, bodyErr)
	aiTimeout, aiTimeoutErr := parseDurationEnv("AI_TIMEOUT", 20*time.Second)
	aiMaxBody, aiMaxBodyErr := parseInt64Env("AI_CAPTURE_MAX_BODY_BYTES", 6<<20)
	aiRate, aiRateErr := parseInt64Env("AI_RATE_LIMIT_PER_MINUTE", 12)
	vision, visionErr := parseBoolEnv("AI_OPENAI_SUPPORTS_VISION", true)
	audio, audioErr := parseBoolEnv("AI_OPENAI_SUPPORTS_AUDIO", false)
	allowPrivate, privateErr := parseBoolEnv("AI_ALLOW_PRIVATE_URLS", false)
	loadErrors = append(loadErrors, aiTimeoutErr, aiMaxBodyErr, aiRateErr, visionErr, audioErr, privateErr)

	return Config{
		AppEnv:    appEnv,
		MailRelay: os.Getenv("SHIXU_MAIL_RELAY") == "ssh",
		SMTPHost:  strings.TrimSpace(os.Getenv("SMTP_HOST")), SMTPPort: strings.TrimSpace(os.Getenv("SMTP_PORT")),
		SMTPUser: strings.TrimSpace(os.Getenv("SMTP_USER")), SMTPPassword: os.Getenv("SMTP_PASSWORD"), SMTPFrom: strings.TrimSpace(os.Getenv("SMTP_FROM")),
		Addr:                   addr,
		DatabaseURL:            dbURL,
		JWTSecret:              jwtSecret,
		CookieSecure:           cookieSecure,
		CORSAllowedOrigins:     origins,
		AccessTokenTTL:         accessTTL,
		RefreshTokenTTL:        refreshTTL,
		WSTicketTTL:            ticketTTL,
		MaxRequestBodyBytes:    maxBody,
		AIProvider:             envDefault("AI_PROVIDER", "disabled"),
		AIConfigEncryptionKey:  envDefault("AI_CONFIG_ENCRYPTION_KEY", DefaultAIConfigEncryptionKey),
		AIAllowPrivateURLs:     allowPrivate,
		AITimeout:              aiTimeout,
		AICaptureMaxBodyBytes:  aiMaxBody,
		AIRateLimitPerMinute:   int(aiRate),
		AIGeminiAPIKey:         envDefault("AI_GEMINI_API_KEY", ""),
		AIGeminiBaseURL:        envDefault("AI_GEMINI_BASE_URL", "https://generativelanguage.googleapis.com"),
		AIGeminiModel:          envDefault("AI_GEMINI_MODEL", "gemini-2.5-flash"),
		AIOpenAIAPIKey:         envDefault("AI_OPENAI_API_KEY", ""),
		AIOpenAIBaseURL:        envDefault("AI_OPENAI_BASE_URL", "https://api.openai.com/v1"),
		AIOpenAIModel:          envDefault("AI_OPENAI_MODEL", "gpt-4o-mini"),
		AIOpenAISupportsVision: vision,
		AIOpenAISupportsAudio:  audio,
		AIASRAPIKey:            envDefault("AI_ASR_API_KEY", ""),
		AIASRBaseURL:           envDefault("AI_ASR_BASE_URL", "https://api.openai.com/v1"),
		AIASRModel:             envDefault("AI_ASR_MODEL", "whisper-1"),
		loadErr:                errors.Join(loadErrors...),
	}
}

// Validate 校验运行配置安全性与合法性；生产环境强制要求非默认且长度足够的 JWT_SECRET。
func (c Config) Validate() error {
	if c.loadErr != nil {
		return c.loadErr
	}
	key, err := DecodeAIConfigEncryptionKey(c.AIConfigEncryptionKey)
	if err != nil {
		return err
	}
	if strings.EqualFold(c.AppEnv, "production") {
		developmentKey, _ := DecodeAIConfigEncryptionKey(DefaultAIConfigEncryptionKey)
		if string(key) == string(developmentKey) {
			return errors.New("AI_CONFIG_ENCRYPTION_KEY must be overridden from development default in production")
		}
		if c.AIAllowPrivateURLs {
			return errors.New("AI_ALLOW_PRIVATE_URLS must be false in production")
		}
	}
	if len(c.CORSAllowedOrigins) == 0 {
		return errors.New("CORS_ALLOWED_ORIGINS must contain an origin")
	}
	for i, origin := range c.CORSAllowedOrigins {
		u, err := url.Parse(origin)
		if err != nil || (u.Scheme != "https" && u.Scheme != "http") || u.Hostname() == "" ||
			u.User != nil || u.Path != "" || u.RawQuery != "" || u.ForceQuery ||
			u.Fragment != "" || strings.ContainsAny(origin, "*#") || strings.TrimSpace(origin) != origin || strings.HasSuffix(u.Host, ":") {
			return fmt.Errorf("CORS_ALLOWED_ORIGINS entry %d must be an exact HTTP(S) origin", i+1)
		}
		if port := u.Port(); port != "" {
			n, err := strconv.Atoi(port)
			if err != nil || n > 65535 {
				return fmt.Errorf("CORS_ALLOWED_ORIGINS entry %d has an invalid port", i+1)
			}
		}
	}
	if strings.TrimSpace(c.DatabaseURL) == "" {
		return errors.New("DATABASE_URL must not be empty")
	}
	if c.AccessTokenTTL <= 0 {
		return fmt.Errorf("ACCESS_TOKEN_TTL must be positive, got %v", c.AccessTokenTTL)
	}
	if c.RefreshTokenTTL <= 0 {
		return fmt.Errorf("REFRESH_TOKEN_TTL must be positive, got %v", c.RefreshTokenTTL)
	}
	if c.WSTicketTTL <= 0 {
		return fmt.Errorf("WS_TICKET_TTL must be positive, got %v", c.WSTicketTTL)
	}
	if c.MaxRequestBodyBytes <= 0 {
		return fmt.Errorf("MAX_REQUEST_BODY_BYTES must be positive, got %d", c.MaxRequestBodyBytes)
	}
	if c.AIProvider != "disabled" && c.AIProvider != "gemini" && c.AIProvider != "openai_compat" {
		return errors.New("AI_PROVIDER must be disabled, gemini or openai_compat")
	}
	if c.AITimeout <= 0 || c.AITimeout > 2*time.Minute {
		return errors.New("AI_TIMEOUT must be positive and at most 2m")
	}
	if c.AICaptureMaxBodyBytes <= 0 || c.AICaptureMaxBodyBytes > 32<<20 {
		return errors.New("AI_CAPTURE_MAX_BODY_BYTES must be positive and at most 32 MiB")
	}
	if c.AIRateLimitPerMinute <= 0 || c.AIRateLimitPerMinute > 10000 {
		return errors.New("AI_RATE_LIMIT_PER_MINUTE must be between 1 and 10000")
	}
	for key, value := range map[string]string{"AI_GEMINI_BASE_URL": c.AIGeminiBaseURL, "AI_OPENAI_BASE_URL": c.AIOpenAIBaseURL, "AI_ASR_BASE_URL": c.AIASRBaseURL} {
		u, e := url.Parse(value)
		if e != nil || (u.Scheme != "https" && u.Scheme != "http") || u.Hostname() == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
			return fmt.Errorf("%s must be an HTTP(S) base URL without credentials, query or fragment", key)
		}
	}
	for key, value := range map[string]string{"AI_GEMINI_MODEL": c.AIGeminiModel, "AI_OPENAI_MODEL": c.AIOpenAIModel, "AI_ASR_MODEL": c.AIASRModel} {
		if strings.TrimSpace(value) == "" || len(value) > 200 || strings.ContainsAny(value, "\r\n?#") {
			return fmt.Errorf("%s must be a model identifier", key)
		}
	}
	if strings.EqualFold(c.AppEnv, "production") {
		if c.JWTSecret == defaultJWTSecret {
			return errors.New("JWT_SECRET must be overridden from development default in production")
		}
		if len(c.JWTSecret) < 32 {
			return fmt.Errorf("JWT_SECRET must be at least 32 bytes in production, got %d", len(c.JWTSecret))
		}
	}
	return nil
}

// DecodeAIConfigEncryptionKey never includes secret input in errors.
func DecodeAIConfigEncryptionKey(value string) ([]byte, error) {
	value = strings.TrimSpace(value)
	if decoded, err := hex.DecodeString(value); err == nil && len(decoded) == 32 {
		return decoded, nil
	}
	for _, encoding := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if decoded, err := encoding.DecodeString(value); err == nil && len(decoded) == 32 {
			return decoded, nil
		}
	}
	return nil, errors.New("AI_CONFIG_ENCRYPTION_KEY must encode exactly 32 bytes as hex or base64")
}

func envDefault(key, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(key)); value != "" {
		return value
	}
	return fallback
}
func parseBoolEnv(key string, fallback bool) (bool, error) {
	value := strings.TrimSpace(os.Getenv(key))
	if value == "" {
		return fallback, nil
	}
	parsed, err := strconv.ParseBool(value)
	if err != nil {
		return fallback, fmt.Errorf("%s must be a valid boolean", key)
	}
	return parsed, nil
}

func parseDurationEnv(key string, fallback time.Duration) (time.Duration, error) {
	raw := strings.TrimSpace(os.Getenv(key))
	if raw == "" {
		return fallback, nil
	}
	d, err := time.ParseDuration(raw)
	if err != nil {
		return fallback, fmt.Errorf("%s must be a valid duration", key)
	}
	return d, nil
}

func parseInt64Env(key string, fallback int64) (int64, error) {
	raw := strings.TrimSpace(os.Getenv(key))
	if raw == "" {
		return fallback, nil
	}
	v, err := strconv.ParseInt(raw, 10, 64)
	if err != nil {
		return fallback, fmt.Errorf("%s must be a valid integer", key)
	}
	return v, nil
}

func parseCSV(raw string) []string {
	if strings.TrimSpace(raw) == "" {
		return nil
	}
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if trimmed := strings.TrimSpace(p); trimmed != "" {
			out = append(out, trimmed)
		}
	}
	return out
}
