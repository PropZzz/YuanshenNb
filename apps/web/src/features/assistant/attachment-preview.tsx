import { useEffect, useState } from "react";
import { Mic, X } from "lucide-react";
import type { CaptureAttachment } from "@/features/capture/queries";

export type AssistantMedia = CaptureAttachment & { durationSeconds?: number };
function useAudioURL(attachment: AssistantMedia) {
  const [url, setURL] = useState("");
  useEffect(() => {
    if (attachment.kind !== "audio" || typeof URL.createObjectURL !== "function") return;
    const binary = atob(attachment.dataBase64), bytes = Uint8Array.from(binary, letter => letter.charCodeAt(0));
    const objectURL = URL.createObjectURL(new Blob([bytes], { type: attachment.mimeType }));
    setURL(objectURL);
    return () => URL.revokeObjectURL(objectURL);
  }, [attachment]);
  return url;
}
function MediaPreview({ attachment, index, onRemove, disabled }: { attachment: AssistantMedia; index: number; onRemove?: () => void; disabled?: boolean }) {
  const url = useAudioURL(attachment), duration = attachment.durationSeconds;
  return <div className={`assistant-media-preview is-${attachment.kind}`}>
    {attachment.kind === "image" ? <img src={`data:${attachment.mimeType};base64,${attachment.dataBase64}`} alt={`待发送图片 ${index + 1}`} width={48} height={48} /> : <><Mic size={16} /><span className="assistant-audio-duration">{duration ? `${Math.max(1, Math.round(duration))} 秒` : "语音附件"}</span>{url && <audio controls preload="metadata" src={url} aria-label={`试听语音 ${index + 1}`} />}</>}
    {onRemove && <button type="button" className="assistant-remove-media" disabled={disabled} aria-label={`移除附件 ${index + 1}`} onClick={onRemove}><X size={12} /></button>}
  </div>;
}
export function AttachmentPreviews({ attachments, onRemove, disabled }: { attachments: AssistantMedia[]; onRemove?: (index: number) => void; disabled?: boolean }) {
  return <div className="assistant-attachment-previews">{attachments.map((attachment, index) => <MediaPreview key={`${index}:${attachment.dataBase64.slice(0, 20)}`} attachment={attachment} index={index} disabled={disabled} onRemove={onRemove ? () => onRemove(index) : undefined} />)}</div>;
}
