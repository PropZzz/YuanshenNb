import type { ProviderConfig } from "./queries";

export function cleanField(value: string) {
  return value.replace(/^[\s\u200B-\u200D\u2060\uFEFF]+|[\s\u200B-\u200D\u2060\uFEFF]+$/gu, "");
}

export function cleanAddress(value: string) {
  return cleanField(value).replace(/^https\\:\/\//i, "https://");
}

export function providerBase(value: string, kind: ProviderConfig["providerKind"]) {
  const address = cleanAddress(value).replace(/\/+$/, "");
  const suffix = kind === "gemini" ? "/v1beta" : "/chat/completions";
  return address.endsWith(suffix) ? address.slice(0, -suffix.length) : address;
}

export function connectionHint(message: string) {
  switch (message) {
    case "Provider rejected authentication": return "上游拒绝了服务器请求（401 或 403）。请检查密钥、模型授权和服务商对服务器出口 IP 的限制。";
    case "Provider connection failed or endpoint was blocked": return "服务器无法访问该地址，请核对域名、HTTPS 和网络访问限制。";
    case "Provider returned an invalid response": return "返回格式与所选协议不符，请核对接口协议和服务地址。";
    case "Provider connection timed out": return "模型服务响应超时，请稍后再试。";
    case "Provider rate limit reached": return "请求过于频繁或额度不足，请检查服务商配额。";
    default: return message;
  }
}
