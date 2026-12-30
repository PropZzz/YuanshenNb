import type { ApiComponents } from "@/api/client";
import { localDate, localTime } from "@/lib/datetime";
import "./rescue-comparison.css";

type Plan = ApiComponents["RescueOptionPlan"];
type Row = Plan["diffItems"][number];
const minutes = (a: string, b: string) => Math.round((Date.parse(b) - Date.parse(a)) / 60000);

export function RescueFlow({ plan, timezone, energy }: { plan: Plan; timezone: string; energy?: ApiComponents["EnergyTodayResponse"] }) {
  const fixed = plan.diffItems.filter(item => item.op === "unchanged");
  const changes = plan.diffItems.filter(item => item.op !== "unchanged");
  const affected = changes.filter(item => item.beforeStartAt && item.beforeEndAt);
  const duration = affected.reduce((total, item) => total + minutes(item.beforeStartAt!, item.beforeEndAt!), 0);
  function range(a: string, b: string) {
    const start = localDate(a, timezone), end = localDate(b, timezone);
    return start.slice(5) + " " + localTime(a, timezone) + "–" + (start === end ? "" : end.slice(5) + " ") + localTime(b, timezone);
  }
  function prediction(item: Row) {
    if (item.afterEnergyScore != null) return "预测精力 " + (item.beforeEnergyScore == null ? "" : item.beforeEnergyScore + " 分 → ") + item.afterEnergyScore + " 分";
    if (!item.beforeStartAt || !energy || energy.timezone !== timezone) return null;
    const score = (at: string) => energy.hourlyCurve.find(p => Date.parse(p.hourStartAt) === Date.parse(at));
    const before = score(item.beforeStartAt), after = score(item.afterStartAt);
    return before && after ? `同日整点预测 ${localTime(before.hourStartAt,timezone)} ${before.score} 分 → ${localTime(after.hourStartAt,timezone)} ${after.score} 分` : null;
  }
  function row(item: Row, i: number) {
    const shift = item.beforeStartAt ? minutes(item.beforeStartAt, item.afterStartAt) : 0;
    const label = item.op === "create" ? item.category === "recovery" ? "新增休息" : "新增任务"
      : item.op === "unchanged" ? "不变" : item.op === "defer" ? "顺延" : "调整";
    return <tr key={i} data-op={item.op}>
      <th scope="row"><small>{label} · {minutes(item.afterStartAt,item.afterEndAt)} 分钟</small>{item.title}</th>
      <td data-label="原时段">{item.beforeStartAt && item.beforeEndAt ? range(item.beforeStartAt,item.beforeEndAt) : "—"}</td>
      <td data-label="调整后"><strong>{range(item.afterStartAt,item.afterEndAt)}</strong>
        {shift !== 0 && <small>{shift > 0 ? "后移" : "提前"} {Math.abs(shift)} 分钟</small>}</td>
      <td>{item.reasonLabel}<small>{prediction(item)}</small></td>
    </tr>;
  }
  function table(rows: Row[]) {
    return <table><thead><tr><th>日程</th><th>原时段</th><th>调整后</th><th>原因与精力</th></tr></thead>
      <tbody>{rows.map(row)}</tbody></table>;
  }
  return <section className="rescue-comparison" aria-label="服务端方案调整前后时间对照">
    <h3 aria-live="polite">{!plan.feasible ? "暂不可安排 · " + plan.summary :
      affected.length ? `调整 ${affected.length} 项原日程 · 涉及 ${duration} 分钟` : "原日程无需调整"}</h3>
    {changes.length > 0 && table(changes.sort((a,b) => Number(b.op === "create")-Number(a.op === "create") || Date.parse(a.afterStartAt)-Date.parse(b.afterStartAt)))}
    {fixed.length > 0 && <details open={!plan.feasible}><summary>保持不变的日程与原因（{fixed.length}）</summary>{table(fixed)}</details>}
  </section>;
}
