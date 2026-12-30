import { useEffect, useState, type ReactNode } from "react";
import { Navigate, useLocation } from "react-router-dom";
import { apiClient } from "@/api/client";
import { ApiError } from "@/api/errors";
import { unwrap } from "@/api/unwrap";
import { GUEST_PREVIEW_STORAGE_KEY, usableSession, useAuthStore } from "@/stores/auth-store";
import { ErrorState, LoadingState } from "@/components/ui/states";
let bootstrap: Promise<void> | null = null;
export function restoreSession(): Promise<void> {
  try {
    if (sessionStorage.getItem(GUEST_PREVIEW_STORAGE_KEY) === "1") {
      useAuthStore.getState().enterGuestPreview();
      return Promise.resolve();
    }
  } catch { /* Fall back to normal session recovery if storage is unavailable. */ }
  if (!bootstrap) bootstrap = (async () => {
    const originalState = useAuthStore.getState();
    try {
      const tokens = unwrap(await apiClient.POST("/api/v1/auth/refresh", { body: {} }));
      if (useAuthStore.getState().sessionEpoch !== originalState.sessionEpoch) return;
      if (!usableSession(tokens)) throw new Error("登录信息不完整，请重新加载或前往登录。");
      useAuthStore.getState().setSession(tokens.accessToken, tokens.user);
    } catch (error) {
      if (useAuthStore.getState().sessionEpoch !== originalState.sessionEpoch) return;
      if (error instanceof ApiError && [401,403].includes(error.status)) useAuthStore.getState().markUnauthenticated();
      else throw error;
    } finally { bootstrap = null; }
  })();
  return bootstrap;
}
export function RequireSession({ children }: { children: ReactNode }) {
  const status = useAuthStore(s => s.status);
  const location = useLocation();
  const [error, setError] = useState<unknown>(null);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => { if (status === "unknown") { let active = true; restoreSession().catch(e => { if(active) setError(e); }); return () => { active = false; }; } }, [status, attempt]);
  if (status === "unknown") return (
    <div className="min-h-screen grid place-items-center p-6">
      <div className="surface-card w-full max-w-lg">
        {error ? (
          <div className="space-y-4">
            <ErrorState error={error} retry={() => { setError(null); setAttempt(a => a + 1); }} />
            <div className="flex justify-center pb-4">
              <button
                type="button"
                className="button button-outline button-sm"
                onClick={() => useAuthStore.getState().markUnauthenticated()}
              >
                前往登录
              </button>
            </div>
          </div>
        ) : (
          <LoadingState label="正在恢复安全会话" />
        )}
      </div>
    </div>
  );
  if (status !== "authenticated" && status !== "guest") return <Navigate to="/login" replace state={{ from: `${location.pathname}${location.search}${location.hash}` }} />;
  return <>{children}</>;
}

