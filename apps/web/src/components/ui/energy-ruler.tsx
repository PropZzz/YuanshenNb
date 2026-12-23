export function EnergyRuler({ score, label = "当前精力" }: { score: number; label?: string }) {
  return <div className="energy-ruler" role="meter" aria-label={label} aria-valuemin={0} aria-valuemax={100} aria-valuenow={score}>
    <div className="energy-ruler-track"><i style={{ left: `${Math.max(0, Math.min(100, score))}%` }} /></div>
    <div className="energy-ruler-labels">{[0, 35, 55, 80, 100].map(n => <span key={n} style={{ left: `${n}%`, transform: `translateX(-${n}%)` }}>{n}</span>)}</div>
  </div>;
}
