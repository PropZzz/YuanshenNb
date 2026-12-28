import createClient, { type Middleware } from "openapi-fetch";
import type { components, paths } from "@/api/schema";
import { parseProblemDetail, type ErrorCode, type ProblemDetail } from "@/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { handleGuestPreviewRequest } from "@/features/auth/guest-preview-api";

export type ApiComponents = components["schemas"];
export type { ProblemDetail, ErrorCode };
export type HealthResponse = ApiComponents["HealthResponse"];

const PUBLIC_AUTH_PATHS = new Set([
  "/api/v1/auth/login",
  "/api/v1/auth/register",
  "/api/v1/auth/registration-code",
  "/api/v1/auth/password-reset-code",
  "/api/v1/auth/password-reset",
  "/api/v1/auth/refresh",
]);

export interface CreateApiClientOptions {
  baseUrl?: string;
  fetch?: typeof globalThis.fetch;
  onSessionExpired?: (code: ErrorCode) => void;
}

interface RequestSession { ownerId: string | undefined; accessToken: string | null; epoch: number }
interface RefreshFlight { session: RequestSession; promise: Promise<string | null> }

export function createApiClient(clientOptions: CreateApiClientOptions = {}) {
  const baseUrl = clientOptions.baseUrl ?? import.meta.env.VITE_API_BASE_URL ?? (typeof window !== "undefined" ? window.location.origin : "");
  const customFetch = clientOptions.fetch;
  const pendingRequests = new Map<string, RequestSession & { request: Request }>();
  let refreshFlight: RefreshFlight | null = null;
  function isCurrentSession(session: RequestSession) {
    const auth = useAuthStore.getState();
    return auth.status === "authenticated" && auth.user?.id === session.ownerId && auth.sessionEpoch === session.epoch;
  }

  type Route = "/api/v1/assistant/sessions/{id}/messages/stream";
  type Operation = paths[Route]["post"];
  type DeviceEnvelope = {directProtocol:"openai_compat"|"gemini";input:ApiComponents["AssistantSendMessageRequest"]}|{replyId:string;raw:string};
  type Extended = Omit<paths, Route> & Record<Route, {post: Omit<Operation,"requestBody"> & {requestBody:{content:{"application/json":ApiComponents["AssistantSendMessageRequest"]|DeviceEnvelope}}}}>;
  const client = createClient<Extended>({
    baseUrl,
    credentials: "include",
    fetch: (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(input instanceof Request ? input.url : String(input), baseUrl);
      if (useAuthStore.getState().status === "guest" && !PUBLIC_AUTH_PATHS.has(url.pathname)) {
        return handleGuestPreviewRequest(input, init);
      }
      return (customFetch ?? globalThis.fetch)(input, init);
    },
    querySerializer: {
      array: {
        style: "form",
        explode: false,
      },
    },
  });

  async function refreshSessionSingleFlight(fetchFn: typeof globalThis.fetch, session: RequestSession): Promise<string | null> {
    if (!isCurrentSession(session)) return null;
    if (refreshFlight && refreshFlight.session.ownerId === session.ownerId && refreshFlight.session.epoch === session.epoch) {
      return refreshFlight.promise;
    }

    const flight: RefreshFlight = { session, promise: Promise.resolve(null) };
    refreshFlight = flight;
    flight.promise = (async () => {
      try {
        const refreshUrl = `${baseUrl.replace(/\/$/, "")}/api/v1/auth/refresh`;
        const res = await fetchFn(refreshUrl, {
          method: "POST",
          credentials: "include",
          headers: {
            "Content-Type": "application/json",
          },
          body: JSON.stringify({}),
        });

        const payload = await res.clone().json().catch(() => null);
        if (!isCurrentSession(session)) return null;
        if (!res.ok) {
          const problem = parseProblemDetail(res, payload);
          if (res.status === 401 || res.status === 403) {
            useAuthStore.getState().clearSession();
            clientOptions.onSessionExpired?.(problem.code);
          }
          return null;
        }

        const tokens = payload as ApiComponents["AuthTokensResponse"] | null;
        if (!tokens || typeof tokens.accessToken !== "string" || !tokens.user || tokens.user.id !== session.ownerId) {
          useAuthStore.getState().clearSession();
          clientOptions.onSessionExpired?.("INVALID_REFRESH_TOKEN");
          return null;
        }

        useAuthStore.getState().setSession(tokens.accessToken, tokens.user, "refresh");
        return tokens.accessToken;
      } catch {
        return null;
      } finally {
        if (refreshFlight === flight) refreshFlight = null;
      }
    })();

    return flight.promise;
  }

  const authMiddleware: Middleware = {
    async onRequest({ request, schemaPath, id }) {
      if ((useAuthStore.getState().status !== "guest" || PUBLIC_AUTH_PATHS.has(schemaPath)) && typeof navigator !== "undefined" && !navigator.onLine && request.method !== "GET" && request.method !== "HEAD") {
        throw new Error("当前已离线，仅可只读浏览缓存；联网后请重新确认并保存。");
      }
      if (!PUBLIC_AUTH_PATHS.has(schemaPath)) {
        const token = useAuthStore.getState().accessToken;
        if (token) {
          request.headers.set("Authorization", `Bearer ${token}`);
        }
        const auth = useAuthStore.getState();
        pendingRequests.set(id, { request: request.clone(), ownerId: auth.user?.id, accessToken: auth.accessToken, epoch: auth.sessionEpoch });
      }
      return request;
    },

    async onResponse({ response, schemaPath, options, id }) {
      const saved = pendingRequests.get(id);
      pendingRequests.delete(id);

      if (response.status !== 401 || PUBLIC_AUTH_PATHS.has(schemaPath) || !saved || !isCurrentSession(saved)) {
        return response;
      }

      const rawBody = await response.clone().json().catch(() => null);
      if (!isCurrentSession(saved)) return response;
      const problem = parseProblemDetail(response, rawBody);
      if (problem.code !== "UNAUTHORIZED") {
        return response;
      }

      const currentToken = useAuthStore.getState().accessToken;
      const newToken = currentToken && currentToken !== saved.accessToken ? currentToken : await refreshSessionSingleFlight(options.fetch, saved);
      if (!newToken || saved.request.signal.aborted || !isCurrentSession(saved) || useAuthStore.getState().accessToken !== newToken) {
        return response;
      }

      const retryRequest = new Request(saved.request, {
        headers: new Headers(saved.request.headers),
      });
      retryRequest.headers.set("Authorization", `Bearer ${newToken}`);
      return options.fetch(retryRequest);
    },

    async onError({ id }) {
      pendingRequests.delete(id);
    },
  };

  client.use(authMiddleware);
  return client;
}

export const apiClient = createApiClient();
