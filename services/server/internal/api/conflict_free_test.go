package api_test

import (
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
	"testing"
)

func TestScheduleConflictFreeHeaderContract(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	for _, op := range []string{"create", "update"} {
		operation := h.OpenAPI().Paths["/api/v1/schedule/items"].Post
		if op == "update" {
			operation = h.OpenAPI().Paths["/api/v1/schedule/items/{id}"].Patch
		}
		found := false
		for _, p := range operation.Parameters {
			if p.Name == "X-Require-Conflict-Free" && p.In == "header" {
				found = true
				if p.Required || p.Schema.Type != "boolean" || p.Schema.Default != false {
					t.Errorf("%s header must be optional boolean defaultfalse: %+v", op, p)
				}
			}
		}
		if !found {
			t.Errorf("%s missing conflict-free header", op)
		}
	}
}
