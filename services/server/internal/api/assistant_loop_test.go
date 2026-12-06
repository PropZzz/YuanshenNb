package api_test

import (
	"slices"
	"testing"

	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
)

func TestAssistantRevertedContract(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	for _, name := range []string{"AssistantActionProposal", "AssistantUpdateProposalRequest"} {
		schema := h.OpenAPI().Components.Schemas.Map()[name]
		if schema == nil || !slices.Contains(schema.Properties["status"].Enum, any("reverted")) {
			t.Errorf("%s must expose reverted", name)
		}
	}
}
