import { useEffect, useRef } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { assertSuccess, unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { deviceRound, type DeviceBody } from "./device-round";
import { consumeAssistantStream, type AssistantStreamEvent } from "./assistant-stream";

export type Proposal = ApiComponents["AssistantActionProposal"];
export type Message = ApiComponents["AssistantMessageDTO"];
export type ProviderConfig = ApiComponents["AIProviderConfigRequest"];

export async function streamAssistantMessage(id: string, body: ApiComponents["AssistantSendMessageRequest"], signal: AbortSignal, onEvent: (event: AssistantStreamEvent) => void, device?:DeviceBody) {
  signal.throwIfAborted();
  if (new Blob([JSON.stringify(body)]).size > 6 * 1024 * 1024) throw new Error("附件总量超过 6 MiB，请移除部分附件后重试");
  const response = await apiClient.POST("/api/v1/assistant/sessions/{id}/messages/stream", { params: { path: { id } }, body: device ? {directProtocol:device.config.kind,input:body} : body, signal, parseAs: "stream", headers: { Accept: "text/event-stream" } });
  signal.throwIfAborted();
  const stream = unwrap(response);
  if (!stream || !response.response.headers.get("Content-Type")?.toLowerCase().startsWith("text/event-stream")) {
    void stream?.cancel().catch(() => {});
    throw new Error("服务端暂未提供流式回复，请刷新历史核对后继续");
  }
  const result = await consumeAssistantStream(stream, signal, onEvent, device ? data=>deviceRound(id,data,device,signal) : undefined);
  if (result.userMessage.sessionId !== id || result.assistantMessage.sessionId !== id || !result.userMessage.id || !result.assistantMessage.id || result.userMessage.id === result.assistantMessage.id) throw new Error("流式回复格式异常，请刷新历史核对后继续");
  return result;
}

export function useAssistantIdentity() {
  const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
  const root = ["assistant", ownerId, epoch] as const;
  function assertCurrent() {
    const auth = useAuthStore.getState();
    if (!ownerId || auth.status !== "authenticated" || auth.user?.id !== ownerId || auth.sessionEpoch !== epoch) throw new Error("账户已切换，请重新打开调度助手");
  }
  return { ownerId, epoch, root, assertCurrent };
}

export function useAIProviders(enabled = true) {
  const identity = useAssistantIdentity();
  return useQuery({ queryKey: [...identity.root, "providers"], enabled: enabled && !!identity.ownerId, retry: false,
    queryFn: async ({ signal }) => { identity.assertCurrent(); const result = unwrap(await apiClient.GET("/api/v1/assistant/providers", { signal })); identity.assertCurrent(); return result; },
  });
}

type ProviderCommand = { kind: "save"; id?: string; body: ProviderConfig } | { kind: "activate" | "delete"; id: string } | { kind: "system" };
export function useProviderCommand() {
  const identity = useAssistantIdentity(), cache = useQueryClient();
  return useMutation({ retry: false, gcTime: 0, networkMode: "always", mutationFn: async (command: ProviderCommand) => {
    identity.assertCurrent();
    switch (command.kind) {
      case "save":
        if (command.id) unwrap(await apiClient.PATCH("/api/v1/assistant/providers/{id}", { params: { path: { id: command.id } }, body: command.body }));
        else unwrap(await apiClient.POST("/api/v1/assistant/providers", { body: command.body }));
        break;
      case "delete": assertSuccess(await apiClient.DELETE("/api/v1/assistant/providers/{id}", { params: { path: { id: command.id } } })); break;
      case "activate": assertSuccess(await apiClient.POST("/api/v1/assistant/providers/{id}/activate", { params: { path: { id: command.id } } })); break;
      case "system": assertSuccess(await apiClient.POST("/api/v1/assistant/providers/use-system-default")); break;
    }
    identity.assertCurrent();
  }, onSettled: (_, __, command) => { if (command.kind === "save") { delete command.body.apiKey; delete command.body.asrApiKey; } }, onSuccess: () => { void cache.invalidateQueries({ queryKey: [...identity.root, "providers"] }); void cache.invalidateQueries({ queryKey: ["capture", "capabilities"] }); } });
}

export function useTestProvider() {
  const identity = useAssistantIdentity();
  return useMutation({ retry: false, gcTime: 0, networkMode: "always", mutationFn: async (body: ApiComponents["AIProviderTestRequest"]) => {
    identity.assertCurrent(); const result = unwrap(await apiClient.POST("/api/v1/assistant/providers/test", { body })); identity.assertCurrent(); return result;
  }, onSettled: (_, __, body) => { if (body.config) { delete body.config.apiKey; delete body.config.asrApiKey; } } });
}

export function useAssistantSessions() {
  const identity = useAssistantIdentity();
  return useQuery({ queryKey: [...identity.root, "sessions"], enabled: !!identity.ownerId, retry: false,
    queryFn: async ({ signal }) => { identity.assertCurrent(); const result = unwrap(await apiClient.GET("/api/v1/assistant/sessions", { signal })); identity.assertCurrent(); return result; },
  });
}
export function useAssistantPreferences() {
  const identity = useAssistantIdentity();
  return useQuery({ queryKey: [...identity.root, "preferences"], enabled: !!identity.ownerId, retry: false,
    queryFn: async ({ signal }) => { identity.assertCurrent(); const result = unwrap(await apiClient.GET("/api/v1/assistant/preferences", { signal })); identity.assertCurrent(); return result; },
  });
}
export function useSaveAssistantPreferences() {
  const identity = useAssistantIdentity(), cache = useQueryClient();
  return useMutation({ retry: false, networkMode: "always", mutationFn: async (body: ApiComponents["AssistantPreferencesRequest"]) => {
    identity.assertCurrent(); const result = unwrap(await apiClient.PUT("/api/v1/assistant/preferences", { body })); identity.assertCurrent(); return result;
  }, onSuccess: result => { cache.setQueryData([...identity.root, "preferences"], result); void cache.invalidateQueries({ queryKey: [...identity.root, "preferences"] }); } });
}
export function useRenameAssistantSession() {
  const identity = useAssistantIdentity(), cache = useQueryClient();
  return useMutation({ retry: false, networkMode: "always", mutationFn: async ({ id, title }: { id: string; title: string }) => {
    identity.assertCurrent(); const result = unwrap(await apiClient.PATCH("/api/v1/assistant/sessions/{id}", { params: { path: { id } }, body: { title } })); identity.assertCurrent(); return result;
  }, onSuccess: result => {
    cache.setQueryData<ApiComponents["AssistantSessionListResponse"]>([...identity.root, "sessions"], old => old ? { items: old.items.map(session => session.id === result.id ? result : session) } : old);
    void cache.invalidateQueries({ queryKey: [...identity.root, "sessions"] });
  } });
}
export function useAssistantMessages(id: string) {
  const identity = useAssistantIdentity();
  return useQuery({ queryKey: [...identity.root, "messages", id], enabled: !!identity.ownerId && !!id, retry: false,
    queryFn: async ({ signal }) => { identity.assertCurrent(); const result = unwrap(await apiClient.GET("/api/v1/assistant/sessions/{id}/messages", { params: { path: { id } }, signal })); identity.assertCurrent(); return result; },
  });
}
export function useAssistantTurns() {
  const identity = useAssistantIdentity(), cache = useQueryClient(), controller = useRef<AbortController | null>(null);
  useEffect(() => () => controller.current?.abort(), [identity.ownerId, identity.epoch]);
  const create = useMutation({ retry: false, networkMode: "always", mutationFn: async () => {
    identity.assertCurrent(); const session = unwrap(await apiClient.POST("/api/v1/assistant/sessions", { body: {} })); identity.assertCurrent(); return session;
  }, onSuccess: () => { void cache.invalidateQueries({ queryKey: [...identity.root, "sessions"] }); } });
  const remove = useMutation({ retry: false, mutationFn: async (id: string) => { identity.assertCurrent(); assertSuccess(await apiClient.DELETE("/api/v1/assistant/sessions/{id}", { params: { path: { id } } })); identity.assertCurrent(); }, onSuccess: (_, id) => { cache.removeQueries({ queryKey: [...identity.root, "messages", id] }); void cache.invalidateQueries({ queryKey: [...identity.root, "sessions"] }); } });
  const send = useMutation({ retry: false, networkMode: "always", mutationFn: async ({ id, body }: { id: string; body: ApiComponents["AssistantSendMessageRequest"] }) => {
    identity.assertCurrent();
    if (new Blob([JSON.stringify(body)]).size > 6 * 1024 * 1024) throw new Error("附件总量超过 6 MiB，请移除部分附件后重试");
    controller.current = new AbortController();
    const result = unwrap(await apiClient.POST("/api/v1/assistant/sessions/{id}/messages", { params: { path: { id } }, body, signal: controller.current.signal }));
    identity.assertCurrent(); return result;
  }, onSuccess: (result, { id }) => {
    cache.setQueryData<ApiComponents["AssistantMessageListResponse"]>([...identity.root, "messages", id], old => ({ items: [...(old?.items ?? []).filter(message => message.id !== result.userMessage.id && message.id !== result.assistantMessage.id), result.userMessage, result.assistantMessage] }));
    void cache.invalidateQueries({ queryKey: [...identity.root, "sessions"] });
  }, onError: (_, { id }) => { void cache.invalidateQueries({ queryKey: [...identity.root, "messages", id] }); } });
  const stream = useMutation({ retry: false, networkMode: "always", mutationFn: async ({ id, body, signal, onEvent, device }: { device?:boolean; id: string; body: ApiComponents["AssistantSendMessageRequest"]; signal: AbortSignal; onEvent: (event: AssistantStreamEvent) => void }) => {
    identity.assertCurrent();
    const requestController = new AbortController(); controller.current = requestController;
    const abort = () => requestController.abort(signal.reason);
    signal.addEventListener("abort", abort, { once: true });
    if (signal.aborted) abort();
    try {
      const local=device ? (await import("./direct-panel")).localChat : undefined;
      identity.assertCurrent();
      if(device && !local?.config.key)throw new Error("请重新连接本机模型");
      const result = await streamAssistantMessage(id, body, requestController.signal, event => { identity.assertCurrent(); onEvent(event); },local && {config:local.config,check:identity.assertCurrent});
      identity.assertCurrent(); requestController.signal.throwIfAborted(); return result;
    } finally { signal.removeEventListener("abort", abort); if (controller.current === requestController) controller.current = null; }
  }, onSuccess: (result, { id }) => {
    identity.assertCurrent();
    cache.setQueryData<ApiComponents["AssistantMessageListResponse"]>([...identity.root, "messages", id], old => ({ items: [...(old?.items ?? []).filter(message => message.id !== result.userMessage.id && message.id !== result.assistantMessage.id), result.userMessage, result.assistantMessage] }));
    void cache.invalidateQueries({ queryKey: [...identity.root, "sessions"] });
  } });
  return { create, remove, send, stream };
}

export async function markProposal(sessionId: string, messageId: string, proposalId: string, body: ApiComponents["AssistantUpdateProposalRequest"]) {
  return unwrap(await apiClient.PATCH("/api/v1/assistant/sessions/{id}/messages/{messageId}/proposals/{proposalId}", { params: { path: { id: sessionId, messageId, proposalId } }, body }));
}
