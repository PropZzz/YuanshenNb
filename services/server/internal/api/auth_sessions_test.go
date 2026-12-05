package api_test

import (
	"reflect"
	"sort"
	"testing"

	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
)

func TestAuthSessionContractsAreProtectedAndContainOnlyAuditMetadata(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("2.0.0"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	list := h.OpenAPI().Paths["/api/v1/auth/sessions"]
	revoke := h.OpenAPI().Paths["/api/v1/auth/sessions/{familyId}"]
	if list == nil || list.Get == nil || revoke == nil || revoke.Delete == nil {
		t.Fatal("missing auth session list or revoke contract")
	}
	for name, op := range map[string]struct {
		id       string
		security []map[string][]string
		statuses map[string]bool
	}{
		"list":   {list.Get.OperationID, list.Get.Security, map[string]bool{"200": list.Get.Responses["200"] != nil, "401": list.Get.Responses["401"] != nil}},
		"revoke": {revoke.Delete.OperationID, revoke.Delete.Security, map[string]bool{"204": revoke.Delete.Responses["204"] != nil, "401": revoke.Delete.Responses["401"] != nil, "404": revoke.Delete.Responses["404"] != nil}},
	} {
		wantID := map[string]string{"list": "listAuthSessions", "revoke": "revokeAuthSession"}[name]
		if op.id != wantID || len(op.security) != 1 || op.security[0]["BearerAuth"] == nil {
			t.Errorf("%s must use %s with bearer authentication: %+v", name, wantID, op)
		}
		for status, exists := range op.statuses {
			if !exists {
				t.Errorf("%s missing response %s", name, status)
			}
		}
	}
	if len(list.Get.Parameters) != 0 {
		t.Fatal("optional session-identification cookie must not become a required public parameter")
	}
	if len(revoke.Delete.Parameters) != 1 || revoke.Delete.Parameters[0].Name != "familyId" || revoke.Delete.Parameters[0].In != "path" || revoke.Delete.Parameters[0].Schema.Format != "uuid" {
		t.Fatalf("revoke must identify a UUID familyId path parameter: %+v", revoke.Delete.Parameters)
	}
	schema := h.OpenAPI().Components.Schemas.Map()["AuthSessionDTO"]
	if schema == nil {
		t.Fatal("missing AuthSessionDTO")
	}
	fields := make([]string, 0, len(schema.Properties))
	for field := range schema.Properties {
		fields = append(fields, field)
	}
	sort.Strings(fields)
	want := []string{"createdAt", "current", "deviceName", "expiresAt", "familyId", "lastRefreshedAt"}
	if !reflect.DeepEqual(fields, want) || len(schema.Required) != len(want) {
		t.Fatalf("session audit must expose exactly six required safe metadata fields: %v", fields)
	}
}

func TestMoodListContractSupportsOptionalCursor(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("2.0.0"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	op := h.OpenAPI().Paths["/api/v1/mood/entries"].Get
	found := false
	for _, param := range op.Parameters {
		if param.Name == "cursor" {
			found = param.In == "query" && !param.Required && param.Schema.Type == "string"
		}
	}
	if !found {
		t.Fatal("mood list is missing its optional keyset cursor")
	}
	schema := h.OpenAPI().Components.Schemas.Map()["MoodEntryListResponse"]
	if schema.Properties["nextCursor"] == nil || schema.Properties["nextCursor"].Type != "string" {
		t.Fatal("mood list response must expose its next page cursor")
	}
}
