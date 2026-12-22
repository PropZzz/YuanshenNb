// Package apiadapter translates the fixed HTTP contracts into domain services.
package apiadapter

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/danielgtaylor/huma/v2"
	"github.com/google/uuid"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/realtime"
)

type Auth struct {
	SendResetMail auth.CodeSender
	SendMail      auth.CodeSender
	service       *auth.Service
	hub           *realtime.Hub
	cfg           config.Config
	OnChange      func(context.Context, uuid.UUID)
}

func NewAuth(service *auth.Service, hub *realtime.Hub, cfg config.Config) *Auth {
	return &Auth{SendResetMail: cfg.ResetSender(), SendMail: cfg.RegistrationSender(), service: service, hub: hub, cfg: cfg}
}
func (a *Auth) Middleware(ctx huma.Context, next func(huma.Context)) {
	parts := strings.Fields(ctx.Header("Authorization"))
	if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") {
		reject(ctx)
		return
	}
	id, err := auth.VerifyAccessToken(parts[1], a.cfg.JWTSecret, time.Now())
	if err != nil {
		reject(ctx)
		return
	}
	next(huma.WithContext(ctx, auth.WithUser(ctx.Context(), id)))
}
func reject(ctx huma.Context) {
	ctx.SetHeader("Content-Type", "application/problem+json")
	ctx.SetHeader("WWW-Authenticate", "Bearer")
	ctx.SetStatus(401)
	json.NewEncoder(ctx.BodyWriter()).Encode(api.NewProblem(401, api.ErrUnauthorized, "valid bearer token required"))
}
func problem(err error) error {
	if err == nil {
		return nil
	}
	switch {
	case errors.Is(err, auth.ErrCredentials):
		return api.NewProblem(401, api.ErrInvalidCredentials, "email or password is incorrect")
	case errors.Is(err, auth.ErrUnauthorized):
		return api.NewProblem(401, api.ErrUnauthorized, "session is not valid")
	case errors.Is(err, auth.ErrRefresh):
		return api.NewProblem(401, api.ErrInvalidRefreshToken, "refresh token is not valid")
	case errors.Is(err, auth.ErrTokenReuse):
		return api.NewProblem(401, api.ErrTokenReuseDetected, "refresh token reuse revoked this session family")
	case errors.Is(err, auth.ErrEmailExists):
		return api.NewProblem(409, api.ErrEmailAlreadyExists, "email is already registered")
	case errors.Is(err, auth.ErrValidation):
		return api.NewProblem(422, api.ErrValidationFailed, "profile fields are invalid")
	case errors.Is(err, auth.ErrSessionNotFound):
		return api.NewProblem(404, api.ErrNotFound, "session family was not found")
	}
	var p *api.ProblemDetail
	if errors.As(err, &p) {
		return p
	}
	slog.Error("request failed", "error", err)
	return api.NewProblem(500, api.ErrInternalServer, "request could not be completed")
}
func userDTO(u auth.User) api.UserProfile {
	return api.UserProfile{ID: u.ID, Email: u.Email, DisplayName: u.DisplayName, Timezone: u.Timezone, ThemeMode: api.ThemeMode(u.ThemeMode), CreatedAt: u.CreatedAt, UpdatedAt: u.UpdatedAt}
}
func (a *Auth) tokens(t auth.Tokens, status int) *api.AuthTokensOutput {
	return &api.AuthTokensOutput{Status: status, SetCookie: []string{(&http.Cookie{Name: "rc_refresh_token", Value: t.RefreshToken, Path: "/api/v1/auth", HttpOnly: true, Secure: a.cfg.CookieSecure, SameSite: http.SameSiteLaxMode, MaxAge: int(a.cfg.RefreshTokenTTL.Seconds())}).String()}, Body: api.AuthTokensResponse{AccessToken: t.AccessToken, RefreshToken: t.RefreshToken, ExpiresInSeconds: t.ExpiresInSeconds, User: userDTO(t.User)}}
}
func (a *Auth) SendRegistrationCode(ctx context.Context, in *api.CodeInput) (*api.CodeOutput, error) {
	return codeReceipt(a.service.SendRegistrationCode(ctx, in.Body.Email, a.SendMail))
}
func (a *Auth) SendResetCode(ctx context.Context, in *api.CodeInput) (*api.CodeOutput, error) {
	return codeReceipt(a.service.SendResetCode(ctx, in.Body.Email, a.SendResetMail))
}
func (a *Auth) ResetPassword(ctx context.Context, in *api.ResetInput) (*api.ResetOutput, error) {
	b := in.Body
	err := a.service.ResetPassword(ctx, b.Email, b.VerificationCode, b.NewPassword)
	if errors.Is(err, auth.ErrCodeInvalid) {
		return nil, api.NewProblem(422, api.ErrValidationFailed, auth.ErrCodeInvalid.Error())
	}
	if err != nil {
		return nil, problem(err)
	}
	return &api.ResetOutput{Body: api.PasswordResetReceipt{OK: true}}, nil
}
func codeReceipt(err error) (*api.CodeOutput, error) {
	switch {
	case errors.Is(err, auth.ErrSendUnavailable):
		return nil, api.NewProblem(503, api.ErrServiceUnavailable, "邮件服务暂不可用")
	case errors.Is(err, auth.ErrSendLimited):
		return nil, api.NewProblem(429, api.ErrTooManyRequests, "请求频繁，请稍后再试")
	case err != nil:
		return nil, problem(err)
	}
	return &api.CodeOutput{Body: api.RegistrationCodeReceipt{RetryAfterSeconds: 60, ExpiresInSeconds: 300}}, nil
}
func (a *Auth) RegisterUser(ctx context.Context, in *api.RegisterInput) (*api.AuthTokensOutput, error) {
	b := in.Body
	t, e := a.service.RegisterVerified(ctx, b.Email, b.DisplayName, b.Password, b.Timezone, b.DeviceName, b.VerificationCode)
	if errors.Is(e, auth.ErrCodeInvalid) {
		return nil, api.NewProblem(422, api.ErrValidationFailed, auth.ErrCodeInvalid.Error())
	}
	if e != nil {
		return nil, problem(e)
	}
	return a.tokens(t, 201), nil
}
func (a *Auth) LoginUser(ctx context.Context, in *api.LoginInput) (*api.AuthTokensOutput, error) {
	b := in.Body
	t, e := a.service.Login(ctx, b.Email, b.Password, b.DeviceName)
	if e != nil {
		return nil, problem(e)
	}
	return a.tokens(t, 200), nil
}
func (a *Auth) RefreshTokens(ctx context.Context, in *api.RefreshInput) (*api.AuthTokensOutput, error) {
	token, device := in.RefreshCookie, ""
	if in.Body != nil {
		if in.Body.RefreshToken != "" {
			token = in.Body.RefreshToken
		}
		device = in.Body.DeviceName
	}
	t, e := a.service.Refresh(ctx, token, device)
	if e != nil {
		return nil, problem(e)
	}
	return a.tokens(t, 200), nil
}
func (a *Auth) LogoutUser(ctx context.Context, in *api.LogoutInput) (*api.LogoutOutput, error) {
	token := in.RefreshCookie
	if in.Body != nil && in.Body.RefreshToken != "" {
		token = in.Body.RefreshToken
	}
	if e := a.service.Logout(ctx, auth.UserID(ctx), token); e != nil {
		return nil, problem(e)
	}
	return &api.LogoutOutput{Status: 204, SetCookie: []string{(&http.Cookie{Name: "rc_refresh_token", Path: "/api/v1/auth", HttpOnly: true, Secure: a.cfg.CookieSecure, SameSite: http.SameSiteLaxMode, MaxAge: -1, Expires: time.Unix(1, 0)}).String()}}, nil
}
func (a *Auth) GetCurrentUser(ctx context.Context, _ *struct{}) (*api.UserProfileOutput, error) {
	u, e := a.service.Me(ctx, auth.UserID(ctx))
	if e != nil {
		return nil, problem(e)
	}
	return &api.UserProfileOutput{Body: userDTO(u)}, nil
}

