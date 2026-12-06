package api_test

import (
	"net/http"
	"strconv"
	"testing"

	"github.com/danielgtaylor/huma/v2/adapters/humachi"
	"github.com/go-chi/chi/v5"
	"github.com/shixu-app/server/internal/api"
)

func TestCaptureContract(t *testing.T) {
	h := humachi.New(chi.NewRouter(), api.NewHumaConfig("test"))
	api.RegisterContractRoutes(h, api.RouteHandlers{}, api.RouteOptions{AllowUnimplementedStubs: true})
	for _, path := range []string{"/api/v1/schedule/capture/capabilities", "/api/v1/schedule/capture/parse"} {
		item := h.OpenAPI().Paths[path]
		if item == nil {
			t.Fatalf("missing capture route %s", path)
		}
		op := item.Get
		if op == nil {
			op = item.Post
		}
		if len(op.Security) == 0 || len(op.Tags) != 1 || op.Tags[0] != "Schedule" {
			t.Fatalf("capture route lacks auth or Schedule tag: %+v", op)
		}
	}
	op := h.OpenAPI().Paths["/api/v1/schedule/capture/parse"].Post
	for _, status := range []int{http.StatusUnauthorized, 413, 422, 429, 502, 503, 504} {
		if op.Responses[strconv.Itoa(status)] == nil {
			t.Fatalf("missing capture error %d", status)
		}
	}
}
