import React from "react";
import { money } from "@erp/shared/format/money";
import { some } from "../domain/aligned";
import type { ConsumptionSummary } from "../domain/order";

/**
 * Economia, Excesso e Economia líquida no topo da OS; a líquida negativa aparece como "Excesso líquido", em vermelho. Sem
 * `orders.data.costs` o servidor manda o R$ nulo e o indicador some; some também sem diferença nenhuma, porque "R$ 0,00" não diz
 * nada. O clique abre a aba Consumo.
 */
export function ConsumptionBadge({ summary, open }: Readonly<{ summary: ConsumptionSummary; open: () => void }>) {
  const { saving, excess, net } = summary;
  if (saving === null || excess === null || net === null) return null;
  if (!some(saving) && !some(excess)) return null;
  const negative = net.startsWith("-");
  return (
    <button type="button" className="consumption-badge no-print" onClick={open}>
      <span>
        Economia <strong>{money(saving)}</strong>
      </span>{" "}
      <span>
        Excesso <strong>{money(excess)}</strong>
      </span>{" "}
      <span data-tone={negative ? "excess" : "saving"}>
        <span>{negative ? "Excesso líquido" : "Economia líquida"}</span> <strong>{money(net.replace(/^-/, ""))}</strong>
      </span>
    </button>
  );
}