func (a *Auth) ListAuthSessions(ctx context.Context, in *api.ListAuthSessionsInput) (*api.AuthSessionListOutput, error) {
	sessions, err := a.service.ListSessions(ctx, auth.UserID(ctx), in.RefreshCookie)
	if err != nil {
		return nil, problem(err)
	}
	items := make([]api.AuthSessionDTO, 0, len(sessions))
	for _, session := range sessions {
		items = append(items, api.AuthSessionDTO{FamilyID: session.FamilyID, DeviceName: session.DeviceName, CreatedAt: session.CreatedAt, LastRefreshedAt: session.LastRefreshedAt, ExpiresAt: session.ExpiresAt, Current: session.Current})
	}
	return &api.AuthSessionListOutput{Body: api.AuthSessionListResponse{Items: items}}, nil
}

func (a *Auth) RevokeAuthSession(ctx context.Context, in *api.RevokeAuthSessionInput) (*struct{}, error) {
	if err := a.service.RevokeSession(ctx, auth.UserID(ctx), in.FamilyID); err != nil {
		return nil, problem(err)
	}
	return nil, nil
}
func (a *Auth) UpdateCurrentUser(ctx context.Context, in *api.UpdateMeInput) (*api.UserProfileOutput, error) {
	var theme *string
	if in.Body.ThemeMode != nil {
		v := string(*in.Body.ThemeMode)
		theme = &v
	}
	u, e := a.service.Update(ctx, auth.UserID(ctx), in.Body.DisplayName, in.Body.Timezone, theme)
	if e != nil {
		return nil, problem(e)
	}
	if a.OnChange != nil {
		a.OnChange(ctx, u.ID)
	}
	return &api.UserProfileOutput{Body: userDTO(u)}, nil
}
func (a *Auth) IssueWsTicket(ctx context.Context, _ *struct{}) (*api.WsTicketOutput, error) {
	ticket, expires, e := a.hub.Issue(ctx, auth.UserID(ctx))
	if e != nil {
		return nil, problem(e)
	}
	return &api.WsTicketOutput{Body: api.WsTicketResponse{Ticket: ticket, ExpiresAt: expires}}, nil
}
