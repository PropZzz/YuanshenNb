package api_test

import (
	"testing"

	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
)

func TestFocusPreferencesContract(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	for _, path := range []string{"/api/v1/focus/sessions", "/api/v1/auth/preferences"} {
		p := h.OpenAPI().Paths[path]
		if p == nil {
			t.Errorf("missing protected resource %s", path)
			continue
		}
		if p.Get == nil || len(p.Get.Security) == 0 {
			t.Errorf("missing protected GET %s", path)
		}
		if path == "/api/v1/focus/sessions" && (p.Post == nil || p.Post.OperationID != "recordFocusSession" || p.Post.Responses["201"] == nil || p.Post.Responses["409"] == nil) {
			t.Error("focus POST must declare 201 and idempotency 409")
		}
		if path == "/api/v1/auth/preferences" && (p.Put == nil || p.Put.OperationID != "updateUserPreferences") {
			t.Error("missing preference PUT")
		}
	}
	schemas := h.OpenAPI().Components.Schemas.Map()
	for _, name := range []string{"FocusSessionDTO", "RecordFocusSessionRequest", "FocusSessionListResponse", "UserPreferencesDTO", "UpdateUserPreferencesRequest", "ReviewFocusSummary", "ReviewFocusDailyPoint"} {
		if schemas[name] == nil {
			t.Errorf("missing schema %s", name)
		}
	}
	if schemas["ReviewSummaryResponse"].Properties["focus"] == nil {
		t.Error("review must expose focus summary")
	}
}
