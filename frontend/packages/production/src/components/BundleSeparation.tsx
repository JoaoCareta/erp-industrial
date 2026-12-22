import React from "react";
import type { components } from "@erp/shared/api/schema";
import { integerFormat, kits } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi, useNavigate } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import type { Order } from "../domain/order";
import { ProductionError } from "./common";

type AssemblyOrder = components["schemas"]["AssemblyOrder"];

/** As unidades que as separações da OS levaram: a ativa inteira; da cancelada, só o que já tinha saído dela. */
const separatedUnits = ({ separations }: AssemblyOrder) =>
  separations.reduce((sum, s) => sum + (s.cancelled ? s.consumed : s.quantity), 0);

/**
 * Na OS liberada do kit de produtos (ADR 0028), quantas unidades já têm os produtos separados e, enquanto falta separar, o
 * caminho para o Planejamento, onde a separação se faz. Só para quem abre o Planejamento, de quem é a leitura.
 */
export function BundleSeparation({ order }: Readonly<{ order: Order }>) {
  const navigate = useNavigate();
  const canPlan = useAllowed("planning.unit", "planning.read");
  const shown = canPlan && !!order.bundleLines?.length && order.status === "released";
  const read = useRead<AssemblyOrder[]>(
    useApi(),
    shown ? productionPaths.separations(order.productId, order.version) : null,
  );
  if (read.value === "error") return <ProductionError retry={read.reload} part="a separação dos produtos" />;
  const separation = read.value?.find((o) => o.orderId === order.id);
  if (!separation) return null;
  return (
    <div className="row bundle-separation">
      <p>{`Produtos separados: ${integerFormat.format(separatedUnits(separation))} de ${kits(order.quantity)}.`}</p>
      {separation.remaining > 0 && (
        <button type="button" onClick={() => navigate(routes.planningSheet(order.productId, order.version))}>
          Separar no Planejamento
        </button>
      )}
    </div>
  );
}
