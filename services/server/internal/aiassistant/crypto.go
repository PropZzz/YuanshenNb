package aiassistant

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"errors"
	"strings"

	"github.com/shixu-app/server/internal/config"
)

type KeyCipher struct{ aead cipher.AEAD }

func NewKeyCipher(encoded string) (*KeyCipher, error) {
	key, err := config.DecodeAIConfigEncryptionKey(encoded)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, errors.New("AI key encryption unavailable")
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, errors.New("AI key encryption unavailable")
	}
	return &KeyCipher{aead: aead}, nil
}

func (c *KeyCipher) Encrypt(value string) ([]byte, []byte, error) {
	nonce := make([]byte, c.aead.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, nil, errors.New("AI key encryption unavailable")
	}
	return c.aead.Seal(nil, nonce, []byte(value), nil), nonce, nil
}

func (c *KeyCipher) Decrypt(ciphertext, nonce []byte) (string, error) {
	if len(nonce) != c.aead.NonceSize() {
		return "", errors.New("AI key decryption failed")
	}
	value, err := c.aead.Open(nil, nonce, ciphertext, nil)
	if err != nil {
		return "", errors.New("AI key decryption failed")
	}
	return string(value), nil
}

func MaskAPIKey(value string) string {
	runes := []rune(value)
	if len(runes) <= 7 {
		return strings.Repeat("*", len(runes))
	}
	return string(runes[:3]) + "****" + string(runes[len(runes)-4:])
}
