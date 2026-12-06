package config

import (
	"encoding/base64"
	"strings"
	"testing"
)

func TestAIEncryptionProductionRequiresExplicitNondefaultKey(t *testing.T) {
	t.Setenv("APP_ENV", "production")
	t.Setenv("JWT_SECRET", strings.Repeat("j", 40))
	t.Setenv("AI_CONFIG_ENCRYPTION_KEY", "")
	if err := Load().Validate(); err == nil || !strings.Contains(err.Error(), "AI_CONFIG_ENCRYPTION_KEY") {
		t.Fatalf("production accepted missing encryption key: %v", err)
	}
	t.Setenv("AI_CONFIG_ENCRYPTION_KEY", DefaultAIConfigEncryptionKey)
	if err := Load().Validate(); err == nil {
		t.Fatal("production accepted development key")
	}
	t.Setenv("AI_CONFIG_ENCRYPTION_KEY", strings.Repeat("ab", 32))
	if err := Load().Validate(); err != nil {
		t.Fatal(err)
	}
	t.Setenv("AI_ALLOW_PRIVATE_URLS", "true")
	if err := Load().Validate(); err == nil {
		t.Fatal("production allowed private destinations")
	}
}

func TestAIEncryptionKeyEncoding(t *testing.T) {
	for _, value := range []string{strings.Repeat("ab", 32), base64.StdEncoding.EncodeToString([]byte(strings.Repeat("k", 32)))} {
		key, err := DecodeAIConfigEncryptionKey(value)
		if err != nil || len(key) != 32 {
			t.Fatalf("valid key rejected: %v", err)
		}
	}
	for _, value := range []string{"", "secret-should-not-leak", strings.Repeat("00", 31)} {
		if _, err := DecodeAIConfigEncryptionKey(value); err == nil || strings.Contains(err.Error(), "secret-should-not-leak") {
			t.Fatalf("invalid key acceptance or leak: %v", err)
		}
	}
	t.Setenv("AI_ALLOW_PRIVATE_URLS", "not-bool")
	if Load().Validate() == nil {
		t.Fatal("invalid boolean accepted")
	}
}
