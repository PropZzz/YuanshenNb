import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import "@testing-library/jest-dom/vitest";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { AIProviderCenter, providerPresets } from "./provider-center";

const user = { id: "owner", displayName: "用户", email: "ai@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const saved = { id: "provider-1", name: "我的模型", providerKind: "openai_compat", baseUrl: "https://api.example.com/v1", model: "my-model", apiKeyMask: "sk-****1234", isActive: true, supportsVision: true, supportsAudio: false, asrBaseUrl: "", asrModel: "", asrApiKeyMask: "", createdAt: user.createdAt, updatedAt: user.updatedAt };
let cache: QueryClient, requests: { path: string; method: string; body: Record<string, unknown> }[], savedItems: typeof saved[];
function mount() { cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); return render(<QueryClientProvider client={cache}><AIProviderCenter /></QueryClientProvider>); }
beforeEach(() => {
  requests = []; savedItems = [{ ...saved }]; useAuthStore.getState().setSession("token", user);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname, method = request.method, body = method === "POST" || method === "PATCH" ? await request.json().catch(() => ({})) as Record<string, unknown> : {};
    requests.push({ path, method, body });
    if (path.endsWith("/preferences")) return Response.json({ schedulingHabits: [], voiceAutoSend: false, updatedAt: "0001-01-01T00:00:00Z" });
    if (method === "GET") return Response.json({ items: savedItems, systemDefaultAvailable: true, configSource: "user_profile", activeProfileId: saved.id });
    if (path.endsWith("test")) return Response.json({ ok: true, latencyMs: 42, resolvedModel: "my-model", errorMessage: "" });
    return Response.json(saved);
  }));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });

it("shows masked keys and preserves a saved secret when editing with a blank key", async () => {
  mount(); await screen.findByText("我的模型"); await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  expect((screen.getByLabelText("服务密钥（API Key）") as HTMLInputElement).value).toBe("");
  await userEvent.click(screen.getByRole("button", { name: "保存配置" }));
  await waitFor(() => expect(requests.some(r => r.method === "PATCH")).toBe(true));
  const body = requests.find(r => r.method === "PATCH")!.body;
  expect(body.apiKey).toBeUndefined();
  expect(JSON.stringify(body)).not.toContain(saved.apiKeyMask);
});
it("tests an unsaved configuration without saving or activating it", async () => {
  mount(); await screen.findByText("我的模型");
  await userEvent.click(screen.getByRole("button", { name: "添加模型配置" }));
  await userEvent.type(screen.getByLabelText("服务密钥（API Key）"), "secret-in-memory");
  await userEvent.click(screen.getByRole("button", { name: "测试连接" }));
  await screen.findByText(/42 ms/);
  expect(requests.filter(r => r.method === "POST").map(r => r.path)).toEqual(["/api/v1/assistant/providers/test"]);
  expect((requests.find(r => r.path.endsWith("test"))?.body.config as Record<string, unknown>).apiKey).toBe("secret-in-memory");
  expect(Object.values(localStorage).join(" ")).not.toContain("secret-in-memory");
  expect(JSON.stringify(cache.getMutationCache().getAll().map(mutation => mutation.state.variables))).not.toContain("secret-in-memory");
});

it("starts with the saved list and opens the add form only on demand", async () => {
  mount(); await screen.findByText("我的模型");
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "添加模型配置" }));
  expect(screen.getByLabelText("配置名称")).toHaveValue("我的 Gemini");
  await userEvent.click(screen.getByRole("button", { name: "取消编辑" }));
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
});

it("opens the empty configuration form after an explicit add action", async () => {
  savedItems = [];
  mount();
  await userEvent.click(await screen.findByRole("button", { name: /^添加模型配置$/ }));
  expect(await screen.findByLabelText("服务密钥（API Key）")).toHaveValue("");
  expect(screen.getByRole("heading", { name: "添加个人配置" })).toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "取消编辑" }));
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
});

it("does not mistake a failed provider load for an empty saved list", async () => {
  vi.stubGlobal("fetch", vi.fn(async () => Response.json({ detail: "配置读取失败" }, { status: 500 })));
  mount(); await screen.findByRole("button", { name: "重新读取配置" });
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
});

it("shows configured transcription without guessing model capabilities", async () => {
  savedItems.push(
    { ...saved, id: "audio", name: "音频模型", supportsVision: false, supportsAudio: true },
    { ...saved, id: "asr", name: "转写模型", supportsVision: false, asrBaseUrl: "https://asr.example.com/v1", asrModel: "whisper-1", asrApiKeyMask: "asr-****1234" },
    { ...saved, id: "text", name: "文本模型", supportsVision: false },
  );
  mount(); await screen.findByText("我的模型");
  const row = (name: string) => within(screen.getByText(name).closest("li")!);
  expect(row("我的模型").queryByText("图文")).not.toBeInTheDocument();
  expect(row("音频模型").queryByText("语音")).not.toBeInTheDocument();
  expect(row("转写模型").getByText("语音转文字")).toBeInTheDocument();
  expect(row("文本模型").queryByText("纯文本")).not.toBeInTheDocument();
});

