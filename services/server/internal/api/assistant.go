package api

import (
	"context"
	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
	"net/http"
	"time"
)

type AIProviderConfigDTO struct {
	ID             uuid.UUID `json:"id" format:"uuid"`
	Name           string    `json:"name"`
	IsActive       bool      `json:"isActive"`
	ProviderKind   string    `json:"providerKind" enum:"gemini,openai_compat"`
	BaseURL        string    `json:"baseUrl"`
	Model          string    `json:"model"`
	APIKeyMask     string    `json:"apiKeyMask"`
	SupportsVision bool      `json:"supportsVision"`
	SupportsAudio  bool      `json:"supportsAudio"`
	ASRBaseURL     string    `json:"asrBaseUrl"`
	ASRModel       string    `json:"asrModel"`
	ASRAPIKeyMask  string    `json:"asrApiKeyMask"`
	CreatedAt      time.Time `json:"createdAt"`
	UpdatedAt      time.Time `json:"updatedAt"`
}
type AIProviderConfigRequest struct {
	Name           string `json:"name" minLength:"1" maxLength:"100"`
	ProviderKind   string `json:"providerKind" enum:"gemini,openai_compat"`
	BaseURL        string `json:"baseUrl" minLength:"1" maxLength:"2048"`
	Model          string `json:"model" minLength:"1" maxLength:"200"`
	APIKey         string `json:"apiKey,omitempty" maxLength:"4096" doc:"创建时必填；编辑时留空保留旧密钥"`
	SupportsVision *bool  `json:"supportsVision,omitempty"`
	SupportsAudio  *bool  `json:"supportsAudio,omitempty"`
	ASRBaseURL     string `json:"asrBaseUrl,omitempty" maxLength:"2048"`
	ASRModel       string `json:"asrModel,omitempty" maxLength:"200"`
	ASRAPIKey      string `json:"asrApiKey,omitempty" maxLength:"4096"`
	Activate       bool   `json:"activate,omitempty"`
}
type AIProviderListResponse struct {
	Items                  []AIProviderConfigDTO `json:"items"`
	SystemDefaultAvailable bool                  `json:"systemDefaultAvailable"`
	ConfigSource           string                `json:"configSource" enum:"user_profile,system_default,none"`
	ActiveProfileID        *uuid.UUID            `json:"activeProfileId,omitempty" format:"uuid"`
}
type AIProviderTestRequest struct {
	ProviderID *uuid.UUID               `json:"providerId,omitempty" format:"uuid"`
	Config     *AIProviderConfigRequest `json:"config,omitempty"`
}
type AIProviderTestResponse struct {
	OK            bool   `json:"ok"`
	LatencyMs     int64  `json:"latencyMs"`
	ResolvedModel string `json:"resolvedModel"`
	ErrorMessage  string `json:"errorMessage"`
}
type AssistantSessionDTO struct {
	ID        uuid.UUID `json:"id" format:"uuid"`
	Title     string    `json:"title"`
	CreatedAt time.Time `json:"createdAt"`
	UpdatedAt time.Time `json:"updatedAt"`
}
type AssistantSessionListResponse struct {
	Items []AssistantSessionDTO `json:"items"`
}
type AssistantCreateSessionRequest struct {
	Title string `json:"title,omitempty" maxLength:"100"`
}
type AssistantRenameSessionRequest struct {
	Title string `json:"title" minLength:"1" maxLength:"100"`
}
type AssistantPreferencesDTO struct {
	SchedulingHabits []string  `json:"schedulingHabits" maxItems:"8"`
	VoiceAutoSend    bool      `json:"voiceAutoSend"`
	UpdatedAt        time.Time `json:"updatedAt" format:"date-time"`
}
type AssistantPreferencesRequest struct {
	SchedulingHabits []string `json:"schedulingHabits" maxItems:"8"`
	VoiceAutoSend    bool     `json:"voiceAutoSend"`
}

// SchemaTransformer applies constraints to individual strings, not the array.
func (AssistantPreferencesRequest) TransformSchema(r huma.Registry, s *huma.Schema) *huma.Schema {
	minLength, maxLength := 1, 80
	s.Properties["schedulingHabits"].Items.MinLength = &minLength
	s.Properties["schedulingHabits"].Items.MaxLength = &maxLength
	return s
}

