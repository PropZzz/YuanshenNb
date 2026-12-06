package apiadapter

import (
	"context"
	"errors"

	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
)

type Capture struct{ service *aicapture.Service }

func NewCapture(service *aicapture.Service) *Capture { return &Capture{service: service} }
func (c *Capture) GetCaptureCapabilities(ctx context.Context, _ *struct{}) (*api.AICaptureCapabilitiesOutput, error) {
	if auth.UserID(ctx) == uuid.Nil {
		return nil, api.NewProblem(401, api.ErrUnauthorized, "valid bearer token required")
	}
	out, err := c.service.CapabilitiesFor(ctx, auth.UserID(ctx))
	if err != nil {
		return nil, api.NewProblem(500, api.ErrInternalServer, "AI configuration could not be loaded")
	}
	return &api.AICaptureCapabilitiesOutput{Body: out}, nil
}
func (c *Capture) ParseCapture(ctx context.Context, in *api.AICaptureParseInput) (*api.AICaptureParseOutput, error) {
	user := auth.UserID(ctx)
	if user == uuid.Nil {
		return nil, api.NewProblem(401, api.ErrUnauthorized, "valid bearer token required")
	}
	out, err := c.service.Parse(ctx, user, in.Body)
	if err != nil {
		switch {
		case errors.Is(err, aicapture.ErrDisabled):
			return nil, api.NewProblem(503, api.ErrAICaptureDisabled, "AI capture is not configured; use manual capture")
		case errors.Is(err, aicapture.ErrPayload):
			return nil, api.NewProblem(413, api.ErrPayloadTooLarge, "each attachment must be at most 3 MiB decoded")
		case errors.Is(err, aicapture.ErrValidation):
			return nil, api.NewProblem(422, api.ErrValidationFailed, "capture text, timezone, media or editable drafts are invalid or unsupported by the configured provider")
		case errors.Is(err, aicapture.ErrRateLimited):
			return nil, api.NewProblem(429, api.ErrTooManyRequests, "AI capture request limit reached; retry later")
		case errors.Is(err, aicapture.ErrTimeout):
			return nil, api.NewProblem(504, api.ErrAIUpstreamTimeout, "AI provider timed out; retry or use manual capture")
		case errors.Is(err, aicapture.ErrUpstream):
			return nil, api.NewProblem(502, api.ErrAIUpstreamFailed, "AI provider returned an unavailable or invalid response")
		default:
			return nil, api.NewProblem(500, api.ErrInternalServer, "capture context could not be loaded")
		}
	}
	return &api.AICaptureParseOutput{Body: out}, nil
}
