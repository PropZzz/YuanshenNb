package api_test

import (
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
	"testing"
)

func TestAssistantStreamSchemasAndProtectedOperation(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	api.RegisterExtraSchemas(h.OpenAPI())
	schemas := h.OpenAPI().Components.Schemas.Map()
	for _, name := range []string{"AssistantUIContext", "AssistantStreamEvent", "AssistantStreamPayload"} {
		if schemas[name] == nil {
			t.Fatalf("missing schema %s", name)
		}
	}
	if schemas["AssistantSendMessageRequest"].Properties["uiContext"] == nil {
		t.Fatal("missing optional uiContext")
	}
	op := h.OpenAPI().Paths["/api/v1/assistant/sessions/{id}/messages/stream"]
	if op == nil || op.Post == nil || len(op.Post.Security) == 0 {
		t.Fatal("missing protected stream operation")
	}
	if op.Post.Responses["200"].Content["text/event-stream"] == nil {
		t.Fatal("missing SSE response")
	}
}