type AssistantAttachmentMeta struct {
	Kind      string `json:"kind" enum:"image,audio"`
	MimeType  string `json:"mimeType"`
	SizeBytes int    `json:"sizeBytes"`
}
type AssistantToolTrace struct {
	Name       string `json:"name"`
	DurationMs int64  `json:"durationMs"`
	Summary    string `json:"summary"`
	OK         bool   `json:"ok"`
}

// Proposals carry existing authoritative business contracts; tools never apply them.
type AssistantActionProposal struct {
	ID                uuid.UUID                  `json:"id" format:"uuid"`
	Kind              string                     `json:"kind" enum:"create_schedule,update_schedule,cancel_schedule,apply_rescue,confirm_meeting"`
	Status            string                     `json:"status" enum:"pending,applied,dismissed,reverted"`
	Summary           string                     `json:"summary"`
	CreateDraft       *CaptureDraft              `json:"createDraft,omitempty"`
	Item              *ScheduleItemDTO           `json:"item,omitempty"`
	Update            *UpdateScheduleItemRequest `json:"update,omitempty"`
	Conflicts         []CaptureConflict          `json:"conflicts"`
	RescueRequest     *RescueOptionsRequest      `json:"rescueRequest,omitempty"`
	RescueOptions     *RescueOptionsResponse     `json:"rescueOptions,omitempty"`
	WorkspaceID       *uuid.UUID                 `json:"workspaceId,omitempty" format:"uuid"`
	Meeting           *ConfirmMeetingRequest     `json:"meeting,omitempty"`
	AppliedResourceID *uuid.UUID                 `json:"appliedResourceId,omitempty" format:"uuid"`
}
type AssistantMessageDTO struct {
	ID              uuid.UUID                 `json:"id" format:"uuid"`
	SessionID       uuid.UUID                 `json:"sessionId" format:"uuid"`
	Role            string                    `json:"role" enum:"user,assistant"`
	Content         string                    `json:"content"`
	Transcript      string                    `json:"transcript"`
	AttachmentsMeta []AssistantAttachmentMeta `json:"attachmentsMeta"`
	ToolTraces      []AssistantToolTrace      `json:"toolTraces"`
	ActionProposals []AssistantActionProposal `json:"actionProposals"`
	CreatedAt       time.Time                 `json:"createdAt"`
}
type AssistantMessageListResponse struct {
	Items []AssistantMessageDTO `json:"items"`
}
type AssistantSendMessageRequest struct {
	Text        string              `json:"text,omitempty" maxLength:"12000"`
	Attachments []CaptureAttachment `json:"attachments,omitempty" maxItems:"3"`
	ClientNow   time.Time           `json:"clientNow" format:"date-time"`
	Timezone    string              `json:"timezone" minLength:"1" maxLength:"100"`
	UIContext   *AssistantUIContext `json:"uiContext,omitempty"`
}

// AssistantUIContext is a user-supplied hint. Tools must verify every resource.
type AssistantUIContext struct {
	ActiveRoute       string     `json:"activeRoute,omitempty" maxLength:"100"`
	FocusedDay        string     `json:"focusedDay,omitempty" format:"date" doc:"用户当前在日历/精力页浏览的本地日期 YYYY-MM-DD"`
	SelectedItemID    *uuid.UUID `json:"selectedItemId,omitempty" format:"uuid"`
	SelectedItemTitle string     `json:"selectedItemTitle,omitempty" maxLength:"200"`
	ActiveWorkspaceID *uuid.UUID `json:"activeWorkspaceId,omitempty" format:"uuid"`
}

type AssistantStreamEvent struct {
	Type    string                 `json:"type" enum:"transcript,tool_start,tool_done,delta,done,error"`
	Payload AssistantStreamPayload `json:"payload"`
}

