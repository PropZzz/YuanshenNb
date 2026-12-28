import { cleanField, providerBase } from "./provider-connection";

export type DirectConfig = { kind:"openai_compat"|"gemini"; base:string; model:string; key:string };
export type Turn = { role:"user"|"assistant"; content:string };
export const school: DirectConfig = {kind:"openai_compat",base:"https://api.chat.csu.edu.cn/v1",model:"GLM",key:""};

export function directRequest(config:DirectConfig, turns:Turn[]) {
  const key=cleanField(config.key), model=cleanField(config.model);
  const base=providerBase(config.base,config.kind);
  let url:URL;
  try { url=new URL(base); } catch { throw Error("请填写完整的 HTTPS 服务地址"); }
  if(url.protocol!=="https:" || url.username || url.password || /[?#\\\s]/.test(base))
    throw Error("仅支持无账号、查询参数和片段的 HTTPS 服务地址");
  if(!key || !/^[!-~]+$/.test(key)) throw Error("请填写密钥本身，不含空格或 Bearer 前缀");
  if(!model || model.length>200 || /[\r\n?#]/.test(model)) throw Error("请检查模型名称");
  const gemini=config.kind==="gemini";
  if(gemini && !/^[\w.-]+$/.test(model)) throw Error("请填写 Gemini 模型 ID");
  const endpoint=base+(gemini?"/v1beta/models/"+model+":streamGenerateContent?alt=sse":"/chat/completions");
  const headers:Record<string,string>={"Content-Type":"application/json"};
  if(gemini) headers["x-goog-api-key"]=key;
  else headers.Authorization="Bearer "+key;
  const recent=turns.slice(-11);
  const body=gemini?{contents:recent.map(m=>({role:m.role==="user"?"user":"model",parts:[{text:m.content}]}))}
    :{model,messages:recent,stream:true};
  return {endpoint,headers,body:JSON.stringify(body)};
}

export async function directReply(config:DirectConfig, turns:Turn[], signal:AbortSignal, update:(text:string)=>void) {
  const {endpoint,headers,body}=directRequest(config,turns);
  // Never use the application's authenticated client or its retry middleware.
  const r=await fetch(endpoint,{method:"POST",headers,body,signal,credentials:"omit",cache:"no-store",redirect:"error",referrerPolicy:"no-referrer"});
  if(!r.ok) {
    const hints:Record<number,string>={401:"请核对本机密钥",403:"服务拒绝访问，请检查校园网或模型权限",404:"请检查协议、地址和模型",429:"请求过于频繁或额度不足"};
    throw Error("HTTP "+r.status+" · "+(hints[r.status]??"模型服务请求失败"));
  }
  if(!r.body) throw Error("模型未返回内容");
  const reader=r.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer="", answer="", bytes=0, finished=false, doneFrame=false;
  const emit=(raw:string)=>{
    if(raw==="[DONE]"){doneFrame=true;return;}
    let value;
    try {value=JSON.parse(raw);}catch{throw Error("模型返回格式不匹配，请检查协议");}
    if(value?.error) throw Error("模型服务返回错误，请核对模型和权限");
    const choice=value?.choices?.[0], candidate=value?.candidates?.[0];
    const part=config.kind==="gemini"
      ? candidate?.content?.parts?.filter((p:{thought?:boolean})=>!p.thought).map((p:{text?:string})=>p.text??"").join("")
      : choice?.delta?.content??choice?.message?.content;
    if(typeof part==="string" && part){
      answer+=part;
      if(answer.length>64000) throw Error("回复过长，请缩短问题");
      update(answer);
    }
    if(choice?.finish_reason || candidate?.finishReason) finished=true;
  };
  const json=r.headers.get("content-type")?.includes("application/json");
  try {
    while(!doneFrame){
      const {value,done}=await reader.read();
      if(done){if(json){emit(buffer);finished=true;}else if(buffer.startsWith("data:"))emit(buffer.slice(5).trim()); break;}
      bytes+=value.length;
      if(bytes>4_000_000)throw Error("模型响应过大");
      buffer+=value;
      if(json)continue;
      const lines=buffer.split("\n");buffer=lines.pop()!;
      for(const line of lines)if(line.startsWith("data:")&&line.slice(5).trim())emit(line.slice(5).trim());
    }
  }finally{await reader.cancel().catch(()=>{});}
  if(!finished&&!doneFrame)throw Error("连接中断，未收到完整回复");
  if(!answer.trim())throw Error("模型没有返回文字，请检查协议与模型名称");
  return answer;
}
