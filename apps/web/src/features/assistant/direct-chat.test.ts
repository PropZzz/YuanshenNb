import {afterEach, expect, it, vi} from "vitest";
import {directReply,directRequest,school,type Turn} from "./direct-chat";
import {useAuthStore} from "@/stores/auth-store";
import {localChat} from "./direct-panel";

const config={...school,key:"only-local"};
const turns:Turn[]=[{role:"user",content:"hello"}];
afterEach(()=>vi.unstubAllGlobals());

it("contacts only the selected provider and ignores reasoning deltas",async()=>{
  const fetch=vi.fn().mockResolvedValue(new Response('data: {"choices":[{"delta":{"reasoning_content":"private"}}]}\n\ndata: {"choices":[{"delta":{"content":"你好"}}]}\n\ndata: [DONE]\n'));
  vi.stubGlobal("fetch",fetch);
  expect(await directReply(config,turns,new AbortController().signal,vi.fn())).toBe("你好");
  expect(fetch).toHaveBeenCalledTimes(1);
  expect(fetch.mock.calls[0][0]).toBe("https://api.chat.csu.edu.cn/v1/chat/completions");
  expect(fetch.mock.calls[0][1]).toMatchObject({headers:{Authorization:"Bearer only-local"},redirect:"error",credentials:"omit",referrerPolicy:"no-referrer"});
});
it("uses Gemini native headers with a bounded local history",async()=>{
  const req=directRequest({...config,kind:"gemini",base:"https://example.org/v1beta",model:"gemini"},Array(15).fill(turns[0]));
  expect(req.headers.Authorization).toBeUndefined();
  expect(req.headers["x-goog-api-key"]).toBe(config.key);
  expect(req.endpoint).toBe("https://example.org/v1beta/models/gemini:streamGenerateContent?alt=sse");
  expect(JSON.parse(req.body).contents).toHaveLength(11);
});
it.each(["http://invalid.test","https://a:b@example.org","https://example.org?key=s"])("rejects unsafe addresses %s",base=>{
  expect(()=>directRequest({...config,base},turns)).toThrow();
});
it("never falls back to the server or exposes error bodies",async()=>{
  const fetch=vi.fn().mockResolvedValue(new Response("only-local",{status:403}));
  vi.stubGlobal("fetch",fetch);
  await expect(directReply(config,turns,new AbortController().signal,vi.fn())).rejects.toThrow(/^HTTP 403[^]*权限$/);
  expect(fetch).toHaveBeenCalledTimes(1);
});
it("drops secrets, history and running work on sign-out",()=>{
  const controller=new AbortController();
  Object.assign(localChat,{active:controller,config,history:turns,direct:true});
  useAuthStore.getState().clearSession();
  expect(controller.signal.aborted).toBe(true);
  expect(localChat.config.key).toBe("");
  expect(localChat.history).toHaveLength(0);
});
