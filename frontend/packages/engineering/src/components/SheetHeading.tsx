import React from "react";
import type { components } from "@erp/shared/api/schema";
import { money } from "@erp/shared/format/money";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { itemCostPath } from "../api";

type Total = components["schemas"]["ItemCostReading"];

/**
 * O custo total da última versão publicada, só para quem abre Custos e vê os valores (o servidor manda nulo a quem não vê). A
 * falha da leitura aparece no bloco do custo, com "Tentar novamente".
 */
function TotalCost({ item, per }: Readonly<{ item: string; per: string }>) {
  const canOpen = useAllowed("costs.open", "costs.read");
  const cost = loaded(useRead<Total>(useApi(), canOpen ? itemCostPath(item) : null).value)?.cost;
  if (!cost) return null;
  return (
    <p>
      Custo total por {per}: <strong>{cost.total === null ? "Indeterminado" : money(cost.total)}</strong>
    </p>
  );
}

type Props = {
  name: string;
  version: number;
  /** O cadastro da ficha, para o custo; vazio numa versão antiga, que não tem custo calculado. */
  item?: string;
  per: string;
  /** Editar ou retomar a composição, à direita. */
  children?: React.ReactNode;
};

/** O alto da ficha publicada: de quem é, a versão, quanto custa e como mudar. */
export function SheetHeading({ name, version, item, per, children }: Readonly<Props>) {
  return (
    <header className="page-actions sheet-heading">
      <div>
        <h3 tabIndex={-1}>
          {name} · V{version}
        </h3>
        {item && <TotalCost item={item} per={per} />}
      </div>
      {children}
    </header>
  );
}