it("reveals only newly typed keys and clears both inputs and visibility when canceled", async () => {
  savedItems[0].asrApiKeyMask = "asr-****1234";
  mount(); await screen.findByText("我的模型");
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  const mainKey = screen.getByLabelText("服务密钥（API Key）");
  expect(mainKey).toHaveValue("");
  expect(mainKey).toHaveAttribute("type", "password");
  await userEvent.click(screen.getByRole("button", { name: "显示 服务密钥（API Key）" }));
  expect(mainKey).toHaveValue("");
  await userEvent.type(mainKey, "new-main-key");
  expect(mainKey).toHaveAttribute("type", "text");
  await userEvent.click(screen.getByRole("button", { name: "隐藏 服务密钥（API Key）" }));
  expect(mainKey).toHaveAttribute("type", "password");
  await userEvent.click(screen.getByText("语音转文字服务（选填）"));
  const asrKey = screen.getByLabelText("语音服务密钥");
  expect(asrKey).toHaveValue("");
  await userEvent.type(asrKey, "new-asr-key");
  await userEvent.click(screen.getByRole("button", { name: "显示 语音服务密钥" }));
  expect(asrKey).toHaveAttribute("type", "text");
  await userEvent.click(screen.getByRole("button", { name: "取消编辑" }));
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  expect(screen.getByLabelText("服务密钥（API Key）")).toHaveValue("");
  expect(screen.getByLabelText("服务密钥（API Key）")).toHaveAttribute("type", "password");
  expect(screen.getByLabelText("语音服务密钥")).toHaveValue("");
  expect(screen.getByLabelText("语音服务密钥")).toHaveAttribute("type", "password");
  expect(Object.values(localStorage).join(" ")).not.toMatch(/new-main-key|new-asr-key/);
  expect(requests.some(request => request.method !== "GET")).toBe(false);
});

it("tests the edited form together with its saved ID and keeps blank keys for retention", async () => {
  mount(); await screen.findByText("我的模型");
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  await userEvent.clear(screen.getByLabelText(/模型名称或接入点 ID/));
  await userEvent.type(screen.getByLabelText(/模型名称或接入点 ID/), "edited-model");
  await userEvent.click(screen.getByRole("button", { name: "测试连接" }));
  await screen.findByText(/42 ms/);
  const request = requests.find(request => request.path.endsWith("test"))!.body;
  expect(request.providerId).toBe(saved.id);
  expect(request.config).toMatchObject({ model: "edited-model" });
  expect(request.config).not.toHaveProperty("apiKey");
  expect(request.config).not.toHaveProperty("asrApiKey");
});

it("returns to the list after saving and keeps the encrypted-save receipt visible", async () => {
  mount(); await screen.findByText("我的模型");
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  await userEvent.type(screen.getByLabelText("服务密钥（API Key）"), "new-secret");
  await userEvent.click(screen.getByRole("button", { name: "保存配置" }));
  expect(await screen.findByText("配置已加密保存")).toBeInTheDocument();
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  expect(screen.getByLabelText("服务密钥（API Key）")).toHaveValue("");
  expect(JSON.stringify(cache.getMutationCache().getAll().map(mutation => mutation.state.variables))).not.toContain("new-secret");
});

it("discards the open form and its transient keys when the account changes", async () => {
  mount(); await screen.findByText("我的模型");
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  await userEvent.type(screen.getByLabelText("服务密钥（API Key）"), "first-account-key");
  await userEvent.click(screen.getByRole("button", { name: "显示 服务密钥（API Key）" }));
  act(() => useAuthStore.getState().setSession("second-token", { ...user, id: "second-owner" }));
  await screen.findByText("我的模型");
  expect(screen.queryByLabelText("服务密钥（API Key）")).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole("button", { name: "编辑 我的模型" }));
  expect(screen.getByLabelText("服务密钥（API Key）")).toHaveValue("");
  expect(screen.getByLabelText("服务密钥（API Key）")).toHaveAttribute("type", "password");
});

it.each([
  ["Gemini (Google AI)", "gemini-2.5-flash", true, true],
  ["OpenAI", "gpt-4o-mini", true, false],
  ["通义千问 (DashScope)", "qwen-vl-plus", true, false],
  ["DeepSeek", "deepseek-chat", false, false],
  ["豆包 (火山方舟)", "", false, false],
  ["自定义 OpenAI 兼容", "", false, false],
])("uses the agreed model and capabilities for the %s template", (label, model, supportsVision, supportsAudio) => {
  expect(providerPresets.find(preset => preset.label === label)?.config).toMatchObject({ model, supportsVision, supportsAudio });
});

it("normalizes pasted school addresses and preserves the protocol base",async()=>{
  const { providerBase,cleanField,connectionHint }=await import("./provider-connection");
  expect(providerBase("https\\://api.chat.csu.edu.cn/v1\u200b\u200b","openai_compat")).toBe("https://api.chat.csu.edu.cn/v1");
  expect(providerBase("https://test.example/v1/chat/completions/","openai_compat")).toBe("https://test.example/v1");
  expect(providerBase("https://test.example/v1beta/","gemini")).toBe("https://test.example");
  expect(cleanField("  token\u00a0\u200b")).toBe("token");
  expect(connectionHint("Provider rejected authentication")).toContain("401 或 403");
  expect(providerPresets.find(item=>item.label.includes("中南大学"))?.config).toMatchObject({model:"GLM",providerKind:"openai_compat",baseUrl:"https://api.chat.csu.edu.cn/v1"});
});
it("requires a fresh key before testing an edited destination",async()=>{
  mount(); await userEvent.click(await screen.findByRole("button",{name:"编辑 我的模型"}));
  const url=screen.getByLabelText("服务地址");
  await userEvent.clear(url);await userEvent.type(url,"https://other.example/v1");
  await userEvent.click(screen.getByRole("button",{name:"测试连接"}));
  expect(await screen.findByText(/重新输入对应密钥/)).toBeVisible();
  expect(requests.some(r=>r.method==="POST")).toBe(false);
});
