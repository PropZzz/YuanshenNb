package api_test

import (
	"github.com/danielgtaylor/huma/v2"
	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
	"slices"
	"testing"
)

func TestPlanningContractOperations(t *testing.T) {
	router := chi.NewRouter()
	h := humachi.New(router, api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	expected := map[string]string{
		"GET /api/v1/goals": "listGoals", "POST /api/v1/goals": "createGoal", "PATCH /api/v1/goals/{id}": "updateGoal", "DELETE /api/v1/goals/{id}": "deleteGoal",
		"POST /api/v1/goals/{id}/decompose/preview": "previewGoalDecomposition", "POST /api/v1/goals/{id}/decompose/commit": "commitGoalDecomposition",
		"GET /api/v1/microtasks": "listMicrotasks", "POST /api/v1/microtasks": "createMicrotask", "POST /api/v1/microtasks/batch": "createMicrotasksBatch", "PATCH /api/v1/microtasks/{id}": "updateMicrotask", "DELETE /api/v1/microtasks/{id}": "deleteMicrotask",
		"GET /api/v1/mood/entries": "listMoodEntries", "POST /api/v1/mood/entries": "createMoodEntry", "DELETE /api/v1/mood/entries/{id}": "deleteMoodEntry",
	}
	found := map[string]bool{}
	for path, p := range h.OpenAPI().Paths {
		for _, pair := range []struct{ method, id string }{{"GET", opID(p.Get)}, {"POST", opID(p.Post)}, {"PATCH", opID(p.Patch)}, {"DELETE", opID(p.Delete)}} {
			key := pair.method + " " + path
			if id, ok := expected[key]; ok && pair.id == id {
				found[key] = true
			}
		}
	}
	for key := range expected {
		if !found[key] {
			t.Errorf("missing planning contract operation %s", key)
		}
	}
}

func TestPlanningContractNullableFieldsAndConstraints(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	schemas := h.OpenAPI().Components.Schemas.Map()
	for _, field := range []struct{ schema, name string }{{"GoalDTO", "deadline"}, {"MicrotaskDTO", "goalId"}, {"MicrotaskDTO", "completedAt"}, {"CreateMicrotaskRequest", "goalId"}, {"UpdateGoalRequest", "deadline"}, {"UpdateMicrotaskRequest", "goalId"}} {
		p := schemas[field.schema].Properties[field.name]
		if p == nil || (!p.Nullable && len(p.AnyOf) == 0) {
			t.Errorf("%s.%s must document JSON null", field.schema, field.name)
		}
	}
	for _, field := range []struct{ schema, name string }{{"GoalDTO", "deadline"}, {"MicrotaskDTO", "goalId"}, {"MicrotaskDTO", "completedAt"}} {
		if !slices.Contains(schemas[field.schema].Required, field.name) {
			t.Errorf("%s.%s must be present even when null", field.schema, field.name)
		}
	}
	for _, name := range []string{"Priority", "CognitiveLoad", "Emotion", "MoodEntryKind"} {
		if schemas[name] == nil || len(schemas[name].Enum) == 0 {
			t.Errorf("missing enum component %s", name)
		}
	}
	for _, name := range []string{"MicrotaskDTO", "CreateMicrotaskRequest", "UpdateMicrotaskRequest"} {
		item := schemas[name].Properties["tags"].Items
		if item.MaxLength == nil || *item.MaxLength != 40 {
			t.Errorf("%s tags must document 40 characters per tag", name)
		}
	}
}

func opID(op *huma.Operation) string {
	if op == nil {
		return ""
	}
	return op.OperationID
}
