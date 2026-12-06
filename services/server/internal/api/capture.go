package api

import (
	"context"
	"net/http"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
)

const CaptureParsePath = "/api/v1/schedule/capture/parse"
const DefaultAICaptureMaxBodyBytes int64 = 6 << 20

type AICaptureCapabilitiesResponse struct {
	ConfigSource            string     `json:"configSource" enum:"user_profile,system_default,none"`
	ActiveProfileID         *uuid.UUID `json:"activeProfileId,omitempty" format:"uuid"`
	ActiveProfileName       string     `json:"activeProfileName,omitempty"`
	SystemDefaultAvailable  bool       `json:"systemDefaultAvailable"`
	Enabled                 bool       `json:"enabled"`
	Provider                string     `json:"provider" enum:"disabled,gemini,openai_compat"`
	SupportsText            bool       `json:"supportsText"`
	SupportsImage           bool       `json:"supportsImage"`
	SupportsAudio           bool       `json:"supportsAudio"`
	SupportedAudioMimeTypes []string   `json:"supportedAudioMimeTypes" doc:"当前 Provider/ASR 可处理的音频容器；无语音能力时为空数组"`
	MaxAttachments          int        `json:"maxAttachments"`
	MaxImageBytes           int        `json:"maxImageBytes"`
	MaxAudioBytes           int        `json:"maxAudioBytes"`
	MaxAudioSeconds         int        `json:"maxAudioSeconds"`
}
type CaptureAttachment struct {
	Kind       string `json:"kind" enum:"image,audio"`
	MimeType   string `json:"mimeType" enum:"image/jpeg,image/png,image/webp,audio/mp4,audio/m4a,audio/mpeg,audio/webm,audio/ogg,audio/wav"`
	DataBase64 string `json:"dataBase64" minLength:"1" maxLength:"4194304"`
}
type CaptureConflict struct {
	ItemID         uuid.UUID   `json:"itemId" format:"uuid"`
	Title          string      `json:"title"`
	StartAt        time.Time   `json:"startAt" format:"date-time"`
	EndAt          time.Time   `json:"endAt" format:"date-time"`
	Flexibility    Flexibility `json:"flexibility"`
	IsHardConflict bool        `json:"isHardConflict"`
}
type CaptureEnergyAdvice struct {
	PredictedScore int           `json:"predictedScore" minimum:"0" maximum:"100"`
	Tier           EnergyTier    `json:"tier"`
	DataFreshness  DataFreshness `json:"dataFreshness"`
	Summary        string        `json:"summary"`
}

// CaptureDraft has the editable schedule creation fields. All advisory fields are
// recomputed by the server; previousDrafts never grants authority to write data.
type CaptureDraft struct {
	CreateScheduleItemRequest
	MissingFields   []string              `json:"missingFields" items:"title,notes,category,cognitiveLoad,flexibility,startAt,endAt,deadlineAt,reminderMinutes,presentation"`
	Conflicts       []CaptureConflict     `json:"conflicts"`
	EnergyAdvice    *CaptureEnergyAdvice  `json:"energyAdvice,omitempty"`
	SuggestedAction string                `json:"suggestedAction" enum:"create_direct,confirm_overlap,trigger_rescue"`
	RescuePrefill   *RescueOptionsRequest `json:"rescuePrefill,omitempty"`
}
type AICaptureParseRequest struct {
	Text           string              `json:"text,omitempty" maxLength:"12000"`
	Attachments    []CaptureAttachment `json:"attachments,omitempty" maxItems:"3"`
	ClientNow      time.Time           `json:"clientNow" format:"date-time"`
	Timezone       string              `json:"timezone" minLength:"1" maxLength:"100"`
	PreviousDrafts []CaptureDraft      `json:"previousDrafts,omitempty" maxItems:"20"`
}
type AICaptureParseResponse struct {
	Transcript string         `json:"transcript"`
	Drafts     []CaptureDraft `json:"drafts" minItems:"1" maxItems:"20"`
	Warnings   []string       `json:"warnings"`
}
type AICaptureCapabilitiesOutput struct{ Body AICaptureCapabilitiesResponse }
type AICaptureParseInput struct{ Body AICaptureParseRequest }
type AICaptureParseOutput struct{ Body AICaptureParseResponse }
type CaptureHandlers interface {
	GetCaptureCapabilities(context.Context, *struct{}) (*AICaptureCapabilitiesOutput, error)
	ParseCapture(context.Context, *AICaptureParseInput) (*AICaptureParseOutput, error)
}

func registerCaptureRoutes(h huma.API, impl CaptureHandlers, limit int64) {
	if limit <= 0 {
		limit = DefaultAICaptureMaxBodyBytes
	}
	huma.Register(h, huma.Operation{OperationID: "getCaptureCapabilities", Method: http.MethodGet, Path: "/api/v1/schedule/capture/capabilities", Tags: []string{"Schedule"}, Summary: "获取多模态 AI 快速录入能力（无密钥时诚实禁用）", Errors: []int{401}}, pick(impl, impl == nil, func(x CaptureHandlers) func(context.Context, *struct{}) (*AICaptureCapabilitiesOutput, error) {
		return x.GetCaptureCapabilities
	}))
	huma.Register(h, huma.Operation{OperationID: "parseCapture", Method: http.MethodPost, Path: CaptureParsePath, Tags: []string{"Schedule"}, Summary: "解析多模态输入为待确认草稿（只读，不写入日程）", MaxBodyBytes: limit, Errors: []int{401, 413, 422, 429, 502, 503, 504}}, pick(impl, impl == nil, func(x CaptureHandlers) func(context.Context, *AICaptureParseInput) (*AICaptureParseOutput, error) {
		return x.ParseCapture
	}))
}
