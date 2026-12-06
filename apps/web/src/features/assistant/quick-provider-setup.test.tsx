import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { QuickProviderSetup } from "./quick-provider-setup";
let cache: QueryClient;
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });
it("tests and enables a preset with only a service choice and key", async () => {
  useAuthStore.getState().setSession("token", { id: "owner", displayName: "用户", email: "test@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  const writes: { path: string; body: Record<string, unknown> }[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    writes.push({ path: new URL(request.url).pathname, body: await request.json() });
    return Response.json(request.url.endsWith("/test") ? { ok: true, latencyMs: 42, resolvedModel: "deepseek-chat", errorMessage: "" } : { id: "saved" });
  }));
  cache = new QueryClient(); render(<QueryClientProvider client={cache}><QuickProviderSetup onAdvanced={() => {}} /></QueryClientProvider>);
  await userEvent.click(screen.getByRole("button", { name: "DeepSeek" }));
  await userEvent.type(screen.getByLabelText("API Key"), "private-key");
  await userEvent.click(screen.getByRole("button", { name: "测试并启用" }));
  await waitFor(() => expect(writes).toHaveLength(2));
  expect(writes[1]).toMatchObject({ path: "/api/v1/assistant/providers", body: { apiKey: "private-key", activate: true, model: "deepseek-chat" } });
  expect((screen.getByLabelText("API Key") as HTMLInputElement).value).toBe("");
  expect(JSON.stringify(cache.getMutationCache().getAll().map(mutation => mutation.state.variables))).not.toContain("private-key");
});
