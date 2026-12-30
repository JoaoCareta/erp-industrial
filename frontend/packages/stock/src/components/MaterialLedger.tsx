import React from "react";
import { orderNumber } from "@erp/shared/format/order";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useAllowed, useNavigate, usePermission } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { canReverse, movementTitles, purchaseLabel, type Movement } from "../domain/movements";

type Props = {
  movements: Movement[];
  unitCode: string;
  originLabels: Map<string, string>;
  formatDate: (instant: string) => string;
  /** Ausente quando a pessoa não pode lançar; desabilitado com lançamento pendente. */
  reverse?: { disabled: boolean; choose: (movement: Movement) => void };
};

/**
 * Extrato de movimentos com a origem de cada estorno, a OS pelo número na baixa, na devolução e na produção interna e quem
 * lançou, para quem vê os nomes.
 */
export function MaterialLedger({ movements, unitCode, originLabels, formatDate, reverse }: Readonly<Props>) {
  const navigate = useNavigate();
  const opensPurchases = useAllowed("purchases.unit", "purchases.read");
  const administrator = usePermission("admin.open");
  if (!movements.length) return <p>Sem movimentos para este material.</p>;
  const action = (m: Movement) => {
    if (reverse && canReverse(m, administrator))
      return (
        <button type="button" className="danger" disabled={reverse.disabled} onClick={() => reverse.choose(m)}>
          Estornar
        </button>
      );
    // A entrada da compra se estorna em Compras: no lugar do Estornar, o caminho até a compra.
    const { purchase } = m;
    if (!reverse || !purchase || !opensPurchases) return null;
    return (
      <button type="button" className="plain" onClick={() => navigate(routes.purchase(purchase.id))}>
        Abrir compra
      </button>
    );
  };
  // Sem nenhuma ação na página, a coluna não aparece.
  const acts = movements.some((m) => action(m) !== null);
  return (
    <section className="stock-history">
      <h2>Extrato de movimentos</h2>
      <DataTable
        label="Extrato de movimentos"
        columns={[
          "Data e hora",
          { label: "Movimento", text: true },
          "Quantidade",
          ...(acts ? [{ label: "Ação", text: true } as const] : []),
        ]}
        rows={movements.map((m) => ({
          id: m.requestId,
          cells: [
            <time key="when" id={"movement-" + m.requestId} dateTime={m.occurredAt}>
              {formatDate(m.occurredAt)}
            </time>,
            <span key="what">
              {m.purchase ? purchaseLabel(m.purchase) : movementTitles[m.kind]}
              {m.orderNumber != null && <> · {orderNumber(m.orderNumber)}</>}
              {m.actorName && <> · {m.actorName}</>}
              {m.sourceId && (
                <small>
                  <a href={"#movement-" + m.sourceId}>Origem: {originLabels.get(m.sourceId)}</a>
                </small>
              )}
            </span>,
            display(m.quantity, unitCode),
            ...(acts ? [action(m)] : []),
          ],
        }))}
      />
    </section>
  );
}
