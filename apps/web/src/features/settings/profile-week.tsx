import type { ApiComponents } from "@/api/client";
import { EmptyState, ErrorState, InlineError, LoadingState } from "@/components/ui/states";
import { categoryLabels } from "@/features/calendar/queries";
import { ReviewEnergyTrend } from "@/features/review/energy-trend";
import { FocusTrend } from "@/features/review/focus-trend";
import { dayRange, shiftDay } from "@/lib/datetime";

type Schedule = ApiComponents["ScheduleItemDTO"];
function PlannedDays({ summary, items }: { summary: ApiComponents["ReviewSummaryResponse"]; items: Schedule[] }) {
  const days = Array.from({ length: 7 }, (_, index) => {
    const day = shiftDay(summary.from, index), range = dayRange(day, summary.timezone);
    const start = Date.parse(range.from), end = Date.parse(range.to);
    const intersecting = items.filter(item => item.status !== "cancelled" && Date.parse(item.startAt) < end && Date.parse(item.endAt) > start);
    return { day, minutes: intersecting.length ? Math.round(intersecting.reduce((sum, item) => sum + (Math.min(end, Date.parse(item.endAt)) - Math.max(start, Date.parse(item.startAt))) / 60_000, 0) * 10) / 10 : null };
  });
  if (!days.some(day => day.minutes !== null)) return <p className="profile-unavailable">近 7 天没有有效日程可绘制每日计划。</p>;
  const max = Math.max(60, ...days.map(day => day.minutes ?? 0));
  return <div className="profile-plan-trend"><h3>每日计划时长</h3>
    <svg viewBox="0 0 640 190" role="img" aria-label="近 7 天每日计划时长">
      <title>按账户时区汇总的每日计划分钟数，未安排日期保留空缺</title>
      {[0, max / 2, max].map(value => <g key={value}><line x1="44" x2="608" y1={144 - value / max * 110} y2={144 - value / max * 110} className="profile-plan-grid" /><text x="38" y={148 - value / max * 110} textAnchor="end">{Math.round(value)}</text></g>)}
      {days.map(({ day, minutes }, index) => <g key={day}><text x={64 + index * 88} y="172" textAnchor="middle">{day.slice(5)}</text>{minutes !== null && <circle data-day={day} cx={64 + index * 88} cy={144 - minutes / max * 110} r="5"><title>{day} · 计划 {minutes} 分钟</title></circle>}</g>)}
    </svg><p>仅统计真实日程与各本地日期相交的计划分钟数；未安排日期不补点，不代表实际专注时长。重叠日程分别计入。</p>
  </div>;
}

export function ProfileWeek({ summary, pending, error, retry, plannedItems, plansPending, plansError }: { summary?: ApiComponents["ReviewSummaryResponse"]; pending: boolean; error: unknown; retry: () => void; plannedItems: Schedule[]; plansPending: boolean; plansError: unknown }) {
  const hasData = Boolean(summary && (summary.focus.sessionCount || summary.energy.recordedDays || summary.schedule.totalItems || summary.schedule.cancelledItems));
  return <section className="surface-card profile-trends">
    <div className="profile-chart-heading"><div><h2>近 7 天专注与认知能量</h2><p>{summary ? `${summary.from} ~ ${summary.to} · ${summary.timezone}` : "按账户时区读取最近 7 个自然日"}</p></div></div>
    {pending ? <LoadingState label="正在读取近 7 天趋势" /> : !summary ? <ErrorState error={error} retry={retry} /> : <>
      <InlineError error={error} />
      {hasData ? <div className="profile-week-content">
        <FocusTrend summary={summary} />
        {summary.energy.recordedDays ? <ReviewEnergyTrend summary={summary} title="近 7 天认知能量" embedded /> : <p className="profile-unavailable">近 7 天尚无精力快照。下方仅展示已安排的计划，不补造能量分数。</p>}
        <details className="review-trend-values"><summary>查看每日计划时长</summary>{plansPending ? <LoadingState label="正在读取每日计划" /> : plansError ? <InlineError error={plansError} /> : <PlannedDays summary={summary} items={plannedItems} />}</details>
        <div className="profile-week-plan" role="group" aria-label="近 7 天计划统计"><h3>7 天计划 {summary.schedule.totalPlannedMinutes} 分钟</h3><p>{summary.schedule.totalItems} 项有效安排 · 已完成 {summary.schedule.completedItems} 项 · {summary.schedule.completionRate === null ? "无有效日程，完成率未计算" : `完成率 ${Math.round(summary.schedule.completionRate * 100)}%`}</p><dl>{summary.schedule.byCategory.map(category => <div key={category.category}><dt>{categoryLabels[category.category]}</dt><dd>{category.plannedMinutes} 分钟 · {category.itemCount} 项</dd></div>)}</dl><small>日程按周期相交的完整计划时长统计。接口提供周期汇总，不将它推算成每日实际专注时长。</small></div>
      </div> : <EmptyState title="近 7 天暂无精力快照或计划记录" description="在独立 App 同步穿戴数据或添加日程后查看。缺失日期保持空缺，计划时长不会被填充为实际专注。" action="查看日历" to="/calendar" />}
    </>}
  </section>;
}
