import React from "react";
import type { components } from "@erp/shared/api/schema";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useNavigate } from "@erp/shared/session/PlantSession";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { ReadError } from "@erp/shared/ui/ReadError";

type Period = components["schemas"]["ManagementPeriod"];
type Posting = Period["entries"][number];
const kinds = { shipment: "Expedição", adjustment: "Estorno comercial", release: "Liberação do lote" };

type Props = { metric: "sales" | "outsourcing"; query: string; refresh: number };

type PostingsProps = {
  value: Period | "error" | null;
  sales: boolean;
  open: (e: Posting) => void;
  reload: () => void;
};

/** Total e lançamentos do indicador, a consulta em andamento ou a falha com nova tentativa. */
function Postings({ value, sales, open, reload }: Readonly<PostingsProps>) {
  if (value === "error")
    return (
      <ReadError
        retry={reload}
        message={`Não foi possível carregar o ${sales ? "valor das vendas expedidas" : "valor liberado a terceiros"}.`}
      />
    );
  if (!value) return <p>Consultando valores…</p>;
  return (
    <details>
      <summary>
        Total líquido · <LiveValue>{money(value.total)}</LiveValue>
      </summary>
      <p>
        {sales
          ? "Expedições pela data de saída e estornos pela data de reconhecimento."
          : "Valor integral na data da entrega que completa o lote."}
      </p>
      {value.entries.length ? (
        <ul className="shift-postings">
          {value.entries.map((e) => (
            <li key={e.sourceId + e.dispatchId + e.kind + e.id}>
              <span>
                <time dateTime={e.date}>{formatDate(e.date)}</time> · {kinds[e.kind]} · {e.quantity} ×{" "}
                {money(e.unitPrice)} · <strong>{money(e.amount)}</strong>
              </span>
              <button onClick={() => open(e)}>{e.label}</button>
            </li>
          ))}
        </ul>
      ) : (
        <p>Sem lançamentos no período.</p>
      )}
    </details>
  );
}

/** Valor das vendas expedidas ou liberado a terceiros, com cada lançamento ligado à sua origem. */
export function ManagementIndicator({ metric, query, refresh }: Readonly<Props>) {
  const api = useApi();
  const navigate = useNavigate();
  const result = useRead<Period>(api, "dashboard/management/" + metric + "?" + query, refresh, true);
  const sales = metric === "sales";
  const title = sales ? "Valor das vendas expedidas" : "Valor liberado a terceiros";
  const open = (e: Posting) =>
    navigate(sales ? routes.sale(e.sourceId, e.dispatchId ?? undefined) : routes.outsourcingLot(e.sourceId));
  return (
    <section className="shift-block" aria-label={title}>
      <h3>{title}</h3>
      <Postings value={result.value} sales={sales} open={open} reload={result.reload} />
    </section>
  );
}
