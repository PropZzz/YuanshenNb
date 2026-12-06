package api_test

import (
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
	"testing"
)

func TestAssistantContractUsesProtectedTypedRoutes(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	for _, path := range []string{"/api/v1/assistant/providers", "/api/v1/assistant/providers/{id}", "/api/v1/assistant/providers/test", "/api/v1/assistant/providers/{id}/activate", "/api/v1/assistant/providers/use-system-default", "/api/v1/assistant/sessions", "/api/v1/assistant/sessions/{id}", "/api/v1/assistant/sessions/{id}/messages", "/api/v1/assistant/sessions/{id}/messages/{messageId}/proposals/{proposalId}"} {
		item := h.OpenAPI().Paths[path]
		if item == nil {
			t.Fatalf("missing assistant path %s", path)
		}
		op := item.Get
		if op == nil {
			op = item.Post
		}
		if op == nil {
			op = item.Patch
		}
		if op == nil {
			op = item.Delete
		}
		if op == nil || len(op.Security) == 0 || len(op.Tags) != 1 || op.Tags[0] != "Assistant" {
			t.Fatalf("unprotected assistant route %s", path)
		}
	}
	op := h.OpenAPI().Paths["/api/v1/assistant/sessions/{id}/messages"].Post
	if op.MaxBodyBytes != 6<<20 {
		t.Fatalf("message body limit = %d", op.MaxBodyBytes)
	}
}
