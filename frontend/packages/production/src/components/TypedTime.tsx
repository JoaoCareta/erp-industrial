import React, { useId, useState } from "react";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { quiet } from "@erp/shared/ui/forms";
import { FieldError, refusedField } from "./common";
import { NO_TIME, typedMinutes } from "../domain/starts";

/** As horas e os minutos digitados, como estão nos campos. */
type TimeFields = { hours: string; minutes: string };

/**
 * O "Quanto tempo levou" do apontamento: [worked] são os minutos ou a recusa, e nada com o início da própria conta (o tempo é
 * medido e a tela não pergunta). [ask] marca que o registro pediu o tempo: daí em diante o vazio também recusa.
 */
export function useTypedTime(started: boolean) {
  const [time, setTime] = useState<TimeFields>({ hours: "", minutes: "" });
  const [asked, setAsked] = useState(false);
  const worked = started ? undefined : typedMinutes(time.hours, time.minutes);
  return { time, change: setTime, worked, asked, ask: () => setAsked(true) };
}

/**
 * Os campos `h` e `min`, só para quem não iniciou a etapa. A frase é da tela, junto dos campos (ADR 0019): a faixa recusa
 * enquanto se digita e o navegador não abre a bolha dele; o vazio recusa ao registrar, sem ir ao servidor.
 */
export function TypedTime({ time, change, worked, asked }: Readonly<ReturnType<typeof useTypedTime>>) {
  const hoursId = useId();
  const errorId = useId();
  if (worked === undefined) return null;
  const refusal = typeof worked === "string" && (worked !== NO_TIME || asked) ? worked : "";
  const shared = { ...refusedField(errorId, refusal), onInvalid: quiet(!!refusal) };
  return (
    <fieldset className="typed-time">
      <legend>Quanto tempo levou</legend>
      <label htmlFor={hoursId}>
        <span>
          <AmountInput {...shared} id={hoursId} value={time.hours} onValue={(hours) => change({ ...time, hours })} /> h
        </span>
      </label>
      <label>
        <span>
          <input
            {...shared}
            type="number"
            min="0"
            max={numberLimits.workedMinutes}
            step="1"
            value={time.minutes}
            onChange={(e) => change({ ...time, minutes: e.target.value })}
          />{" "}
          min
        </span>
      </label>
      <FieldError id={errorId} text={refusal} />
    </fieldset>
  );
}
