import { afterEach, expect, it, vi } from "vitest";
import { apiClient } from "@/api/client";
import { deviceRound } from "./device-round";
import { school } from "./direct-chat";

const frame = JSON.stringify({id:"4c875aae-4963-4561-ba20-4360ca7fd672",stream:true,url:"https://ignored.invalid",body:{model:"device",messages:[],tools:[{type:"function"}]}});
const device = {config:{...school,key:"dummy-local-token"},check:()=>{}};
afterEach(()=>{vi.unstubAllGlobals();vi.restoreAllMocks();});

it("sends tools only to the selected endpoint and returns only the reply to the authenticated session",async()=>{
  const fetcher=vi.fn().mockResolvedValue(new Response("data: [DONE]"));
  vi.stubGlobal("fetch",fetcher);
  const post=vi.spyOn(apiClient,"POST").mockResolvedValue({response:new Response(null,{status:204}),data:undefined} as never);
  await deviceRound("session",frame,device,new AbortController().signal);
  const [url,init]=fetcher.mock.calls[0];
  expect(url).toBe(school.base+"/chat/completions");
  expect(init).toMatchObject({credentials:"omit",redirect:"error",headers:{Authorization:"Bearer dummy-local-token"}});
  expect(JSON.parse(init.body)).toMatchObject({model:"GLM",tools:[{type:"function"}]});
  expect(post).toHaveBeenCalledTimes(1);
  expect(post.mock.calls[0][1]).toMatchObject({body:{replyId:JSON.parse(frame).id,raw:"data: [DONE]"}});
  expect(JSON.stringify(post.mock.calls)).not.toContain(device.config.key);
});

it("stops on an account change or provider rejection without sending a fallback request",async()=>{
  const fetcher=vi.fn().mockResolvedValueOnce(new Response("data: [DONE]")).mockResolvedValueOnce(new Response(null,{status:403}));
  vi.stubGlobal("fetch",fetcher);
  const post=vi.spyOn(apiClient,"POST");
  const check=vi.fn().mockImplementationOnce(()=>{}).mockImplementationOnce(()=>{throw Error("switched");});
  const signal=new AbortController().signal;
  await expect(deviceRound("session",frame,{...device,check},signal)).rejects.toThrow("switched");
  await expect(deviceRound("session",frame,device,signal)).rejects.toThrow("403");
  expect(post).not.toHaveBeenCalled();
});
