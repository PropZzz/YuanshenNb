package api_test

import (
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
	"testing"
)

func TestAssistantPreferencesAndRenameContract(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	prefs := h.OpenAPI().Paths["/api/v1/assistant/preferences"]
	if prefs == nil || prefs.Get == nil || prefs.Put == nil || prefs.Get.OperationID != "getAssistantPreferences" || prefs.Put.OperationID != "updateAssistantPreferences" {
		t.Fatal("missing typed preferences routes")
	}
	rename := h.OpenAPI().Paths["/api/v1/assistant/sessions/{id}"].Patch
	if rename == nil || rename.OperationID != "renameAssistantSession" || len(rename.Security) == 0 {
		t.Fatal("missing authenticated rename")
	}
	request := h.OpenAPI().Components.Schemas.Map()["AssistantPreferencesRequest"]
	if request == nil || request.Properties["schedulingHabits"].MaxItems == nil || *request.Properties["schedulingHabits"].MaxItems != 8 || request.Properties["schedulingHabits"].Items.MaxLength == nil || *request.Properties["schedulingHabits"].Items.MaxLength != 80 {
		t.Fatalf("missing preference constraints %+v", request)
	}
}
