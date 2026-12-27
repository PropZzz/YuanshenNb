import { Select } from "@/components/ui/select";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { InlineError } from "@/components/ui/states";
import { useGoals } from "@/features/planning/queries";
import { useFocusSession } from "./focus-session";

export function FocusCustomForm({ ownerId, defaultMinutes, disabled }: { ownerId: string; defaultMinutes: number; disabled: boolean }) {
  const [open, setOpen] = useState(false), [title, setTitle] = useState("自定义专注"), [goalId, setGoalId] = useState("");
  const goals = useGoals();
  return <div className="focus-custom-tools">
    <Button variant="outline" size="sm" disabled={disabled} aria-expanded={open} onClick={() => setOpen(value => !value)}>自定义专注</Button>
    {open && <form className="focus-custom-form" onSubmit={event => {
      event.preventDefault();
      if (disabled || !title.trim()) return;
      useFocusSession.getState().chooseCustom(ownerId, { title: title.trim(), goalId: goalId || undefined, totalSeconds: defaultMinutes * 60 });
      setOpen(false);
    }}>
      <label>专注名称<input aria-label="专注名称" value={title} maxLength={240} required disabled={disabled} onChange={event => setTitle(event.target.value)} /></label>
      <label>关联目标<Select variant="default" aria-label="关联目标" value={goalId} disabled={disabled || goals.isPending} onValueChange={value => setGoalId(value)} options={[{ value: "", label: "不关联目标" }, ...((goals.data?.items ?? []).filter(goal => goal.userId === ownerId).map(goal => ({ value: String(goal.id), label: String(goal.title) })))]} /></label>
      <p>默认专注 {defaultMinutes} 分钟，可在「我的」中调整。</p>
      <InlineError error={goals.error} />
      <div><Button type="submit" size="sm" disabled={disabled || !title.trim()}>使用此专注</Button><Button variant="ghost" size="sm" onClick={() => setOpen(false)}>取消</Button></div>
    </form>}
  </div>;
}
