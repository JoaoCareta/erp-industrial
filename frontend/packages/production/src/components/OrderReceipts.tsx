import React from "react";
import { useAllowed, usePermission } from "@erp/shared/session/PlantSession";
import type { Order } from "../domain/order";
import { FinishedKitReceipt } from "./FinishedKitReceipt";
import { IntermediateReceipt } from "./IntermediateReceipt";
import { KitRecount } from "./KitRecount";

/** As revisões que releem as linhas da OS e as conferências de produtos acabados depois de uma conferência ou recontagem. */
export type Revisions = { lines: number; refreshLines: () => void; refreshReceipts: () => void; receipts: number };

/** A pessoa vê o custeio do intermediário: a decisão do servidor ou, sem ela, a concessão de custos da unidade. */
export function useCostsShown(order: Order) {
  const costsGranted = useAllowed("orders.data.costs", "costs.read");
  return order.canSeeInternalCosts ?? costsGranted;
}

/** Recontagem e conferência de produtos acabados, ou conferência do intermediário produzido. */
export function Receipts({ order, revisions: r }: Readonly<{ order: Order; revisions: Revisions }>) {
  const canReceive = usePermission("production.receive") && order.status === "released";
  const canCorrect = useAllowed("orders.correct.unit", "production.correct");
  if (order.status === "draft") return null;
  if (order.output)
    return (
      <IntermediateReceipt
        orderId={order.id}
        output={order.output}
        canReceive={canReceive}
        refresh={r.refreshLines}
        revision={r.receipts}
      />
    );
  return (
    <>
      {canCorrect && <KitRecount key={"recount-" + r.lines} orderId={order.id} refresh={r.refreshReceipts} />}
      <FinishedKitReceipt
        key={"receipts-" + r.receipts}
        orderId={order.id}
        closed={order.status === "closed"}
        bundle={!!order.bundleLines?.length}
        canReceive={canReceive}
        onReceived={r.refreshLines}
      />
    </>
  );
}
