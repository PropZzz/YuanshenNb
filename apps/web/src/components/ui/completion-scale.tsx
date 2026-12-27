export function CompletionScale({ completed, total, label = "完成进度" }: { completed: number; total: number; label?: string }) {
  const ratio = total > 0 ? Math.max(0, Math.min(1, completed / total)) : 0;
  return <div className="completion-scale" role="img" aria-label={`${label}，${total ? `${completed} / ${total}，${Math.round(ratio * 100)}%` : "暂无计划"}`}>
    {Array.from({ length: 20 }, (_, i) => <i key={i} aria-hidden="true" style={{ background: `linear-gradient(to right, var(--rc-energy-peak) ${Math.max(0, Math.min(100, (ratio * 20 - i) * 100))}%, var(--rc-surface-container-highest) 0)` }} />)}
  </div>;
}
