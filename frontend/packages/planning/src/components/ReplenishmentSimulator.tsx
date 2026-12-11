import React, { useState } from "react";
import { TYPED_STEP } from "@erp/shared/domain/decimal";
import { currentWeek } from "@erp/shared/format/dates";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths, type ReplenishmentResult } from "../api";

function Result({ value }: Readonly<{ value: ReplenishmentResult }>) {
  const shown = (quantity: string) => displayQuantity(quantity, value.unit);
  return (
    <p>
      Consumo no período: {shown(value.consumed)} · Físico: {shown(value.physical)} · Disponível:{" "}
      {shown(value.available)} · {value.reorder ? "Repor" : "Acima do limite"}
    </p>
  );
}

/** Simula a reposição em um período editável, do domingo até hoje no calendário da fábrica. */
export function ReplenishmentSimulator() {
  const api = useApi();
  const week = currentWeek(useTimeZone());
  const materials = useRead<{ id: string; name: string }[]>(api, planningPaths.stockMaterials);
  const [path, setPath] = useState<string | null>(null);
  const result = useRead<ReplenishmentResult>(api, path);
  return (
    <section>
      <h2>Reposição de matéria-prima</h2>
      <form
        className="replenishment-form"
        onSubmit={(e) => {
          e.preventDefault();
          const query = new URLSearchParams(
            Array.from(new FormData(e.currentTarget), ([k, v]) => [k, typeof v === "string" ? v : ""]),
          );
          if (!query.get("threshold")) query.delete("threshold");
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
          De <input name="from" defaultValue={week.from} type="date" required />
        </label>
        <label>
          Até <input name="until" defaultValue={week.until} type="date" required />
        </label>
        <label>
          Saldo de referência{" "}
          <select name="basis" defaultValue="physical">
            <option value="available">Disponível</option>
            <option value="physical">Físico</option>
          </select>
        </label>
        <label>
          Limite na unidade do material{" "}
          <input name="threshold" type="number" step={TYPED_STEP} min="0" placeholder="Consumo do período" />
        </label>
        <button type="submit">Simular reposição</button>
      </form>
      {materials.value === "error" && <ReadError retry={materials.reload} />}
      {result.value === "error" ? (
        <ReadError retry={result.reload} refusal={result.refusal} />
      ) : (
        result.value && <Result value={result.value} />
      )}
    </section>
  );
}
