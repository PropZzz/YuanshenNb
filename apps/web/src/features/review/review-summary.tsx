import type { ApiComponents } from "@/api/client";
import { History, PieChart, ShieldCheck } from "@/components/ui/reference-icons";
import { categoryLabels, strategyLabels } from "@/features/calendar/queries";
import { EmptyBlock, Metric, SectionHeading } from "@/features/legacy/legacy-shared";
import { ReviewEnergyTrend } from "./energy-trend";
import { formatFocusMinutes } from "./focus-trend";

export const rescueReasonLabels = { urgent_task: "紧急任务", team_meeting_overload: "团队会议过载", wearable_fatigue: "穿戴疲劳" } as const;

export function ReviewSummary({ summary }: { summary: ApiComponents["ReviewSummaryResponse"] }) {
  const { schedule, energy, rescue, focus } = summary;
  const categories = schedule.byCategory;
  const plannedMinutes = schedule.totalPlannedMinutes;
  return <>
    <div className="legacy-metrics-grid">
      <Metric label="计划完成率（Execution）" value={schedule.completionRate === null ? "—" : `${Math.round(schedule.completionRate * 100)}%`} detail={schedule.totalItems ? `共规划 ${schedule.totalItems} 节点 · 已完成 ${schedule.completedItems} 节点` : "当前周期没有日程"} />
      <Metric label="计划 vs 实际时长" value={focus.sessionCount ? `${formatFocusMinutes(focus.totalFocusMinutes)} ` : "—"} unit={focus.sessionCount ? "分钟" : undefined} detail={focus.sessionCount ? `计划 ${formatFocusMinutes(plannedMinutes)} 分钟 · ${focus.accuracyRatio === null ? "无计划时长，精准度未计算" : `实际 / 计划 ${formatFocusMinutes(focus.accuracyRatio * 100)}%`}` : "暂无实际专注记录"} />
      <Metric label="救援方案采纳" value={rescue.totalCount} unit="次事件" detail={`仍生效 ${rescue.appliedCount} 次 · 已撤销 ${rescue.revertedCount} 次`} />
      <Metric label="周期精力均值" value={energy.averageScore === null ? "—" : Number(energy.averageScore.toFixed(1))} unit={energy.averageScore === null ? undefined : "分"} detail={energy.recordedDays ? `已记录 ${energy.recordedDays} 天 · 含估算与回放时据实标记` : "本周期暂无精力快照"} />
    </div>
    <ReviewEnergyTrend summary={summary} />
    <div className="legacy-review-charts">
      <section className="legacy-card legacy-workload"><SectionHeading icon={PieChart} title="工时负荷结构与专注深度" detail={`本周期计划 ${(plannedMinutes / 60).toFixed(1)}h`} /><p className="legacy-muted">按相交日程的完整计划时长统计，不代表实际工作时长；跨周期日程不按边界裁剪。</p>
        {schedule.totalItems ? <><div className="legacy-workload-composition" role="img" aria-label="本周期日程分类计划时长"><div>{categories.filter(category => category.plannedMinutes > 0).map(category => <i key={category.category} className={`category-${category.category}`} style={{ width: `${plannedMinutes ? category.plannedMinutes / plannedMinutes * 100 : 0}%` }} title={`${categoryLabels[category.category]} ${(category.plannedMinutes / 60).toFixed(1)}h`} />)}</div><p>{["0%", "25%", "50%", "75%", "100%"].map(label => <span key={label}>{label}</span>)}</p></div>
          <div className="legacy-workload-breakdown">{categories.map(category => <div key={category.category}><span><i className={`category-${category.category}`} />{categoryLabels[category.category]}</span><strong>{(category.plannedMinutes / 60).toFixed(1)}h</strong><small>{category.itemCount} 项 · 完成 {category.completedCount} 项</small></div>)}</div><div className="legacy-duration-summary"><ShieldCheck size={16} />已安排恢复缓冲 {categories.find(category => category.category === "recovery")?.plannedMinutes ?? 0} 分钟</div></> : <EmptyBlock title="当前周期没有日程" description="在智能日历创建并更新日程后，这里会显示真实的计划负荷分布。" />}
      </section>
      <section className="legacy-card legacy-attribution"><SectionHeading icon={History} title="救援触发与采纳策略" detail="完整周期统计" /><p className="legacy-muted">待执行 {schedule.pendingItems} 项 · 已取消 {schedule.cancelledItems} 项；原因分布包含已撤销事件，不推断实际延误或中断。</p>
        <div className="review-rescue-distribution" role="group" aria-label="周期救援触发原因"><h3>触发原因</h3><dl>{(Object.keys(rescueReasonLabels) as Array<keyof typeof rescueReasonLabels>).map(reason => <div key={reason}><dt>{rescueReasonLabels[reason]}</dt><dd>{rescue.byReason[reason]} 次</dd></div>)}</dl></div>
        <div className="review-rescue-distribution" role="group" aria-label="周期救援采纳策略"><h3>采纳策略</h3><dl>{(Object.keys(strategyLabels) as Array<keyof typeof strategyLabels>).map(strategy => <div key={strategy}><dt>{strategyLabels[strategy]}</dt><dd>{rescue.byStrategy[strategy]} 次</dd></div>)}</dl></div>
      </section>
    </div>
  </>;
}
