package api_test

import (
	"encoding/json"
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"testing"
)

func TestAssistantUpdatedContract(t *testing.T) {
	router := chi.NewRouter()
	h := humachi.New(router, api.NewHumaConfig("2.0.0"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	api.RegisterExtraSchemas(h.OpenAPI())
	schema := h.OpenAPI().Components.Schemas.Map()["WsAssistantUpdatedPayload"]
	if schema == nil || len(schema.Properties) != 3 || len(schema.Required) != 2 || len(schema.Properties["scope"].Enum) != 3 {
		t.Fatalf("missing or unsafe invalidation schema: %+v", schema)
	}
	session := uuid.New()
	env, err := api.NewWsEnvelope(api.WsAssistantUpdatedPayload{UserID: uuid.New(), Scope: "messages", SessionID: &session})
	raw, _ := json.Marshal(env)
	if err != nil || env.Type != api.WsAssistantUpdated || len(raw) > 400 {
		t.Fatalf("invalid event %s %v", raw, err)
	}
}
