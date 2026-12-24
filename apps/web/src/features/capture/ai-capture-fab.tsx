import { SemanticIcon } from "@/components/ui/semantic-icon";
import "./capture.css";

export function AICaptureFab({ onClick }: { onClick: () => void }) {
  return <button type="button" className="capture-fab" onClick={onClick} aria-label="打开 AI 调度助手" title="AI 调度助手 · Ctrl / ⌘ + Shift + A"><SemanticIcon name="add_task" /><span>AI<span> 调度助手</span></span></button>;
}
