import { CompletionScale } from "@/components/ui/completion-scale";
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
  return <><section className="legacy-card review-metrics-card">
    <div className="legacy-metrics-grid">
      <Metric label="日程完成率" value={schedule.completionRate === null ? "—" : `${Math.round(schedule.completionRate * 100)}%`} detail={schedule.totalItems ? `共规划 ${schedule.totalItems} 项 · 已完成 ${schedule.completedItems} 项` : "当前周期没有日程"} />
      <Metric label="实际专注" value={focus.sessionCount ? `${formatFocusMinutes(focus.totalFocusMinutes)} ` : "—"} unit={focus.sessionCount ? "分钟" : undefined} detail={focus.sessionCount ? `计划 ${formatFocusMinutes(plannedMinutes)} 分钟 · ${focus.accuracyRatio === null ? "暂无计划时长" : `占计划 ${formatFocusMinutes(focus.accuracyRatio * 100)}%`}` : "暂无实际专注记录"} />
      <Metric label="日程调整" value={rescue.totalCount} unit="次" detail={`仍生效 ${rescue.appliedCount} 次 · 已撤销 ${rescue.revertedCount} 次`} />
      <Metric label="平均精力" value={energy.averageScore === null ? "—" : Number(energy.averageScore.toFixed(1))} unit={energy.averageScore === null ? undefined : "分"} detail={energy.recordedDays ? `已记录 ${energy.recordedDays} 天 · 来源见每日详情` : "本周期还没有精力记录"} />
    </div>
    <div className="review-completion-bar"><span>周期日程完成进度</span><CompletionScale completed={schedule.completedItems} total={schedule.totalItems} label="本周期完成"/></div>
  </section>
    <div className="review-insights">
    <ReviewEnergyTrend summary={summary} />
    <div className="legacy-review-charts" data-adjusted={rescue.totalCount > 0}>
      <section className="legacy-card legacy-workload"><SectionHeading icon={PieChart} title="计划时间分配" detail={`本周期计划 ${(plannedMinutes / 60).toFixed(1)}h`} /><details className="copy-details"><summary>统计说明</summary><p>按本周期日程的完整计划时长统计，跨周期日程也计入，实际专注单独统计。</p></details>
        {schedule.totalItems ? <><div className="legacy-workload-composition" role="img" aria-label="本周期日程分类计划时长"><div>{categories.filter(category => category.plannedMinutes > 0).map(category => <i key={category.category} className={`category-${category.category}`} style={{ width: `${plannedMinutes ? category.plannedMinutes / plannedMinutes * 100 : 0}%` }} title={`${categoryLabels[category.category]} ${(category.plannedMinutes / 60).toFixed(1)}h`} />)}</div><p>{["0%", "25%", "50%", "75%", "100%"].map(label => <span key={label}>{label}</span>)}</p></div>
          <div className="legacy-workload-breakdown">{categories.map(category => <div key={category.category}><span><i className={`category-${category.category}`} />{categoryLabels[category.category]}</span><strong>{(category.plannedMinutes / 60).toFixed(1)}h</strong><small>{category.itemCount} 项 · 完成 {category.completedCount} 项</small></div>)}</div><div className="legacy-duration-summary"><ShieldCheck size={16} />已安排休息 {categories.find(category => category.category === "recovery")?.plannedMinutes ?? 0} 分钟</div></> : <EmptyBlock title="当前周期没有日程" description="添加日程后，即可查看时间分配。" />}
      </section>
      <section className="legacy-card legacy-attribution"><SectionHeading icon={History} title="调整原因与方案" /><p className="legacy-muted">待执行 {schedule.pendingItems} 项 · 已取消 {schedule.cancelledItems} 项。原因统计包含已撤销的调整。</p>
        {rescue.totalCount === 0 ? <p>本周期没有调整日程。</p> : <>
        <div className="review-rescue-distribution" role="group" aria-label="周期救援触发原因"><h3>触发原因</h3><dl>{(Object.keys(rescueReasonLabels) as Array<keyof typeof rescueReasonLabels>).map(reason => <div key={reason}><dt>{rescueReasonLabels[reason]}</dt><dd>{rescue.byReason[reason]} 次</dd></div>)}</dl></div>
        <div className="review-rescue-distribution" role="group" aria-label="周期救援采纳策略"><h3>采纳策略</h3><dl>{(Object.keys(strategyLabels) as Array<keyof typeof strategyLabels>).map(strategy => <div key={strategy}><dt>{strategyLabels[strategy]}</dt><dd>{rescue.byStrategy[strategy]} 次</dd></div>)}</dl></div>
        </>}
      </section>
    </div>
    </div>
  </>;
}
