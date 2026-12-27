import { useMemo, useState } from "react";
import { Select } from "@/components/ui/select";
import { localDateTimeToISO } from "@/lib/datetime";

import { clockOptions, offsetAt } from "./clock-options";
export { clockOptions } from "./clock-options";

export function useScheduleClock(value: string, zone: string, original?: string) {
  const [preferred, choose] = useState(original);
  const options = useMemo(() => clockOptions(value, zone, preferred), [value, zone, preferred]);
  const selected = preferred && options.length > 1
    ? options.find(option => option.offset === offsetAt(preferred, zone)) ?? options[0] : options[0];
  const instant = selected?.value;
  return { options, instant, choose, resolve: () => instant ?? localDateTimeToISO(value, zone) };
}

export function ClockChoice({label, clock}: {label: string; clock: ReturnType<typeof useScheduleClock>}) {
  if (clock.options.length < 2) return null;
  const name = label + "出现两次，请确认时区偏移";
  return <label className="field">{name}
    <Select aria-label={name} value={clock.instant} onValueChange={clock.choose}
      options={clock.options.map((option,index) => ({...option, label:`第 ${index + 1} 次 · ${option.label}`}))}/>
  </label>;
}
