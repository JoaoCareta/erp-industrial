import React, { useContext } from "react";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { minutesEach, timeName } from "@erp/shared/domain/parameters";
import { NumberInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { eachText, perMany, perOne } from "../domain/cycle";
import type { FieldValue } from "../domain/sectorFields";
import type { StepParameter } from "../domain/sheet";
import { StepUnit } from "./StepUnit";

type Props = { name: string; saved: StepParameter | undefined; set: (value: FieldValue | undefined) => void };

/**
 * O campo Tempo do setor: os minutos e a cada quantas peças eles valem (vazio, 1). A conta por peça fica ao lado, para o
 * "a cada" esquecido aparecer na hora. O campo só sai da etapa com os dois vazios; "a cada" sem minutos os pede.
 */
export function TimeField({ name, saved, set }: Readonly<Props>) {
  const { per } = useContext(StepUnit);
  const label = timeName(name);
  const time = { minutes: saved?.minutes ?? undefined, every: saved?.every ?? undefined };
  const keep = (next: typeof time) => set(next.minutes === undefined && next.every === undefined ? undefined : next);
  return (
    <div className="cycle-fields">
      <label>
        {label} (min){" "}
        <NumberInput
          required={time.every !== undefined}
          value={time.minutes}
          onNumber={(minutes) => keep({ ...time, minutes })}
        />
      </label>
      <IntegerInput
        label="a cada"
        aria-label={`${label} a cada (${perMany[per]})`}
        placeholder="1"
        min={1}
        max={numberLimits.perCycle}
        value={time.every}
        onInteger={(every) => keep({ ...time, every })}
      />
      <span>{perMany[per]}</span>
      {time.minutes !== undefined && <strong>= {eachText(minutesEach(time), "min", perOne[per])}</strong>}
    </div>
  );
}
