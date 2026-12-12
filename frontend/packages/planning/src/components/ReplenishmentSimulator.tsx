import React, { useState } from "react";
import { currentWeek } from "@erp/shared/format/dates";
import { moneyValue } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths, type ReplenishmentResult } from "../api";

/** Sem limite digitado, repõe com o saldo abaixo do consumo do período, como o resumo semanal (T2-02); com limite, até ele. */
function Result({ value, threshold }: Readonly<{ value: ReplenishmentResult; threshold: string | null }>) {
  const shown = (quantity: string) => displayQuantity(quantity, value.unit);
  return (
    <p>
      Consumo no período: {shown(value.consumed)} · Físico: {shown(value.physical)} · Disponível:{" "}
      {shown(value.available)} · Limite: {threshold ? shown(threshold) : "consumo do período"} ·{" "}
      {value.reorder ? "Repor" : "Saldo suficiente"}
    </p>
  );
}

/** Simula a reposição em um período editável, do domingo até hoje no calendário da fábrica. */
export function ReplenishmentSimulator() {
  const api = useApi();
  const week = currentWeek(useTimeZone());
  const materials = useRead<{ id: string; name: string }[]>(api, planningPaths.stockMaterials);
  const [path, setPath] = useState<string | null>(null);
  const [threshold, setThreshold] = useState<string | null>(null);
  const result = useRead<ReplenishmentResult>(api, path);
  // A recusa do servidor vale para o período simulado: mudar uma data a tira e a marca das datas sai (Terceiro dia, Q2-02).
  const [edited, setEdited] = useState(false);
  const refused = result.refusal !== null && !edited;
  return (
    <section>
      <h2>Reposição de matéria-prima</h2>
      <form
        className="replenishment-form"
        onChange={() => setEdited(true)}
        onSubmit={(e) => {
          e.preventDefault();
          setEdited(false);
          const query = new URLSearchParams(
            Array.from(new FormData(e.currentTarget), ([k, v]) => [k, typeof v === "string" ? v : ""]),
          );
          const typed = moneyValue(query.get("threshold") ?? "");
          if (typed) query.set("threshold", typed);
          else query.delete("threshold");
          setThreshold(typed || null);
          setPath(planningPaths.replenishment(query));
        }}
      >
        <label>
          Material{" "}
          <select name="material" required>
            <option value="">Selecione</option>
            {materials.value &&
              materials.value !== "error" &&
              materials.value.map((m) => (
                <option key={m.id} value={m.id}>
                  {m.name}
                </option>
              ))}
          </select>
        </label>
        <label>
          De <input name="from" defaultValue={week.from} type="date" required aria-invalid={refused || undefined} />
        </label>
        <label>
          Até <input name="until" defaultValue={week.until} type="date" required aria-invalid={refused || undefined} />
        </label>
        <label>
          Saldo de referência{" "}
          <select name="basis" defaultValue="physical">
            <option value="available">Disponível</option>
            <option value="physical">Físico</option>
          </select>
        </label>
        <label>
          Limite na unidade do material <AmountInput name="threshold" placeholder="Consumo do período" />
        </label>
        <button type="submit">Simular reposição</button>
      </form>
      {materials.value === "error" && <ReadError retry={materials.reload} />}
      {result.value === "error" && !(edited && result.refusal !== null) && (
        <ReadError retry={result.reload} refusal={result.refusal} />
      )}
      {result.value && result.value !== "error" && <Result value={result.value} threshold={threshold} />}
    </section>
  );
}
