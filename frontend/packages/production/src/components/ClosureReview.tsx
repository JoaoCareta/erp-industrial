import React, { useState } from "react";
import type { components } from "@erp/shared/api/schema";
import { parseDecimal } from "@erp/shared/domain/decimal";
import { textLimits } from "@erp/shared/domain/textLimits";
import { money, moneyText, plusLines } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { closeOrder, productionPaths } from "../api";
import { aligned } from "../domain/aligned";
import type { Consumption, Execution } from "../domain/execution";
import {
  closureDefaults,
  closureLeftover,
  closureLosses,
  closureNegatives,
  type ClosureRow,
  type ConsumptionSummary,
  type MaterialAvailability,
  type Order,
} from "../domain/order";

/** A perda de cada material, congelada no primeiro envio para que o reenvio repita a mesma carga. */
const LOSSES = "losses";

/** A conferência só abre com o consumo e as reservas lidos: sem um deles, o previsto ou a sobra sairiam zerados. */
export function closureRows(summary: ConsumptionSummary | "error" | null, progress: Execution | "error" | null) {
  if (!summary || summary === "error" || !progress || progress === "error") return null;
  return closureDefaults(summary, progress.materials);
}

function ReviewRow({ row, change }: Readonly<{ row: ClosureRow; change: (id: string, loss: string) => void }>) {
  const left = closureLeftover(row.leftover, row.loss);
  const text = aligned([row.planned, row.actual, left], row.unitCode);
  return (
    <tr>
      <th scope="row">{row.name}</th>
      <td data-label="Previsto">{row.planned === null ? "—" : text(row.planned)}</td>
      <td data-label="Já baixado">{text(row.actual)}</td>
      <td data-label="Sobra">{text(left)}</td>
      <td data-label="Perda">
        <span className="closure-loss">
          <AmountInput
            aria-label={"Perda de " + row.name}
            value={row.loss}
            onValue={(loss) => change(row.materialId, loss)}
          />
          <span>{row.unitCode}</span>
        </span>
      </td>
    </tr>
  );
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
            <ReviewRow key={row.materialId} row={row} change={change} />
          ))}
        </tbody>
      </table>
    </div>
  );
}

/**
 * O custo calculado do encerramento, o custo médio de cada material da OS e o serviço reconhecido dos
 * terceiros, que já está no total.
 */
type ClosureCost = components["schemas"]["ClosureCost"];

/** O custo calculado pelo servidor mais a perda digitada pelo custo médio, com duas casas. */
function withLosses(estimate: ClosureCost, losses: Consumption[] | string): string {
  const lost = typeof losses === "string" ? [] : losses;
  const lines = lost.map((line) => ({ quantity: line.quantity, unitCost: estimate.unitCosts[line.materialId] ?? "0" }));
  return plusLines(estimate.total, lines);
}

/**
 * O custo total apurado do intermediário, já com o que o ERP calcula (material baixado ao custo médio, perda do encerramento,
 * minutos × R$/hora das etapas e serviço dos terceiros), que acompanha a perda digitada até a pessoa alterá-lo. A parcela do
 * serviço aparece depois que o calculado chega.
 */
function ClosureCostField({
  orderId,
  losses,
  typed,
  type,
}: Readonly<{ orderId: string; losses: Consumption[] | string; typed: string | null; type: (text: string) => void }>) {
  const read = useRead<ClosureCost>(useApi(), productionPaths.closureCost(orderId));
  const cost = read.value && read.value !== "error" ? read.value : null;
  return (
    <div className="closure-cost">
      <label>
        Custo total apurado (R$)
        <AmountInput value={typed ?? (cost ? moneyText(withLosses(cost, losses)) : "")} onValue={type} />
      </label>
      <small>
        Calculado pelo ERP: material baixado ao custo médio, perda do encerramento, minutos × R$/hora das etapas e
        serviço reconhecido dos terceiros{cost && ` (${money(cost.service)})`}.
      </small>
      {read.value === "error" && (
        <ReadError retry={read.reload} refusal={read.refusal} message="Não foi possível calcular o custo desta OS." />
      )}
    </div>
  );
}

