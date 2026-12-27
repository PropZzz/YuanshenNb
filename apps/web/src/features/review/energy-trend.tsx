import { useId } from "react";
import { Link } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { freshnessLabels, tierLabels } from "@/features/energy/queries";
import { shiftDay } from "@/lib/datetime";
import "./review.css";

type Point = ApiComponents["ReviewEnergyDailyPoint"];
const calendarDay = (day: string) => Date.parse(`${day}T12:00:00Z`) / 86_400_000;

export function ReviewEnergyTrend({ summary, title = "周期精力走势", embedded = false }: { summary: ApiComponents["ReviewSummaryResponse"]; title?: string; embedded?: boolean }) {
  const headingId = useId(), Heading = embedded ? "h3" : "h2";
  const { daily, recordedDays, peakDay, lowestDay } = summary.energy;
  const points = [...daily].sort((a, b) => a.localDay.localeCompare(b.localDay));
  const span = calendarDay(summary.to) - calendarDay(summary.from);
  const x = (day: string) => span ? 44 + (calendarDay(day) - calendarDay(summary.from)) / span * 612 : 350;
  const y = (score: number) => 178 - score / 100 * 144;
  const segments: Point[][] = [];
  for (const point of points) {
    const current = segments.at(-1);
    if (current && shiftDay(current.at(-1)!.localDay, 1) === point.localDay) current.push(point);
    else segments.push([point]);
  }
  const ticks = [...new Set([0, Math.round(span / 2), span])].map(offset => shiftDay(summary.from, offset));
  return <section className={`${embedded ? "" : "legacy-card "}review-energy-trend`} data-samples={recordedDays <= 3 ? "few" : recordedDays <= 7 ? "week" : "month"} aria-labelledby={headingId}>
    <div className="review-trend-heading"><Heading id={headingId}>{title}</Heading><span>已记录 {recordedDays} 天 · {summary.timezone}</span></div>
    <p className="review-trend-note">含作息估算，来源见每日详情，未记录的日期留空。</p>
    {points.length ? <>
      <svg viewBox="0 0 700 214" role="img" aria-label={title}>
        <title>{title}</title><desc>{summary.from} 至 {summary.to}，{recordedDays} 个已记录日期。未记录日期不补零、不推算；展开下方日期明细可核对每点的分数、档位及来源。</desc>
        {[0, 50, 100].map(value => <g key={value}><line x1="44" x2="656" y1={y(value)} y2={y(value)} className="review-trend-grid" /><text x="40" y={y(value) + 4} textAnchor="end">{value}</text></g>)}
        {segments.filter(segment => segment.length > 1).map(segment => <polyline key={segment[0].localDay} points={segment.map(point => `${x(point.localDay)},${y(point.score)}`).join(" ")} className="review-trend-line" />)}
        {points.map(point => <circle key={point.localDay} data-day={point.localDay} data-freshness={point.dataFreshness} cx={x(point.localDay)} cy={y(point.score)} r="4.5" className={`review-trend-point tier-${point.tier}`}><title>{point.localDay} · {point.score} 分 · {tierLabels[point.tier]} · {freshnessLabels[point.dataFreshness]} · {point.computedAt}</title></circle>)}
        {ticks.map(day => <text key={day} x={x(day)} y="204" textAnchor="middle">{day.slice(5).replace("-", "/")}</text>)}
      </svg>
      <p className="review-trend-extrema">{points.length === 1 ? <span>{points[0].localDay} · {points[0].score} 分</span> : <>{peakDay && <span>最高 {peakDay.localDay} · {peakDay.score} 分</span>}{lowestDay && <span>最低 {lowestDay.localDay} · {lowestDay.score} 分</span>}</>}</p>
      <details className="review-trend-values"><summary>查看每日精力与来源</summary><div className="review-trend-table"><table><caption className="sr-only">每日精力记录</caption><thead><tr><th>日期 / 更新时间</th><th>精力</th><th>档位</th><th>数据来源</th></tr></thead><tbody>{points.map(point => <tr key={point.localDay}><td>{point.localDay}<small><time dateTime={point.computedAt}>{new Intl.DateTimeFormat("zh-CN", { timeZone: summary.timezone, month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(point.computedAt))}</time></small></td><td>{point.score} 分</td><td>{tierLabels[point.tier]}</td><td>{freshnessLabels[point.dataFreshness]}</td></tr>)}</tbody></table></div></details>
    </> : <div className="review-trend-empty"><h3>本周期还没有精力记录</h3><p>在 App 同步穿戴数据，或查看根据作息估算的精力。</p><Link className="button button-outline button-sm" to="/energy">查看精力与穿戴同步</Link></div>}
  </section>;
}
