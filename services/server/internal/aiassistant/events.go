package aiassistant

import (
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
)

type EventPublisher interface{ Publish([]uuid.UUID, any) }

// SetEventPublisher is configured once during startup, before serving requests.
func (s *Service) SetEventPublisher(p EventPublisher)         { s.publisher = p }
func (m *ProviderManager) SetEventPublisher(p EventPublisher) { m.publisher = p }

func publishAssistant(p EventPublisher, user uuid.UUID, scope string, session *uuid.UUID) {
	if p == nil || user == uuid.Nil {
		return
	}
	event, err := api.NewWsEnvelope(api.WsAssistantUpdatedPayload{UserID: user, Scope: scope, SessionID: session})
	if err == nil {
		p.Publish([]uuid.UUID{user}, event)
	}
}