/** O custo do intermediário: o campo para quem vê custos; para os outros, o aviso de que o ERP o grava. */
function OutputCost(props: Readonly<Parameters<typeof ClosureCostField>[0] & { costs: boolean }>) {
  if (props.costs) return <ClosureCostField {...props} />;
  return <p>O ERP calcula e grava o custo apurado desta OS ao encerrar.</p>;
}

/** A perda maior que o estoque é aceita: a conferência só avisa, antes de confirmar, como o saldo vai ficar. */
function NegativeNotice({ orderId, rows }: Readonly<{ orderId: string; rows: ClosureRow[] }>) {
  const read = useRead<MaterialAvailability[]>(useApi(), productionPaths.materials(orderId));
  const { rows: stock, problem } = useRows(read, "Não foi possível conferir o estoque dos materiais.");
  return (
    <>
      {problem}
      {closureNegatives(rows, stock).map(({ materialId, name, balance }) => (
        <StatusLine key={materialId} refusal>
          {`O estoque de ${name} vai ficar em ${balance}.`}
        </StatusLine>
      ))}
    </>
  );
}

/**
 * Encerrar OS (Economia): por material, o previsto, o já baixado, a sobra (a reserva restante menos a perda digitada, que volta ao livre) e a perda,
 * vazia quando não há. Só a perda maior que zero vai ao servidor, que a baixa antes de devolver a reserva. No intermediário,
 * o custo total só vai quando quem vê custos o altera; sem ele, o servidor grava o que calcula ([costs]: a pessoa vê custos).
 * [hidden]: fechado pelo botão "Encerrar OS", com o digitado guardado.
 */
export function ClosureReview({
  order,
  defaults,
  costs,
  hidden,
  done,
}: Readonly<{ order: Order; defaults: ClosureRow[]; costs: boolean; hidden: boolean; done: () => void }>) {
  const api = useApi();
  const [rows, setRows] = useState(defaults);
  const [typed, setTyped] = useState<string | null>(null);
  const losses = closureLosses(rows);
  const totalCost = typed ? parseDecimal(typed) : null;
  const fields: EntryField[] = [{ name: "reason", label: "Motivo do encerramento", maxLength: textLimits.note }];
  function close(body: Record<string, string | number>) {
    const { [LOSSES]: frozen, ...rest } = body;
    const materials = JSON.parse(String(frozen)) as Consumption[];
    return closeOrder(api, order.id, materials.length ? { ...rest, materials } : rest);
  }
  return (
    <section className="closure-review no-print" aria-label="Encerramento da OS" hidden={hidden}>
      <h2>Encerramento da OS</h2>
      <p>Confira as unidades recebidas, a sobra e a perda de cada material antes de encerrar.</p>
      {rows.length > 0 && (
        <ReviewTable
          rows={rows}
          change={(id, loss) => setRows(rows.map((row) => (row.materialId === id ? { ...row, loss } : row)))}
        />
      )}
      {typeof losses === "string" && (
        <p role="alert" className="field-refusal">
          {losses}
        </p>
      )}
      {!hidden && rows.length > 0 && <NegativeNotice orderId={order.id} rows={rows} />}
      {order.output && <OutputCost orderId={order.id} losses={losses} typed={typed} type={setTyped} costs={costs} />}
      <EntryForm
        command={"production.close:" + order.id}
        label="Confirmar encerramento"
        fields={fields}
        capture={(values) =>
          typeof losses === "string"
            ? null
            : { ...values, ...(totalCost ? { totalCost } : {}), [LOSSES]: JSON.stringify(losses) }
        }
        submit={(_, body) => close(body)}
        done={done}
      />
    </section>
  );
}
