package apiadapter

import (
	"context"
	"errors"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/aiassistant"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
)

type Assistant struct {
	service   *aiassistant.Service
	providers *aiassistant.ProviderManager
}

func NewAssistant(service *aiassistant.Service, providers *aiassistant.ProviderManager) *Assistant {
	return &Assistant{service, providers}
}
func assistantProblem(e error) error {
	if e == nil {
		return nil
	}
	switch {
	case errors.Is(e, aiassistant.ErrUnsupportedMedia):
		return api.NewProblem(422, api.ErrValidationFailed, "assistant_media_unsupported")
	case errors.Is(e, aiassistant.ErrNotFound):
		return api.NewProblem(404, api.ErrNotFound, "assistant resource was not found")
	case errors.Is(e, aiassistant.ErrValidation), errors.Is(e, aicapture.ErrValidation):
		return api.NewProblem(422, api.ErrValidationFailed, "assistant input or provider configuration is invalid")
	case errors.Is(e, aiassistant.ErrConflict):
		return api.NewProblem(409, api.ErrConflict, "proposal already has a different terminal state")
	case errors.Is(e, aicapture.ErrDisabled):
		return api.NewProblem(503, api.ErrAICaptureDisabled, "configure an AI provider to use the assistant")
	case errors.Is(e, aicapture.ErrPayload):
		return api.NewProblem(413, api.ErrPayloadTooLarge, "assistant media exceeds the size limit")
	case errors.Is(e, aicapture.ErrRateLimited):
		return api.NewProblem(429, api.ErrTooManyRequests, "assistant request limit reached")
	case errors.Is(e, aicapture.ErrTimeout), errors.Is(e, context.DeadlineExceeded):
		return api.NewProblem(504, api.ErrAIUpstreamTimeout, "AI provider timed out")
	case errors.Is(e, aicapture.ErrUpstream):
		return api.NewProblem(502, api.ErrAIUpstreamFailed, "AI provider returned an invalid or unavailable response")
	}
	return problem(e)
}
func assistantUser(ctx context.Context) (uuid.UUID, error) {
	user := auth.UserID(ctx)
	if user == uuid.Nil {
		return user, api.NewProblem(401, api.ErrUnauthorized, "valid bearer token required")
	}
	return user, nil
}
func (a *Assistant) GetAssistantPreferences(ctx context.Context, _ *struct{}) (*api.AssistantPreferencesOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.Preferences(ctx, user)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantPreferencesOutput{Body: out}, nil
}
func (a *Assistant) UpdateAssistantPreferences(ctx context.Context, in *api.AssistantPreferencesInput) (*api.AssistantPreferencesOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.UpdatePreferences(ctx, user, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantPreferencesOutput{Body: out}, nil
}
func (a *Assistant) RenameAssistantSession(ctx context.Context, in *api.AssistantRenameSessionInput) (*api.AssistantSessionOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.RenameSession(ctx, user, in.ID, in.Body.Title)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantSessionOutput{Body: out}, nil
}
func (a *Assistant) ListAIProviders(ctx context.Context, _ *struct{}) (*api.AIProviderListOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.providers.List(ctx, user)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AIProviderListOutput{Body: out}, nil
}
func (a *Assistant) CreateAIProvider(ctx context.Context, in *api.AIProviderConfigInput) (*api.AIProviderOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.providers.Create(ctx, user, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AIProviderOutput{Body: out}, nil
}
func (a *Assistant) UpdateAIProvider(ctx context.Context, in *api.AIProviderUpdateInput) (*api.AIProviderOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.providers.Update(ctx, user, in.ID, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AIProviderOutput{Body: out}, nil
}
func (a *Assistant) DeleteAIProvider(ctx context.Context, in *api.AssistantIDInput) (*struct{}, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	return nil, assistantProblem(a.providers.Delete(ctx, user, in.ID))
}
func (a *Assistant) ActivateAIProvider(ctx context.Context, in *api.AssistantIDInput) (*struct{}, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	return nil, assistantProblem(a.providers.Activate(ctx, user, in.ID))
}
func (a *Assistant) UseSystemAIProvider(ctx context.Context, _ *struct{}) (*struct{}, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	return nil, assistantProblem(a.providers.UseSystemDefault(ctx, user))
}
func (a *Assistant) TestAIProvider(ctx context.Context, in *api.AIProviderTestInput) (*api.AIProviderTestOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.providers.Test(ctx, user, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AIProviderTestOutput{Body: out}, nil
}
func (a *Assistant) ListAssistantSessions(ctx context.Context, _ *struct{}) (*api.AssistantSessionsOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.Sessions(ctx, user)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantSessionsOutput{Body: api.AssistantSessionListResponse{Items: out}}, nil
}
func (a *Assistant) CreateAssistantSession(ctx context.Context, in *api.AssistantCreateSessionInput) (*api.AssistantSessionOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	title := ""
	if in.Body != nil {
		title = in.Body.Title
	}
	out, e := a.service.CreateSession(ctx, user, title)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantSessionOutput{Body: out}, nil
}
func (a *Assistant) DeleteAssistantSession(ctx context.Context, in *api.AssistantIDInput) (*struct{}, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	return nil, assistantProblem(a.service.DeleteSession(ctx, user, in.ID))
}
func (a *Assistant) ListAssistantMessages(ctx context.Context, in *api.AssistantIDInput) (*api.AssistantMessagesOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.Messages(ctx, user, in.ID)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantMessagesOutput{Body: api.AssistantMessageListResponse{Items: out}}, nil
}
func (a *Assistant) SendAssistantMessage(ctx context.Context, in *api.AssistantSendMessageInput) (*api.AssistantSendMessageOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.Send(ctx, user, in.ID, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantSendMessageOutput{Body: out}, nil
}
func (a *Assistant) UpdateAssistantProposal(ctx context.Context, in *api.AssistantUpdateProposalInput) (*api.AssistantProposalOutput, error) {
	user, e := assistantUser(ctx)
	if e != nil {
		return nil, e
	}
	out, e := a.service.UpdateProposal(ctx, user, in.ID, in.MessageID, in.ProposalID, in.Body)
	if e != nil {
		return nil, assistantProblem(e)
	}
	return &api.AssistantProposalOutput{Body: out}, nil
}
