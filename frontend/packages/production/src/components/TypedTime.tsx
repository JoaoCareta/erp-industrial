import React, { useState } from "react";
import { quiet } from "@erp/shared/ui/forms";
import { HOURS_MAX, MINUTES_MAX, NO_TIME, typedMinutes } from "../domain/starts";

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
  if (worked === undefined) return null;
  const refusal = typeof worked === "string" && (worked !== NO_TIME || asked) ? worked : "";
  const field = (key: keyof TimeFields, max: number, unit: string) => (
    <label>
      <span>
        <input
          type="number"
          min="0"
          max={max}
          step="1"
          value={time[key]}
          aria-invalid={!!refusal || undefined}
          onInvalid={quiet(!!refusal)}
          onChange={(e) => change({ ...time, [key]: e.target.value })}
        />{" "}
        {unit}
      </span>
    </label>
  );
  return (
    <fieldset className="typed-time">
      <legend>Quanto tempo levou</legend>
      {field("hours", HOURS_MAX, "h")}
      {field("minutes", MINUTES_MAX, "min")}
      {refusal && <p role="alert">{refusal}</p>}
    </fieldset>
  );
}
