import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertTriangle, Database } from "@/components/ui/reference-icons";
import { apiClient } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { InlineError, LoadingState } from "@/components/ui/states";
import "./retention.css";

const PRESETS = [0, 90, 180, 365] as const;
const MIN_DAYS = 30;
const MAX_DAYS = 3650;

function presetNote(days: number) {
  if (days === 0) return "默认，不清理";
  if (days === 90) return "三个月";
  if (days === 180) return "半年";
  return "一年";
}
export function formatRetentionDays(days: number) {
  if (days % 365 === 0) return `${days / 365} 年`;
  if (days % 30 === 0) return `${days / 30} 个月`;
  return `${days} 天`;
}

/** 供抽屉入口显示当前状态，与卡片共用同一份缓存。
 *  enabled=false 时只在抽屉关闭期间跳过请求，打开后自动拉取。 */
export function useRetentionPolicy(enabled = true) {
  return useQuery({
    queryKey: queryKeys.retention.policy,
    queryFn: async () => unwrap(await apiClient.GET("/api/v1/retention")),
    staleTime: 30_000,
    enabled,
  });
}

/**
 * 保留策略编辑器本体（不含外壳）。
 * 卡片版与弹窗版共用，避免两处维护同一套交互。
 */
function RetentionEditor({ onSaved }: { onSaved?: () => void }) {
  const cache = useQueryClient();
  const policy = useRetentionPolicy();
  const [draft, setDraft] = useState<number | null>(null);
  const [custom, setCustom] = useState(false);
  const [customText, setCustomText] = useState("45");
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [purged, setPurged] = useState<number | null>(null);

  const save = useMutation({
    mutationFn: async (days: number) => unwrap(await apiClient.PUT("/api/v1/retention", { body: { retentionDays: days } })),
    onSuccess: () => {
      setDraft(null);
      setPurged(null);
      void cache.invalidateQueries({ queryKey: queryKeys.retention.policy });
      onSaved?.();
    },
  });
  const purge = useMutation({
    mutationFn: async () => unwrap(await apiClient.POST("/api/v1/retention/purge", { body: { confirm: true } })),
    onSuccess: result => {
      setPurged(result.deletedSamples);
      setConfirmOpen(false);
      void cache.invalidateQueries({ queryKey: queryKeys.retention.policy });
    },
  });

  if (policy.isPending) return <LoadingState label="正在读取数据保留策略" />;

  // 用 ?? 兜底：接口异常或字段缺失时退化为"未启用 + 0 条"，
  // 而不是让 undefined 传到 toLocaleString 上直接崩掉整页。
  const saved = policy.data?.retentionDays ?? 0;
  const pending = policy.data?.pendingSamples ?? 0;
  const current = draft ?? saved;
  const customNumber = Number(customText);
  const customValid = Number.isInteger(customNumber) && customNumber >= MIN_DAYS && customNumber <= MAX_DAYS;
  const dirty = draft !== null && draft !== saved;
  const disabled = save.isPending || purge.isPending;

  function pick(days: number) {
    setCustom(false);
    setDraft(days);
    setPurged(null);
    save.reset();
  }
  function pickCustom() {
    setCustom(true);
    if (customValid) setDraft(customNumber);
  }

  return <>
    <div className="settings-retention-options" role="radiogroup" aria-label="原始生理数据保留期限">
      {PRESETS.map(days => <label key={days} className={!custom && current === days ? "selected" : ""}>
        <input type="radio" name="retention-days" checked={!custom && current === days} disabled={disabled} onChange={() => pick(days)} />
        <strong>{days === 0 ? "永久保留" : formatRetentionDays(days)}</strong>
        <small>{presetNote(days)}</small>
      </label>)}
      <label className={custom ? "selected" : ""}>
        <input type="radio" name="retention-days" checked={custom} disabled={disabled} onChange={pickCustom} />
        <strong>自定义</strong>
        <small>30–3650 天</small>
      </label>
    </div>

    {custom && <div className="settings-retention-custom">
      <label>保留<input type="number" aria-label="自定义保留天数" min={MIN_DAYS} max={MAX_DAYS} step={1} value={customText} disabled={disabled}
        onChange={event => {
          const text = event.target.value;
          setCustomText(text);
          const value = Number(text);
          setDraft(Number.isInteger(value) && value >= MIN_DAYS && value <= MAX_DAYS ? value : null);
        }} />天</label>
      <span className={customValid ? "hint" : "hint invalid"}>{customValid ? "最短 30 天（保证精力基线可算）" : "请输入 30–3650 之间的整数"}</span>
    </div>}

    <div className="settings-retention-summary">
      <span>{current === 0
        ? "当前为永久保留，不会自动清理任何原始样本。"
        : <>按当前设置，下一次清理将删除 <b>{pending.toLocaleString("zh-CN")}</b> 条原始样本（早于 {formatRetentionDays(current)}）。</>}</span>
    </div>

    <InlineError error={policy.error ?? save.error ?? purge.error} />

    <div className="settings-retention-foot">
      <Button variant="ghost" size="sm" disabled={disabled || pending === 0} onClick={() => { setConfirmOpen(true); purge.reset(); }}>
        立即清理
      </Button>
      <span role="status" className="settings-save-state">
        {purged !== null ? `已清理 ${purged.toLocaleString("zh-CN")} 条` : save.isSuccess && !dirty ? "保留期限已保存" : dirty ? "有未保存的更改" : ""}
      </span>
      <span className="settings-retention-spacer" />
      <Button variant="secondary" pending={save.isPending} disabled={disabled || !dirty || (custom && !customValid)} onClick={() => save.mutate(current)}>
        保存保留期限
      </Button>
    </div>

    <Dialog open={confirmOpen} onOpenChange={next => { if (!purge.isPending) setConfirmOpen(next); }} width={400}
      title="立即清理原始生理样本？"
      description={`将删除 ${pending.toLocaleString("zh-CN")} 条早于 ${current === 0 ? "—" : formatRetentionDays(current)} 的原始样本，清理后无法恢复。`}
      footer={<>
        <Button variant="ghost" disabled={purge.isPending} onClick={() => setConfirmOpen(false)}>取消</Button>
        <Button variant="danger" pending={purge.isPending} onClick={() => purge.mutate()}>确认清理</Button>
      </>}>
      <p className="settings-retention-confirm">
        <AlertTriangle size={15} />日程、目标、专注记录与精力曲线不受影响。
      </p>
    </Dialog>
  </>;
}

/** 卡片形态：用于 /settings 的账户设置页。 */
export function RetentionSettings() {
  return <article className="settings-retention-card surface-card">
    <div className="settings-section-heading">
      <span className="settings-section-icon"><Database size={19} /></span>
      <div><h2>数据保留与清理</h2><p>原始生理数据到期自动清理；日程、目标与专注记录永久保留。</p></div>
    </div>
    <RetentionEditor />
  </article>;
}

/** 弹窗形态：用于「我的」页右侧的偏好抽屉入口。 */
export function RetentionDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  return <Dialog open={open} onOpenChange={next => { if (!next) onClose(); }} width={460} className="retention-dialog"
    title="数据保留与清理" description="原始生理数据到期自动清理；日程、目标与专注记录永久保留。">
    <RetentionEditor onSaved={onClose} />
  </Dialog>;
}
