import { apiClient } from "@/api/client";
import { directRequest, type DirectConfig } from "./direct-chat";

export type DeviceBody = { config: DirectConfig; check: () => void };

export async function deviceRound(id:string, data:string, device:DeviceBody, signal:AbortSignal) {
  device.check();
  const {config}=device;
  const frame=JSON.parse(data);
  const gemini=config.kind==="gemini";
  if(!/^[\da-f-]{36}$/.test(frame.id)||typeof frame.stream!=="boolean"||!Array.isArray(frame.body?.[gemini?"contents":"messages"])) throw new Error("调度请求格式异常");
  const local=directRequest(config,[]);
  const url=gemini&&!frame.stream?local.endpoint.replace(":streamGenerateContent?alt=sse",":generateContent"):local.endpoint;
  const body=gemini?frame.body:{...frame.body,model:config.model.trim(),stream:frame.stream};
  const response=await fetch(url,{method:"POST",headers:local.headers,body:JSON.stringify(body),credentials:"omit",redirect:"error",cache:"no-store",referrerPolicy:"no-referrer",signal});
  if(!response.ok||!response.body) throw new Error("本机模型请求失败 HTTP "+response.status+"，请检查模型与附件支持");
  const reader=response.body.getReader(), decoder=new TextDecoder("utf-8",{fatal:true});
  let size=0,raw="";
  try {
    while(true){
      const {done,value}=await reader.read();
      if(done)break;
      if((size+=value.byteLength)>2*1024*1024)throw new Error("模型回复过长");
      raw+=decoder.decode(value,{stream:true});
      if(!gemini&&frame.stream&&/(?:^|\n)data: *\[DONE\]\s*$/.test(raw.slice(-64)))break;
    }
    raw+=decoder.decode();
  } finally {void reader.cancel().catch(()=>{});}
  device.check();
  signal.throwIfAborted();
  const result=await apiClient.POST("/api/v1/assistant/sessions/{id}/messages/stream",{params:{path:{id}},body:{replyId:frame.id,raw},signal,parseAs:"stream"});
  if(result.response.status!==204)throw new Error("本次调度已失效，请刷新对话核对后重试");
}
