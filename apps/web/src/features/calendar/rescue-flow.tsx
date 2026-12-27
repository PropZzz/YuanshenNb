import type { ApiComponents } from "@/api/client";
import { localTime } from "@/lib/datetime";

/** A read-only projection of server changes. No new schedule or energy estimates. */
export function RescueFlow({ plan, timezone, energy }: { plan: ApiComponents["RescueOptionPlan"]; timezone: string; energy?: ApiComponents["EnergyTodayResponse"] }) {
  const changes = plan.diffItems.filter(item => item.beforeStartAt && item.beforeEndAt);
  if (!changes.length || changes.length > 6) return null;
  const instants = changes.flatMap(item => [item.beforeStartAt!, item.beforeEndAt!, item.afterStartAt, item.afterEndAt]).map(Date.parse);
  if (instants.some(value => !Number.isFinite(value))) return null;
  const first = Math.min(...instants), last = Math.max(...instants);
  const y = (at: string) => 30 + (Date.parse(at) - first) / Math.max(60000, last - first) * 220;
  function score(at: string) {
    if (!energy || energy.timezone !== timezone) return undefined;
    return energy.hourlyCurve.find(p => Date.parse(p.hourStartAt) === Date.parse(at));
  }
  return <section className="rescue-flow" aria-label="服务端方案调整前后时间对照">
    <h3>调整前后 · 当前为预览</h3>
    <div className="rescue-flow-plot"><svg viewBox="0 0 680 290" role="img" aria-label="同一时间比例的原时段与新时段"><title>服务端返回的日程调整</title>
      <text x="28" y="17">调整前</text><text x="420" y="17">调整后</text>
      {Array.from({length:5},(_,i)=>{const at=new Date(first+(last-first)*i/4).toISOString();return <g key={i}><line x1="28" x2="652" y1={y(at)} y2={y(at)} className="rescue-flow-axis"/><text x="338" y={y(at)-4} textAnchor="middle">{localTime(at,timezone)}</text></g>;})}
      {changes.map((item, i) => {
        const before = y(item.beforeStartAt!), after = y(item.afterStartAt);
        const beforeHeight = Math.max(18, y(item.beforeEndAt!) - before), afterHeight = Math.max(18, y(item.afterEndAt) - after);
        const shift=Math.round((Date.parse(item.afterStartAt)-Date.parse(item.beforeStartAt!))/60000);
        return <g key={item.itemId ?? i}><path d={`M260 ${before + beforeHeight / 2} C340 ${before + beforeHeight / 2} 340 ${after + afterHeight / 2} 420 ${after + afterHeight / 2}`} className="rescue-flow-band"/>
          <text className="rescue-flow-shift" x="340" y={(before+after+beforeHeight/2+afterHeight/2)/2+14} textAnchor="middle">{shift===0?"未移动":`${shift>0?"后移":"前移"} ${Math.abs(shift)} 分`}</text>
          <rect x="28" y={before} width="232" height={beforeHeight} rx="4"/><rect x="420" y={after} width="232" height={afterHeight} rx="4"/>
          <text x="38" y={before + 14}>{item.title.length > 16 ? item.title.slice(0,16) + "…" : item.title}<title>{item.title}</title></text>
          <text x="430" y={after + 14}>{item.title.length > 16 ? item.title.slice(0,16) + "…" : item.title}<title>{item.title}</title></text>
          {beforeHeight > 35 && <text x="38" y={before + 32}>{localTime(item.beforeStartAt!,timezone)} – {localTime(item.beforeEndAt!,timezone)}</text>}
          {afterHeight > 35 && <text x="430" y={after + 32}>{localTime(item.afterStartAt,timezone)} – {localTime(item.afterEndAt,timezone)}</text>}
        </g>;
      })}
    </svg></div>
    {changes.map((item,i) => {
      if (item.beforeEnergyScore !== undefined && item.afterEnergyScore !== undefined) {
        return <p key={item.itemId ?? i}>{item.title} · 预测精力 {item.beforeEnergyScore} 分 → {item.afterEnergyScore} 分</p>;
      }
      const before = score(item.beforeStartAt!), after = score(item.afterStartAt);
      return before && after ? <p key={item.itemId ?? i}>{item.title} · 同日整点预测 {localTime(before.hourStartAt,timezone)} {before.score} 分 → {localTime(after.hourStartAt,timezone)} {after.score} 分</p> : null;
    })}
    <small>连线仅表示时段变化，完整名称、日期与原因见变更明细。</small>
  </section>;
}
