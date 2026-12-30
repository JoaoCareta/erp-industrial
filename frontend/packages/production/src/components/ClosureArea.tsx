import React from "react";
import { useLatest } from "@erp/shared/reads/useLatest";
import { usePermission } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import type { Execution } from "../domain/execution";
import type { ConsumptionSummary, Order } from "../domain/order";
import { ClosureReview, closureRows } from "./ClosureReview";
import { ProductionError } from "./common";
import { useCostsShown } from "./OrderReceipts";

type Summary = ConsumptionSummary | "error" | null;

/**
 * O encerramento da OS: quem encerra ([closes]) só o abre com as leituras de agora boas ([current]). O formulário aberto fica
 * montado sobre a última leitura boa ([rows]): a releitura que falha só o esconde, com o que foi digitado.
 */
export function useClosure(order: Order, summary: Summary, progress: Execution | "error" | null) {
  const closes = usePermission("production.close") && !order.partial && order.status === "released";
  const last = closureRows(useLatest(summary), useLatest(progress));
  const current = closureRows(summary, progress) !== null;
  return { closes, current, canClose: closes && current, rows: closes ? last : null };
}

/** Quem encerra lê por que o botão não apareceu: a conferência depende do consumo. */
export function ClosureUnread({ summary, retry }: Readonly<{ summary: Summary; retry: () => void }>) {
  return summary === "error" && <ProductionError retry={retry} part="o consumo da OS para o encerramento" />;
}

/** O encerramento, aberto pelo botão do alto ([closing]). */
export function ClosureArea({
  order,
  closure: { rows, current },
  closing,
  done,
}: Readonly<{ order: Order; closure: ReturnType<typeof useClosure>; closing: boolean; done: () => void }>) {
  const costs = useCostsShown(order);
  return (
    <EntryArea open={rows !== null}>
      {rows && (
        <ClosureReview
          key={rows.map((row) => row.materialId + row.leftover).join()}
          order={order}
          defaults={rows}
          costs={costs}
          hidden={!closing || !current}
          done={done}
        />
      )}
    </EntryArea>
  );
}
