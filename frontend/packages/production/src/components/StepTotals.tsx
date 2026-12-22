import React from "react";
import { displayInteger } from "@erp/shared/format/quantity";
import { stageLabel } from "@erp/shared/navigation/routes";
import { coveredByStock, overReported, overReportedNote } from "../domain/excess";
import type { Execution, PieceProgress, StepProgress } from "../domain/execution";
import { StepParametersView } from "./StepParametersView";

/**
 * O custo, o preço e as comissões da OS que a concessão libera: valores da OS, num bloco à parte, e não parâmetros da etapa
 * (dia na fábrica, A2-21).
 */
function OrderValues({ fields = [] }: Readonly<{ fields?: NonNullable<StepProgress["fields"]> }>) {
  if (!fields.length) return null;
  return (
    <section className="order-values" aria-label="Valores da OS">
      <span className="order-label">Valores da OS</span>
      <dl className="work-totals">
        {fields.map((field) => (
          <Total key={field.label} label={field.label} value={field.value} />
        ))}
      </dl>
    </section>
  );
}

type Props = {
  work: Execution;
  piece: PieceProgress;
  step: StepProgress;
  /** Aberta pelo cartão de Concluído: a etapa é a última da peça. */
  finished: boolean;
  perKit: number;
  /** O cartão anda em unidades do produto (o roteiro do produto), não em peças. */
  product: boolean;
};

const Total = ({ label, value }: Readonly<{ label: string; value: string }>) => (
  <div>
    <dt>{label}</dt>
    <dd>{value}</dd>
  </div>
);

/** De onde sai o que há para fazer quando o estoque cobre parte do lote: o pedido menos o que já tem (pedido do cliente, 22/12). */
function StockDeduction({ piece, step }: Readonly<{ piece: PieceProgress; step: StepProgress }>) {
  const stock = coveredByStock(step);
  if (!stock) return null;
  return (
    <>
      <Total label="Pedido da OS" value={displayInteger(piece.total)} />
      <Total label="Já tem no estoque" value={"− " + displayInteger(stock)} />
    </>
  );
}

/** O nome da etapa, o saldo dela, os parâmetros da ficha e os valores da OS. */
export function StepTotals({ work, piece, step, finished, perKit, product }: Readonly<Props>) {
  const excess = step.excess ?? "0";
  return (
    <>
      {finished && <span className="order-label">Última etapa</span>}
      <h2>{stageLabel(step.name, product)}</h2>
      <dl className="work-totals">
        <StockDeduction piece={piece} step={step} />
        <div>
          <dt>Para fazer nesta etapa</dt>
          <dd className={overReported(step) ? "is-short" : undefined}>
            {displayInteger(step.available)}
            {overReported(step) && <small>{overReportedNote}</small>}
          </dd>
        </div>
        {excess !== "0" && <Total label="Excedente nesta etapa" value={displayInteger(excess)} />}
        <StepParametersView
          parameters={step.parameters ?? []}
          materials={work.materials}
          planned={step.planned}
          cardQuantity={Number(finished ? step.completed : step.available)}
          perKit={perKit}
          product={product}
        />
        <Total label="Apontadas nesta etapa" value={displayInteger(step.completed)} />
      </dl>
      <OrderValues fields={step.fields} />
    </>
  );
}
