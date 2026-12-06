package config_test

import (
	"strings"
	"testing"

	"github.com/shixu-app/server/internal/config"
)

func TestLoadRejectsMalformedExplicitSettings(t *testing.T) {
	for _, key := range []string{"COOKIE_SECURE", "ACCESS_TOKEN_TTL", "REFRESH_TOKEN_TTL", "WS_TICKET_TTL", "MAX_REQUEST_BODY_BYTES"} {
		t.Run(key, func(t *testing.T) {
			t.Setenv(key, "malformed-private-value")
			err := config.Load().Validate()
			if err == nil || !strings.Contains(err.Error(), key) {
				t.Fatalf("invalid explicit %s must fail validation, got %v", key, err)
			}
			if strings.Contains(err.Error(), "malformed-private-value") {
				t.Fatal("validation must not echo configuration values")
			}
		})
	}
}

func TestValidateRejectsInvalidOrigins(t *testing.T) {
	for _, origin := range []string{"*", "https://*.example.com", "null", "file:///tmp", "https://example.com/path", "https://example.com/", "https://user:private@example.com", "https://example.com?secret=value", "https://example.com#fragment", "https://example.com:99999", ", ,"} {
		t.Run(origin, func(t *testing.T) {
			t.Setenv("CORS_ALLOWED_ORIGINS", origin)
			err := config.Load().Validate()
			if err == nil || !strings.Contains(err.Error(), "CORS_ALLOWED_ORIGINS") {
				t.Fatalf("invalid origin must fail validation, got %v", err)
			}
			if strings.Contains(err.Error(), origin) {
				t.Fatal("origin validation must not echo values or embedded credentials")
			}
		})
	}
}

func TestValidOriginsAndExplicitHTTPModeRemainSupported(t *testing.T) {
	t.Setenv("AI_CONFIG_ENCRYPTION_KEY", strings.Repeat("ab", 32))
	t.Setenv("APP_ENV", "production")
	t.Setenv("JWT_SECRET", "test-only-long-secret-at-least-thirty-two-bytes")
	t.Setenv("COOKIE_SECURE", "false")
	t.Setenv("CORS_ALLOWED_ORIGINS", "http://127.0.0.1:8088,https://app.example.com,https://[::1]:8443")
	if err := config.Load().Validate(); err != nil {
		t.Fatal(err)
	}
}

func TestRejectsNonPositiveAndOverflowSettings(t *testing.T) {
	for _, test := range []struct{ key, value string }{
		{"ACCESS_TOKEN_TTL", "0s"}, {"REFRESH_TOKEN_TTL", "-1m"},
		{"WS_TICKET_TTL", "999999999999999999999h"},
		{"MAX_REQUEST_BODY_BYTES", "0"}, {"MAX_REQUEST_BODY_BYTES", "-1"},
		{"MAX_REQUEST_BODY_BYTES", "999999999999999999999999"},
	} {
		t.Run(test.key+test.value, func(t *testing.T) {
			t.Setenv(test.key, test.value)
			if err := config.Load().Validate(); err == nil {
				t.Fatal("invalid limit must not silently become a default")
			}
		})
	}
}

func TestOriginWithEmptyPortMustNotValidate(t *testing.T) {
	t.Setenv("CORS_ALLOWED_ORIGINS", "https://example.com:")
	if err := config.Load().Validate(); err == nil {
		t.Fatal("dangling port separator is not an exact origin")
	}
}