// Fields are populated according to the event type; the envelope is also the
// complete JSON value carried by an SSE data frame.
type AssistantStreamPayload struct {
	Text     string                        `json:"text,omitempty"`
	Name     string                        `json:"name,omitempty"`
	Label    string                        `json:"label,omitempty"`
	Trace    *AssistantToolTrace           `json:"trace,omitempty"`
	Content  string                        `json:"content,omitempty"`
	Response *AssistantSendMessageResponse `json:"response,omitempty"`
	Code     string                        `json:"code,omitempty"`
	Message  string                        `json:"message,omitempty"`
}
type AssistantSendMessageResponse struct {
	UserMessage      AssistantMessageDTO       `json:"userMessage"`
	AssistantMessage AssistantMessageDTO       `json:"assistantMessage"`
	ToolTraces       []AssistantToolTrace      `json:"toolTraces"`
	ActionProposals  []AssistantActionProposal `json:"actionProposals"`
}
type AssistantUpdateProposalRequest struct {
	Status            string     `json:"status" enum:"applied,dismissed,reverted"`
	AppliedResourceID *uuid.UUID `json:"appliedResourceId,omitempty" format:"uuid"`
}
type AIProviderListOutput struct{ Body AIProviderListResponse }
type AIProviderConfigInput struct{ Body AIProviderConfigRequest }
type AIProviderUpdateInput struct {
	ID   uuid.UUID `path:"id"`
	Body AIProviderConfigRequest
}
type AIProviderOutput struct{ Body AIProviderConfigDTO }
type AIProviderTestInput struct{ Body AIProviderTestRequest }
type AIProviderTestOutput struct{ Body AIProviderTestResponse }
type AssistantIDInput struct {
	ID uuid.UUID `path:"id"`
}
type AssistantSessionsOutput struct{ Body AssistantSessionListResponse }
type AssistantCreateSessionInput struct {
	Body *AssistantCreateSessionRequest
}
type AssistantSessionOutput struct{ Body AssistantSessionDTO }
type AssistantRenameSessionInput struct {
	ID   uuid.UUID `path:"id"`
	Body AssistantRenameSessionRequest
}
type AssistantPreferencesInput struct{ Body AssistantPreferencesRequest }
type AssistantPreferencesOutput struct{ Body AssistantPreferencesDTO }
type AssistantMessagesOutput struct{ Body AssistantMessageListResponse }
type AssistantSendMessageInput struct {
	ID   uuid.UUID `path:"id"`
	Body AssistantSendMessageRequest
}
type AssistantSendMessageOutput struct{ Body AssistantSendMessageResponse }
type AssistantUpdateProposalInput struct {
	ID         uuid.UUID `path:"id"`
	MessageID  uuid.UUID `path:"messageId"`
	ProposalID uuid.UUID `path:"proposalId"`
	Body       AssistantUpdateProposalRequest
}
type AssistantProposalOutput struct{ Body AssistantActionProposal }
type AssistantHandlers interface {
	GetAssistantPreferences(context.Context, *struct{}) (*AssistantPreferencesOutput, error)
	UpdateAssistantPreferences(context.Context, *AssistantPreferencesInput) (*AssistantPreferencesOutput, error)
	RenameAssistantSession(context.Context, *AssistantRenameSessionInput) (*AssistantSessionOutput, error)
	ListAIProviders(context.Context, *struct{}) (*AIProviderListOutput, error)
	CreateAIProvider(context.Context, *AIProviderConfigInput) (*AIProviderOutput, error)
	UpdateAIProvider(context.Context, *AIProviderUpdateInput) (*AIProviderOutput, error)
	DeleteAIProvider(context.Context, *AssistantIDInput) (*struct{}, error)
	ActivateAIProvider(context.Context, *AssistantIDInput) (*struct{}, error)
	UseSystemAIProvider(context.Context, *struct{}) (*struct{}, error)
	TestAIProvider(context.Context, *AIProviderTestInput) (*AIProviderTestOutput, error)
	ListAssistantSessions(context.Context, *struct{}) (*AssistantSessionsOutput, error)
	CreateAssistantSession(context.Context, *AssistantCreateSessionInput) (*AssistantSessionOutput, error)
	DeleteAssistantSession(context.Context, *AssistantIDInput) (*struct{}, error)
	ListAssistantMessages(context.Context, *AssistantIDInput) (*AssistantMessagesOutput, error)
	SendAssistantMessage(context.Context, *AssistantSendMessageInput) (*AssistantSendMessageOutput, error)
	UpdateAssistantProposal(context.Context, *AssistantUpdateProposalInput) (*AssistantProposalOutput, error)
}

