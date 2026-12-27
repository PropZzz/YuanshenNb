package main

import (
	"context"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/aiassistant"
	"github.com/shixu-app/server/internal/aicapture"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/apiadapter"
	"github.com/shixu-app/server/internal/auth"
	"github.com/shixu-app/server/internal/biometrics"
	"github.com/shixu-app/server/internal/config"
	"github.com/shixu-app/server/internal/engine"
	"github.com/shixu-app/server/internal/focus"
	"github.com/shixu-app/server/internal/planning"
	"github.com/shixu-app/server/internal/realtime"
	"github.com/shixu-app/server/internal/retention"
	"github.com/shixu-app/server/internal/review"
	"github.com/shixu-app/server/internal/schedule"
	"github.com/shixu-app/server/internal/workspace"
)

func newRuntimeDeps(cfg config.Config, pool *pgxpool.Pool) RouterDeps {
	energyEngine := engine.NewEnergyEngine()
	hub := realtime.NewHub(pool, cfg.CORSAllowedOrigins, cfg.WSTicketTTL)
	authService := auth.NewService(pool, cfg.JWTSecret, cfg.AccessTokenTTL, cfg.RefreshTokenTTL)
	authHTTP := apiadapter.NewAuth(authService, hub, cfg)
	biometricsService := biometrics.NewService(pool, energyEngine)
	calendar := schedule.NewService(pool)
	providers, err := aiassistant.NewProviderManager(pool, cfg, nil)
	if err != nil {
		panic("invalid AI provider encryption configuration: " + err.Error())
	}
	rescue := schedule.NewRescueService(pool, energyEngine, engine.NewRescueEngine(), biometrics.LoadInput).WithAdvisor(aiassistant.NewRescueAdvisor(pool, providers, cfg.AITimeout))
	personal := apiadapter.NewPersonal(pool, biometricsService, calendar, rescue, hub)
	team := apiadapter.NewTeam(workspace.NewService(pool, engine.NewTeamPlannerEngine(), biometricsService), personal)
	reviewHTTP := apiadapter.NewReview(review.NewService(pool))
	planningSvc := planning.NewService(pool)
	decomposeSvc := planning.NewDecomposeService(pool, planningSvc, energyEngine, engine.NewGoalPlannerEngine(), biometrics.LoadInput, providers, cfg.AITimeout)
	planningHTTP := apiadapter.NewPlanning(planningSvc, hub).WithDecompose(decomposeSvc)
	focusHTTP := apiadapter.NewFocus(focus.NewService(pool), hub)
	retentionHTTP := apiadapter.NewRetention(retention.NewService(pool))
	captureHTTP := apiadapter.NewCapture(aicapture.NewServiceWithResolver(pool, providers, cfg.AITimeout, cfg.AIRateLimitPerMinute))
	assistantService := aiassistant.NewService(pool, providers, cfg.AITimeout, cfg.AIRateLimitPerMinute)
	providers.SetEventPublisher(hub)
	assistantService.SetEventPublisher(hub)
	assistantHTTP := apiadapter.NewAssistant(assistantService, providers)
	authHTTP.OnChange = personal.Recompute
	planningHTTP.OnMoodChanged = personal.RecomputeSnapshot
	planningHTTP.OnSchedulesCreated = func(ctx context.Context, user uuid.UUID, from, to time.Time, ids []uuid.UUID) {
		personal.Mutation(ctx, user, from, to, "item_created", ids)
	}
	focusHTTP.OnFocusRecorded = personal.RecomputeSnapshot
	return RouterDeps{Pinger: pool, Handlers: api.RouteHandlers{Auth: authHTTP, Biometrics: personal, Energy: personal, Review: reviewHTTP, Planning: planningHTTP, Focus: focusHTTP, Retention: retentionHTTP, Schedule: personal, Capture: captureHTTP, Assistant: assistantHTTP, Workspaces: team}, AuthMiddleware: authHTTP.Middleware, WSHandler: hub, AssistantStreamHandler: apiadapter.NewAssistantStreamHandler(assistantService, authHTTP.Middleware, cfg.AICaptureMaxBodyBytes)}
}
