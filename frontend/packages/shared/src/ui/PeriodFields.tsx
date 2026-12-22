import React from "react";
import { zoneName } from "../format/dates";
import { useTimeZone } from "../session/PlantSession";

type Period = { from: string; until: string };
type Props = Period & { set: (period: Period) => void; invalid: boolean };

/** Início e fim do período no calendário da fábrica; as datas recusadas ([invalid]) ficam marcadas junto do motivo. */
export function PeriodFields({ from, until, set, invalid }: Readonly<Props>) {
  const timeZone = useTimeZone();
  const field = (label: string, name: keyof Period, value: string) => {
    const change = (e: React.SyntheticEvent<HTMLInputElement>) => set({ from, until, [name]: e.currentTarget.value });
    return (
      <label>
        {label} <input type="date" value={value} aria-invalid={invalid} onInput={change} onChange={change} />
      </label>
    );
  };
  return (
    <div className="shift-dates">
      {field("Início do período", "from", from)}
      {field("Fim do período", "until", until)}
      <span>Calendário da fábrica · {zoneName(timeZone)}</span>
    </div>
  );
}
