import React, { useState } from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { closeOrder } from "../api";
import type { Consumption, Execution } from "../domain/execution";
import {
  closureDefaults,
  closureLeftover,
  closureLosses,
  type ClosureRow,
  type ConsumptionSummary,
  type Order,
} from "../domain/order";

/** A perda de cada material, congelada no primeiro envio para que o reenvio repita a mesma carga. */
const LOSSES = "losses";

const noEconomy: ConsumptionSummary = { saving: null, excess: null, net: null, materials: [] };

/** Sem o consumo (leitura recusada), a conferência abre com previsto zero; sem as reservas, ela espera. */
export function closureRows(summary: ConsumptionSummary | "error" | null, progress: Execution | "error" | null) {
  const known = summary === "error" ? noEconomy : summary;
  const materials = progress === "error" ? [] : progress?.materials;
  return known && materials ? closureDefaults(known, materials) : null;
}

function ReviewTable({ rows, change }: Readonly<{ rows: ClosureRow[]; change: (id: string, loss: string) => void }>) {
  return (
    <div className="shift-table-scroll">
      <table className="shift-table" aria-label="Conferência dos materiais">
        <thead>
          <tr>
            {["Material", "Previsto", "Já baixado", "Sobra", "Perda"].map((label) => (
              <th scope="col" key={label}>
                {label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.materialId}>
              <th scope="row">{row.name}</th>
              <td data-label="Previsto">{row.planned === null ? "—" : displayQuantity(row.planned, row.unitCode)}</td>
              <td data-label="Já baixado">{displayQuantity(row.actual, row.unitCode)}</td>
              <td data-label="Sobra">{displayQuantity(closureLeftover(row.leftover, row.loss), row.unitCode)}</td>
              <td data-label="Perda">
                <input
                  type="text"
                  inputMode="decimal"
                  aria-label={"Perda de " + row.name}
                  value={row.loss}
                  onChange={(e) => change(row.materialId, e.target.value)}
                />{" "}
                {row.unitCode}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/**
 * Encerrar OS (Economia): por material, o previsto, o já baixado, a sobra (a reserva restante menos a perda digitada, que volta ao livre) e a perda,
 * vazia quando não há. Só a perda maior que zero vai ao servidor, que a baixa antes de devolver a reserva. O intermediário
 * continua pedindo o custo total.
 */
export function ClosureReview({
  order,
  defaults,
  done,
}: Readonly<{ order: Order; defaults: ClosureRow[]; done: () => void }>) {
  const api = useApi();
  const [rows, setRows] = useState(defaults);
  const losses = closureLosses(rows);
  const fields: EntryField[] = [{ name: "reason", label: "Motivo do encerramento", maxLength: 500 }];
  if (order.output) fields.push({ name: "totalCost", label: "Custo total apurado (R$)", kind: "money" });
  function close(body: Record<string, string | number>) {
    const { [LOSSES]: frozen, ...rest } = body;
    const materials = JSON.parse(String(frozen)) as Consumption[];
    return closeOrder(api, order.id, materials.length ? { ...rest, materials } : rest);
  }
  return (
    <section className="no-print">
      <details>
        <summary>Encerrar OS</summary>
        <p>Confira as unidades recebidas, a sobra e a perda de cada material antes de encerrar.</p>
        {rows.length > 0 && (
          <ReviewTable
            rows={rows}
            change={(id, loss) => setRows(rows.map((row) => (row.materialId === id ? { ...row, loss } : row)))}
          />
        )}
        {typeof losses === "string" && <p role="alert">{losses}</p>}
        <EntryForm
          command={"production.close:" + order.id}
          label="Confirmar encerramento"
          fields={fields}
          capture={(values) => (typeof losses === "string" ? null : { ...values, [LOSSES]: JSON.stringify(losses) })}
          submit={(_, body) => close(body)}
          done={done}
        />
      </details>
    </section>
  );
}
