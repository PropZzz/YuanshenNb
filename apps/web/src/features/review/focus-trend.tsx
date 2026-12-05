import type { ApiComponents } from "@/api/client";
import { shiftDay } from "@/lib/datetime";

export const formatFocusMinutes = (minutes: number) => new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 1 }).format(minutes);

export function FocusTrend({ summary, title = "近 7 天实际专注时长" }: { summary: ApiComponents["ReviewSummaryResponse"]; title?: string }) {
  const points = summary.focus.daily;
  const span = Math.round((Date.parse(`${summary.to}T12:00:00Z`) - Date.parse(`${summary.from}T12:00:00Z`)) / 86_400_000);
  const x = (day: string) => 54 + (Date.parse(`${day}T12:00:00Z`) - Date.parse(`${summary.from}T12:00:00Z`)) / 86_400_000 / Math.max(1, span) * 540;
  const max = Math.max(30, ...points.map(point => point.focusMinutes));
  const ticks = Array.from({ length: 7 }, (_, index) => shiftDay(summary.from, index));
  return <section className="profile-focus-trend"><h3>每日实际专注时长</h3><p>来自已保存的专注片段，按开始日期归属；未记录日期留空，暂停与休息不计入。</p>
    {points.length ? <svg viewBox="0 0 640 190" role="img" aria-label={title}>
      <title>{title}</title><desc>{summary.from} 至 {summary.to}，共 {summary.focus.sessionCount} 个真实片段，合计 {formatFocusMinutes(summary.focus.totalFocusMinutes)} 分钟。</desc>
      {[0, max / 2, max].map(value => <g key={value}><line x1="36" x2="618" y1={148 - value / max * 116} y2={148 - value / max * 116} className="profile-plan-grid" /><text x="30" y={152 - value / max * 116} textAnchor="end">{formatFocusMinutes(value)}</text></g>)}
      {points.map(point => <rect key={point.localDay} data-day={point.localDay} x={x(point.localDay) - 14} y={148 - point.focusMinutes / max * 116} width="28" height={point.focusMinutes / max * 116} rx="4"><title>{point.localDay} · 实际专注 {formatFocusMinutes(point.focusMinutes)} 分钟 · {point.sessionCount} 个片段</title></rect>)}
      {ticks.map(day => <text key={day} x={x(day)} y="176" textAnchor="middle">{day.slice(5)}</text>)}
    </svg> : <p className="profile-unavailable">近 7 天暂无实际专注记录</p>}
    {points.length > 0 && <details className="review-trend-values"><summary>查看专注日期与片段明细</summary><dl className="profile-focus-values">{points.map(point => <div key={point.localDay}><dt>{point.localDay}</dt><dd>{formatFocusMinutes(point.focusMinutes)} 分钟 · {point.sessionCount} 个片段</dd></div>)}</dl></details>}
  </section>;
}
