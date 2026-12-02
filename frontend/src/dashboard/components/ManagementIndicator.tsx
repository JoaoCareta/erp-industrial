import React from "react";
import { money } from "../../shared/format/money";
import { routes } from "../../shared/navigation/routes";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useNavigate } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";

type Posting = {
  id: string;
  sourceId: string;
  dispatchId: string | null;
  kind: "shipment" | "adjustment" | "release";
  date: string;
  label: string;
  quantity: number;
  unitPrice: string;
  amount: string;
};
const kinds = { shipment: "Expedição", adjustment: "Estorno comercial", release: "Liberação do lote" };

type Props = { metric: "sales" | "outsourcing"; query: string; refresh: number };

/** Valor das vendas expedidas ou liberado a terceiros, com cada lançamento ligado à sua origem. */
export function ManagementIndicator({ metric, query, refresh }: Props) {
  const api = useApi();
  const navigate = useNavigate();
  const result = useRead<{ total: string; entries: Posting[] }>(
    api,
    "dashboard/management/" + metric + "?" + query,
    refresh,
  );
  const sales = metric === "sales";
  const title = sales ? "Valor das vendas expedidas" : "Valor liberado a terceiros";
  const open = (e: Posting) =>
    navigate(sales ? routes.sale(e.sourceId, e.dispatchId ?? undefined) : routes.outsourcingLot(e.sourceId));
  return (
    <section className="shift-block" aria-label={title}>
      <h3>{title}</h3>
      {result.value === "error" ? (
        <ReadError retry={result.reload} message="Falha ao atualizar os lançamentos deste indicador." />
      ) : !result.value ? (
        <p>Consultando valores…</p>
      ) : (
        <details>
          <summary>Total líquido · {money(result.value.total)}</summary>
          <p>
            {sales
              ? "Expedições pela data de saída e estornos pela data de reconhecimento."
              : "Valor integral na data da entrega que completa o lote."}
          </p>
          {result.value.entries.length ? (
            <ul>
              {result.value.entries.map((e) => (
                <li key={e.sourceId + e.dispatchId + e.kind + e.id}>
                  <time dateTime={e.date}>{e.date}</time> · {kinds[e.kind]} · {e.quantity} × {money(e.unitPrice)} ·{" "}
                  <strong>{money(e.amount)}</strong>
                  <button onClick={() => open(e)}>{e.label}</button>
                </li>
              ))}
            </ul>
          ) : (
            <p>Sem lançamentos no período.</p>
          )}
        </details>
      )}
    </section>
  );
}
