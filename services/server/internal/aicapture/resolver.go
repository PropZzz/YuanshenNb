package aicapture

import (
	"context"
	"net/http"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/config"
)

// ResolvedProvider is internal-only: Config contains decrypted credentials.
// Only the explicit capability/metadata fields may be returned to clients.
type ResolvedProvider struct {
	Config                 config.Config
	Client                 *http.Client
	Provider               Provider
	ConfigSource           string
	ActiveProfileID        *uuid.UUID
	ActiveProfileName      string
	SystemDefaultAvailable bool
}

type ProviderResolver interface {
	Resolve(context.Context, uuid.UUID) (ResolvedProvider, error)
}

// WithCapabilities applies an owner's explicit media preferences to a provider.
func WithCapabilities(provider Provider, vision, audio bool) Provider {
	return &capabilityProvider{Provider: provider, vision: vision, audio: audio}
}

type capabilityProvider struct {
	Provider
	vision, audio bool
}

func (p *capabilityProvider) Capabilities() Capabilities {
	c := p.Provider.Capabilities()
	c.Image = c.Image && p.vision
	c.Audio = c.Audio && p.audio
	if !c.Audio {
		c.AudioMimeTypes = []string{}
	}
	return c
}
