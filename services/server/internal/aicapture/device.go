package aicapture

import (
	"context"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/config"
	"net/http"
)

type deviceKey struct{}
type deviceBinding struct {
	user     uuid.UUID
	resolved ResolvedProvider
}

// Only a turn scoped transport can service these placeholders. It has no network fallback.
func WithDeviceProvider(ctx context.Context, user uuid.UUID, kind string, transport http.RoundTripper) context.Context {
	cfg := config.Config{
		AIProvider:      kind,
		AIGeminiBaseURL: "https://device.invalid", AIGeminiAPIKey: "device", AIGeminiModel: "device",
		AIOpenAIBaseURL: "https://device.invalid", AIOpenAIAPIKey: "device", AIOpenAIModel: "device",
		AIOpenAISupportsVision: true, AIOpenAISupportsAudio: true,
	}
	client := &http.Client{Transport: transport}
	return context.WithValue(ctx, deviceKey{}, deviceBinding{user, ResolvedProvider{Config: cfg, Client: client, Provider: NewProvider(cfg, client)}})
}
func DeviceProvider(ctx context.Context, user uuid.UUID) (ResolvedProvider, bool) {
	b, ok := ctx.Value(deviceKey{}).(deviceBinding)
	if !ok || b.user != user {
		return ResolvedProvider{}, false
	}
	return b.resolved, true
}
