import type { ReactNode } from "react";

export function DetailBand({ label, className, children }: {
  label: string; className: string; children: ReactNode;
}) {
  return <section aria-label={label} className={`detail-band ${className}`}>{children}</section>;
}

export function SecondaryChoice({ label, hint, checked, disabled, onChange }: {
  label: string; hint?: string; checked: boolean; disabled?: boolean; onChange: (checked: boolean) => void;
}) {
  return <label className="secondary-choice">
    <span>{label}{hint && <small>{hint}</small>}</span>
    <input type="checkbox" aria-label={label} disabled={disabled} checked={checked}
      onChange={event => onChange(event.currentTarget.checked)} />
  </label>;
}
