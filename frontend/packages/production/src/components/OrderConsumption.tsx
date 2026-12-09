import React, { useState } from "react";
import { money } from "@erp/shared/format/money";
import { displayQuantity, integerFormat } from "@erp/shared/format/quantity";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { quantityDifference, type ConsumptionSummary, type MaterialUsage, type StepUsage } from "../domain/order";
import { ProductionError } from "./common";

type Usage = Pick<StepUsage, "planned" | "actual" | "amount" | "uncosted">;

/** O R$ da linha; sem custo gravado, "sem custo"; com só parte sem custo, o R$ do resto e o aviso. */
function amountText({ amount, uncosted }: Usage) {
  if (amount === null) return "sem custo";
  return money(amount) + (uncosted ? " (parte sem custo)" : "");
}

/** Previsto, real, diferença e, com custos, o R$ de uma linha. */
function Cells({ usage, unitCode, costs }: Readonly<{ usage: Usage; unitCode: string; costs: boolean }>) {
  return (
    <>
      <td data-label="Previsto">{displayQuantity(usage.planned, unitCode)}</td>
      <td data-label="Real">{displayQuantity(usage.actual, unitCode)}</td>
      <td data-label="Diferença">{displayQuantity(quantityDifference(usage.actual, usage.planned), unitCode)}</td>
      {costs && <td data-label="R$">{amountText(usage)}</td>}
    </>
  );
}

/** A linha do material; aberta, o detalhe por etapa e a perda do encerramento. */
function MaterialRows({ material, costs }: Readonly<{ material: MaterialUsage; costs: boolean }>) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <tr>
        <th scope="row" data-label="Material">
          <button type="button" aria-expanded={open} onClick={() => setOpen(!open)}>
            {material.name}
          </button>
        </th>
        <Cells usage={material} unitCode={material.unitCode} costs={costs} />
      </tr>
      {open &&
        material.steps.map((step) => (
          <tr key={step.stage + ":" + step.pieceIndex + ":" + step.stepIndex} className="consumption-step">
            <td data-label="Etapa">{step.stage}</td>
            <Cells usage={step} unitCode={material.unitCode} costs={costs} />
          </tr>
        ))}
    </>
  );
}

/** Aba Consumo: previsto, real e diferença de cada material; o R$ só para quem vê os custos (o servidor manda nulo). */
export function OrderConsumption({
  summary,
  retry,
}: Readonly<{ summary: ConsumptionSummary | "error" | null; retry: () => void }>) {
  if (summary === "error") return <ProductionError retry={retry} />;
  if (!summary) return <StatusLine>Consultando consumo…</StatusLine>;
  const costs = summary.net !== null;
  const parts = summary.stockParts;
  return (
    <section aria-label="Consumo" className="order-consumption">
      {parts && (
        <p className="consumption-stock-parts">
          {"Peças do estoque: " + integerFormat.format(parts.quantity)}
          {costs && " · " + (parts.amount === null ? "sem custo" : money(parts.amount))}
        </p>
      )}
      {summary.materials.length === 0 ? (
        <p>Nenhum apontamento de material nesta OS.</p>
      ) : (
        <div className="shift-table-scroll">
          <table className="shift-table" aria-label="Consumo da ordem">
            <thead>
              <tr>
                {["Material", "Previsto", "Real", "Diferença", ...(costs ? ["R$"] : [])].map((label) => (
                  <th scope="col" key={label}>
                    {label}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {summary.materials.map((material) => (
                <MaterialRows key={material.materialId} material={material} costs={costs} />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

export type OrderTab = "order" | "consumption";
const tabs: { id: OrderTab; label: string }[] = [
  { id: "order", label: "Ordem" },
  { id: "consumption", label: "Consumo" },
];
/** Prefixo dos painéis das abas da OS (`order-tab-panel-order`, `-consumption`), ligados pelo `aria-controls`. */
export const ORDER_PANEL = "order-tab-panel";
const keys: Record<string, OrderTab> = {
  ArrowLeft: "order",
  Home: "order",
  ArrowRight: "consumption",
  End: "consumption",
};

/** Abas Ordem e Consumo, com setas, Home e End (padrão ARIA de abas, como as do estoque). */
export function OrderTabs({ tab, choose }: Readonly<{ tab: OrderTab; choose: (next: OrderTab) => void }>) {
  function navigate(event: React.KeyboardEvent<HTMLButtonElement>) {
    const next = keys[event.key] as OrderTab | undefined;
    if (next === undefined) return;
    event.preventDefault();
    choose(next);
    document.getElementById("order-tab-" + next)?.focus();
  }
  return (
    <div className="order-tabs no-print" role="tablist" aria-label="Seções da OS">
      {tabs.map(({ id, label }) => (
        <button
          type="button"
          role="tab"
          id={"order-tab-" + id}
          key={id}
          aria-selected={id === tab}
          aria-controls={ORDER_PANEL + "-" + id}
          tabIndex={id === tab ? 0 : -1}
          onClick={() => choose(id)}
          onKeyDown={navigate}
        >
          {label}
        </button>
      ))}
    </div>
  );
}
