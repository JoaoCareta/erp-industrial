import React, { useState } from "react";
import { orderNumber } from "@erp/production";
import { formatDateTime } from "@erp/shared/format/dates";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { pluralOf } from "@erp/shared/domain/plural";
import { isCalculated, priceInUseText } from "@erp/shared/domain/priceInUse";
import { money } from "@erp/shared/format/money";
import { PageNav, withCursor } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { stockPaths } from "../api";
import { originLabels as labelsOf, STOCK_READ_ERROR, type Balance, type StockMaterial } from "../domain/movements";
import { MaterialLedger } from "./MaterialLedger";
import { StockEntry } from "./StockEntry";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useStockCommand } from "./useStockCommand";
import { StatusLine } from "@erp/shared/ui/StatusLine";

/** O que cada OS devolveu da reserva ao livre: no encerramento ou ao receber peças do estoque, ainda aberta. */
function Releases({ balance }: Readonly<{ balance: Balance }>) {
  if (!balance.releases?.length) return null;
  return (
    <section>
      <h2>Reservas liberadas</h2>
      <p>
        Material que voltou ao livre: a sobra devolvida no encerramento e o que as peças do estoque poupam da reserva da
        OS.
      </p>
      <ul>
        {balance.releases.map((r) => (
          <li key={r.orderId}>
            {r.number == null ? "OS" : orderNumber(r.number)} · {display(r.quantity, balance.unitCode)}{" "}
            {pluralOf(Number(r.quantity), "liberada", "liberadas")}
          </li>
        ))}
      </ul>
    </section>
  );
}

/**
 * O preço em uso de Compras, só para leitura e só para quem vê os custos do Estoque. O subproduto com ficha publicada não
 * tem preço em Compras: o custo dele é calculado pela ficha.
 */
function PriceInUseLine({ balance }: Readonly<{ balance: Balance }>) {
  if (!balance.showsCosts) return null;
  if (isCalculated(balance.priceInUse))
    return (
      <p className="price-in-use">
        Custo calculado pela ficha publicada do subproduto; o custo por unidade aparece na ficha, na Engenharia.
      </p>
    );
  return (
    <p className="price-in-use">
      Preço em uso: {priceInUseText(balance.priceInUse, balance.unitCode)}. O preço muda em Compras.
    </p>
  );
}

/** O preço por unidade e o preço total do card: só com os custos e fora do subproduto de custo calculado; "—" sem preço. */
function summaryPrices(balance: Balance) {
  if (!balance.showsCosts || isCalculated(balance.priceInUse)) return null;
  const shown = (value?: string | null) => (value ? money(value) : "—");
  return { unitCode: balance.unitCode, unit: shown(balance.priceInUse?.unitPrice), total: shown(balance.stockValue) };
}

export function MaterialStock({ material }: Readonly<{ material: StockMaterial }>) {
  const api = useApi();
  const canWrite = useAllowed("stock.write.unit", "stock.write");
  const timeZone = useTimeZone();
  // Pilha de cursores do extrato: vazia na página mais recente.
  const [cursors, setCursors] = useState<string[]>([]);
  const after = cursors.at(-1);
  const stock = useRead<Balance>(api, withCursor(stockPaths.material(material.id), after));
  const balance = stock.value && stock.value !== "error" ? stock.value : null;
  // Um lançamento devolve a página mais recente: quem estava numa página antiga volta para ela.
  const current = { setValue: (b: Balance) => (after ? setCursors([]) : stock.setValue(b)), refresh: stock.refresh };
  const { open, pending, busy, notice, source, confirm, send, clear } = useStockCommand(
    material.id,
    material.unitId,
    balance,
    current,
  );
  if (!stock.value) return <StatusLine>Consultando saldo…</StatusLine>;
  if (!balance) return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const formatDate = (instant: string) => formatDateTime(instant, timeZone);
  const originLabels = labelsOf(balance.movements, formatDate);
  return (
    <div className="stock-detail">
      <StockSummary
        item={material}
        category={material.category}
        physical={display(balance.physical, balance.unitCode)}
        reserved={display(balance.reserved, balance.unitCode)}
        available={display(balance.available, balance.unitCode)}
        negative={balance.available.startsWith("-")}
        prices={summaryPrices(balance)}
      />
      <RelatedItems category={material.category} items={material.usedIn} />
      <PriceInUseLine balance={balance} />
      {notice && <StatusLine>{notice}</StatusLine>}
      {canWrite && (
        <section key={open?.requestId ?? source?.requestId ?? "entry"} aria-label="Lançamentos de estoque">
          <StockEntry
            pending={open}
            source={source}
            busy={busy}
            canReceive={material.canReceive}
            movementCount={balance.movementCount}
            unitCode={balance.unitCode}
            originLabels={originLabels}
            formatDate={formatDate}
            send={(operation) => void send(operation)}
            cancel={() => confirm(null)}
            refused={clear}
          />
        </section>
      )}
      <Releases balance={balance} />
      <MaterialLedger
        movements={balance.movements}
        unitCode={balance.unitCode}
        originLabels={originLabels}
        formatDate={formatDate}
        reverse={canWrite ? { disabled: !!pending, choose: confirm } : undefined}
      />
      <PageNav cursors={cursors} next={balance.next} go={setCursors} />
    </div>
  );
}
