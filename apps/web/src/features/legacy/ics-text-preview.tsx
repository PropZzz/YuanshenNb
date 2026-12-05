import { useState } from "react";
import { Link } from "react-router-dom";
import { Check, FileUp } from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { localInput } from "@/lib/datetime";
import type { IcsTextImport } from "./use-ics-text-import";
import "./ics-text-preview.css";

export function IcsTextPreview({ importer, timezone }: { importer: IcsTextImport; timezone: string }) {
  const [visible, setVisible] = useState(100);
  const { rows, results, selected, count, busy, uncertain, failed, status } = importer;
  const first = rows.find(row => row.payload);
  const valid = rows.filter(row => row.payload && !row.duplicate).length;
  return <div className="integration-ics-preview">
    <div className="integration-ics-heading"><h3>已解析 {rows.length} 条日程</h3><span>已选 {count} 条</span></div>
    <div className="integration-ics-counts"><span>可导入 {valid} 条</span><span>重复 {rows.filter(row => row.duplicate).length} 条</span><span>重叠预警 {rows.filter(row => !row.duplicate && row.conflicts?.length).length} 条</span><span>错误 {rows.filter(row => row.error).length} 条</span></div>
    {first?.payload && <div className="legacy-preview-fields"><div><small>首条日程标题</small><strong>{first.title}</strong></div><div><small>首条时间段 · {timezone}</small><strong>{localInput(first.payload.startAt, timezone).replace("T", " ")} — {localInput(first.payload.endAt, timezone).replace("T", " ")}</strong></div></div>}
    <div className="integration-ics-rows" aria-label="ICS 日程预览">{rows.slice(0, visible).map((row, index) => <label className="integration-ics-row" key={row.id}>
      <input type="checkbox" aria-label={`选择${row.title}`} checked={selected.has(row.id)} disabled={busy || uncertain || !row.payload || row.duplicate || results[row.id]?.state === "saved"} onChange={event => importer.select(row.id, event.target.checked)} />
      <span><strong>{row.title}</strong>{row.payload && <small>{localInput(row.payload.startAt, timezone).replace("T", " ")} — {localInput(row.payload.endAt, timezone).replace("T", " ")}</small>}
        {row.error && <small className="integration-ics-error">第 {index + 1} 条：{row.error}</small>}
        {row.duplicate && <small>原文内或当前日历中重复，已跳过</small>}
        {!row.duplicate && !!row.conflicts?.length && <small className="integration-ics-warning">时段重叠预警：{row.conflicts.join("、")}。保存时仍由服务端检查。</small>}
        {results[row.id]?.state === "saved" && <small className="integration-ics-saved"><Check size={14} />已成功导入</small>}
        {results[row.id]?.message && <small className="integration-ics-error">{results[row.id].message}</small>}
      </span>
    </label>)}</div>
    {visible < rows.length && <Button variant="ghost" onClick={() => setVisible(value => value + 100)}>显示更多日程</Button>}
    <p className="integration-ics-note">未标明时区的时间按 {timezone} 解析。重复项跳过；重叠预警比对原文与本次读取的日程，保存时仍由服务端校验，不会覆盖既有日程。</p>
    <p role="status" className="notice">{status}</p>
    <div className="legacy-stack"><Button onClick={() => void importer.confirm()} pending={busy} disabled={!count || uncertain}><FileUp size={16} />{failed ? `重试失败条目（${count} 条）` : `确认导入选中日程（${count} 条）`}</Button>{(importer.saved > 0 || uncertain) && <Link className="button button-secondary" to="/calendar">前往日历核对</Link>}</div>
  </div>;
}