func registerAssistantRoutes(h huma.API, x AssistantHandlers) {
	op := func(id, method, path, summary string) huma.Operation {
		return huma.Operation{OperationID: id, Method: method, Path: "/api/v1/assistant" + path, Tags: []string{"Assistant"}, Summary: summary, Errors: []int{401, 404, 409, 422, 429, 502, 503, 504}}
	}
	huma.Register(h, op("getAssistantPreferences", http.MethodGet, "/preferences", "读取个人排程习惯与语音偏好"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *struct{}) (*AssistantPreferencesOutput, error) {
		return x.GetAssistantPreferences
	}))
	huma.Register(h, op("updateAssistantPreferences", http.MethodPut, "/preferences", "保存个人排程习惯与语音偏好"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantPreferencesInput) (*AssistantPreferencesOutput, error) {
		return x.UpdateAssistantPreferences
	}))
	huma.Register(h, op("renameAssistantSession", http.MethodPatch, "/sessions/{id}", "重命名个人对话"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantRenameSessionInput) (*AssistantSessionOutput, error) {
		return x.RenameAssistantSession
	}))
	huma.Register(h, op("listAIProviders", http.MethodGet, "/providers", "列出脱敏 AI 配置"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *struct{}) (*AIProviderListOutput, error) {
		return x.ListAIProviders
	}))
	huma.Register(h, op("createAIProvider", http.MethodPost, "/providers", "创建加密 AI 配置"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AIProviderConfigInput) (*AIProviderOutput, error) {
		return x.CreateAIProvider
	}))
	huma.Register(h, op("updateAIProvider", http.MethodPatch, "/providers/{id}", "编辑 AI 配置，留空密钥保持原值"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AIProviderUpdateInput) (*AIProviderOutput, error) {
		return x.UpdateAIProvider
	}))
	huma.Register(h, op("deleteAIProvider", http.MethodDelete, "/providers/{id}", "删除个人 AI 配置"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantIDInput) (*struct{}, error) {
		return x.DeleteAIProvider
	}))
	huma.Register(h, op("activateAIProvider", http.MethodPost, "/providers/{id}/activate", "启用个人 AI 配置"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantIDInput) (*struct{}, error) {
		return x.ActivateAIProvider
	}))
	huma.Register(h, op("useSystemAIProvider", http.MethodPost, "/providers/use-system-default", "回退服务端默认 AI 配置"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *struct{}) (*struct{}, error) {
		return x.UseSystemAIProvider
	}))
	huma.Register(h, op("testAIProvider", http.MethodPost, "/providers/test", "真实测试 AI 连通性"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AIProviderTestInput) (*AIProviderTestOutput, error) {
		return x.TestAIProvider
	}))
	huma.Register(h, op("listAssistantSessions", http.MethodGet, "/sessions", "列出个人对话"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *struct{}) (*AssistantSessionsOutput, error) {
		return x.ListAssistantSessions
	}))
	huma.Register(h, op("createAssistantSession", http.MethodPost, "/sessions", "创建对话"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantCreateSessionInput) (*AssistantSessionOutput, error) {
		return x.CreateAssistantSession
	}))
	huma.Register(h, op("deleteAssistantSession", http.MethodDelete, "/sessions/{id}", "删除个人对话与历史"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantIDInput) (*struct{}, error) {
		return x.DeleteAssistantSession
	}))
	huma.Register(h, op("listAssistantMessages", http.MethodGet, "/sessions/{id}/messages", "获取对话历史与提案状态"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantIDInput) (*AssistantMessagesOutput, error) {
		return x.ListAssistantMessages
	}))
	send := op("sendAssistantMessage", http.MethodPost, "/sessions/{id}/messages", "发送多模态消息，工具只读并生成待确认提案")
	send.MaxBodyBytes = 6 << 20
	send.Errors = append(send.Errors, 413)
	huma.Register(h, send, pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantSendMessageInput) (*AssistantSendMessageOutput, error) {
		return x.SendAssistantMessage
	}))
	huma.Register(h, op("updateAssistantProposal", http.MethodPatch, "/sessions/{id}/messages/{messageId}/proposals/{proposalId}", "幂等记录已执行、已忽略或已撤销的提案"), pick(x, x == nil, func(x AssistantHandlers) func(context.Context, *AssistantUpdateProposalInput) (*AssistantProposalOutput, error) {
		return x.UpdateAssistantProposal
	}))
}
