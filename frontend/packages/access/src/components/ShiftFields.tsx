import React, { useId } from "react";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { toggledDay, weekDays, type ShiftProblem, type ShiftRow } from "../domain/schedule";

type RowProps = {
  row: ShiftRow;
  title: string;
  problem?: ShiftProblem;
  change: (row: ShiftRow) => void;
  remove: () => void;
};

/** Uma linha do horário: os dias, a entrada, a saída, o intervalo com o início dele, e a frase do que impede salvar. */
export function ShiftFields({ row, title, problem, change, remove }: Readonly<RowProps>) {
  const invalid = (field: ShiftProblem["field"]) => problem?.field === field || undefined;
  const explanation = useId();
  const time = (field: "start" | "end" | "breakStart", label: string) => (
    <label>
      {label}
      <input
        type="time"
        value={row[field]}
        aria-invalid={invalid(field)}
        onChange={(e) => change({ ...row, [field]: e.target.value })}
      />
    </label>
  );
  return (
    <fieldset aria-label={title} aria-describedby={problem ? explanation : undefined}>
      <div className="ua-shift">
        <div>
          <span className="ua-shift-title">Dias</span>
          <div className="ua-shift-days">
            {weekDays.map(({ name, day }) => (
              <label key={day}>
                <input
                  type="checkbox"
                  checked={row.days.includes(day)}
                  aria-invalid={invalid("days")}
                  onChange={() => change({ ...row, days: toggledDay(row.days, day) })}
                />
                {name}
              </label>
            ))}
          </div>
        </div>
        {time("start", "Entrada")}
        {time("end", "Saída")}
        <div>
          <IntegerInput
            label="Intervalo (min)"
            min={0}
            max={numberLimits.breakMinutes}
            value={row.breakMinutes}
            onInteger={(breakMinutes) => change({ ...row, breakMinutes })}
            aria-invalid={invalid("breakMinutes")}
          />
        </div>
        {time("breakStart", "Início do intervalo")}
        <button type="button" aria-label={"Remover " + title.toLowerCase()} onClick={remove}>
          Remover
        </button>
      </div>
      {problem && (
        <span id={explanation} role="alert" className="ua-field-error">
          {problem.text}
        </span>
      )}
    </fieldset>
  );
}
