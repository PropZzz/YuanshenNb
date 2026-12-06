package aiassistant

import (
	"bytes"
	"strings"
	"testing"
)

func TestAPIKeyCipherAuthenticatedRoundtrip(t *testing.T) {
	c, err := NewKeyCipher(strings.Repeat("ab", 32))
	if err != nil {
		t.Fatal(err)
	}
	sealed, nonce, err := c.Encrypt("sk-secret-provider-9a2f")
	if err != nil {
		t.Fatal(err)
	}
	if bytes.Contains(sealed, []byte("secret")) || len(nonce) != 12 {
		t.Fatal("plaintext stored or wrong nonce")
	}
	value, err := c.Decrypt(sealed, nonce)
	if err != nil || value != "sk-secret-provider-9a2f" {
		t.Fatalf("roundtrip: %v", err)
	}
	sealed[0] ^= 1
	if _, err = c.Decrypt(sealed, nonce); err == nil {
		t.Fatal("modified ciphertext accepted")
	}
	if _, err = c.Decrypt(sealed, nonce[:1]); err == nil {
		t.Fatal("invalid nonce accepted")
	}
	_, nonce2, err := c.Encrypt("sk-secret-provider-9a2f")
	if err != nil || bytes.Equal(nonce, nonce2) {
		t.Fatal("nonce reused")
	}
}

func TestAPIKeyMask(t *testing.T) {
	for input, want := range map[string]string{"sk-secret-provider-9a2f": "sk-****9a2f", "short": "*****", "1234567": "*******", "abcdefgh": "abc****efgh"} {
		if got := MaskAPIKey(input); got != want {
			t.Errorf("mask %q = %q want %q", input, got, want)
		}
	}
}
