import React from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { kits } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import type { Sale } from "../api";
import { saleStatus } from "../domain/shipping";
import { SaleOperations } from "./SaleOperations";

type Props = {
  read: ReturnType<typeof useRead<Sale>>;
  names: Map<string, string>;
  /** Cresce a cada clique: a venda já aberta, clicada de novo, volta à vista. */
  opened: number;
  /** A expedição apontada pelo Painel, só na venda que ele abriu. */
  dispatchOf: (saleId: string) => string | undefined;
  refresh: () => void;
};

/** A venda aberta: ela fica depois do histórico, por isso a tela vai até o título dela, que recebe o foco. */
export function SaleDetail({ read, names, opened, dispatchOf, refresh }: Readonly<Props>) {
  const sale = read.value;
  if (!sale) return null;
  if (sale === "error")
    return <ReadError message="Não foi possível carregar a venda." refusal={read.refusal} retry={read.reload} />;
  return (
    <section className="sale-detail" aria-label="Venda selecionada">
      <h2 key={sale.id + ":" + opened} ref={goTo} tabIndex={-1}>
        {names.get(sale.productId)} · {saleStatus(sale)}
      </h2>
      <p>
        {sale.channel} · {formatDate(sale.date)} · {kits(sale.quantity)}
        {sale.total != null && " · " + money(sale.total)}
      </p>
      {sale.actorName && <p>Registrada por {sale.actorName}</p>}
      {sale.referencePrice != null && sale.unitPrice != null && (
        <p>
          Preço de referência por unidade {money(sale.referencePrice)} · Preço final por unidade {money(sale.unitPrice)}
        </p>
      )}
      {sale.status === "legacy" ? (
        <p>Saída física registrada no histórico. A data de expedição não foi informada.</p>
      ) : (
        <SaleOperations key={sale.id} sale={sale} dispatchId={dispatchOf(sale.id)} refresh={refresh} />
      )}
    </section>
  );
}
