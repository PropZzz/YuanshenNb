package api_test

import (
	"slices"
	"testing"

	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
)

func TestReviewSummaryContractIsProtectedAndDocumentsNullableEmptyValues(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("2.0.0"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	path := h.OpenAPI().Paths["/api/v1/review/summary"]
	if path == nil || path.Get == nil {
		t.Fatal("missing GET /api/v1/review/summary contract")
	}
	op := path.Get
	if op.OperationID != "getReviewSummary" || len(op.Security) != 1 || op.Security[0]["BearerAuth"] == nil {
		t.Fatalf("review summary must use its stable operation ID and bearer authentication: %+v", op)
	}
	for _, status := range []string{"200", "401", "422"} {
		if op.Responses[status] == nil {
			t.Fatalf("missing review response status %s", status)
		}
	}
	for _, name := range []string{"from", "to"} {
		found := false
		for _, param := range op.Parameters {
			if param.Name == name {
				found = param.In == "query" && param.Required && param.Schema.Format == "date"
			}
		}
		if !found {
			t.Fatalf("%s must be a required local date query parameter", name)
		}
	}
	schemas := h.OpenAPI().Components.Schemas.Map()
	for _, field := range []struct{ schema, name string }{
		{"ReviewScheduleSummary", "completionRate"},
		{"ReviewEnergySummary", "averageScore"},
		{"ReviewEnergySummary", "peakDay"},
		{"ReviewEnergySummary", "lowestDay"},
		{"ReviewWearableSummary", "latestWearableSyncAt"},
		{"ReviewWearableSummary", "latestWearableRecordedAt"},
		{"ReviewWearableSummary", "latestReplaySeedAt"},
	} {
		s := schemas[field.schema]
		if s == nil || s.Properties[field.name] == nil {
			t.Fatalf("missing schema field %s.%s", field.schema, field.name)
		}
		p := s.Properties[field.name]
		if !slices.Contains(s.Required, field.name) || (len(p.AnyOf) == 0 && !p.Nullable) {
			t.Fatalf("empty %s.%s must be present and nullable: %+v", field.schema, field.name, p)
		}
	}
}

func TestBiometricBatchContractDocumentsTwoMiBPayloadLimit(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("2.0.0"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	op := h.OpenAPI().Paths["/api/v1/biometrics/samples/batch"].Post
	if op.MaxBodyBytes != 2<<20 || op.Responses["413"] == nil || op.Description == "" {
		t.Fatalf("batch contract must document its 2 MiB body limit and status 413: %+v", op)
	}
}
