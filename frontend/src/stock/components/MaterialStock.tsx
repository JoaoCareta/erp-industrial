import React, { useState } from "react";
import { formatDateTime } from "../../shared/format/dates";
import { displayQuantity as display } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useAllowed, useApi, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { stockPaths } from "../api";
import { relatedItems } from "../domain/categories";
import { originLabels as labelsOf, STOCK_READ_ERROR, type Balance, type StockMaterial } from "../domain/movements";
import { MaterialLedger } from "./MaterialLedger";
import { StockEntry } from "./StockEntry";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useStockCommand } from "./useStockCommand";

function Releases({ balance }: { balance: Balance }) {
  if (!balance.releases?.length) return null;
  return (
    <section>
      <h2>Reservas liberadas por encerramento</h2>
      <ul>
        {balance.releases.map((r) => (
          <li key={r.orderId}>
            OS {r.orderId} · {display(r.quantity, balance.unitCode)} liberadas
          </li>
        ))}
      </ul>
    </section>
  );
}

export function MaterialStock({ material }: { material: StockMaterial }) {
  const api = useApi();
  const canWrite = useAllowed("stock.write.unit", "stock.write");
  const timeZone = useTimeZone();
  // Pilha de cursores do extrato: vazia na página mais recente.
  const [cursors, setCursors] = useState<string[]>([]);
  const after = cursors.at(-1);
  const stock = useRead<Balance>(
    api,
    stockPaths.material(material.id) + (after ? "?after=" + encodeURIComponent(after) : ""),
  );
  const balance = stock.value && stock.value !== "error" ? stock.value : null;
  // Um lançamento devolve a página mais recente: quem estava numa página antiga volta para ela.
  const current = { setValue: (b: Balance) => (after ? setCursors([]) : stock.setValue(b)), refresh: stock.refresh };
  const { open, pending, busy, notice, source, confirm, send } = useStockCommand(
    material.id,
    material.unitId,
    balance,
    current,
  );
  if (!stock.value) return <p role="status">Consultando saldo…</p>;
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
      />
      <RelatedItems category={material.category} items={relatedItems(material)} />
      {notice && <p role="status">{notice}</p>}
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
      <div className="page-nav">
        {cursors.length > 0 && (
          <button type="button" onClick={() => setCursors(cursors.slice(0, -1))}>
            Mais recentes
          </button>
        )}
        {balance.next !== null && (
          <button type="button" onClick={() => setCursors([...cursors, balance.next as string])}>
            Mais antigos
          </button>
        )}
      </div>
    </div>
  );
}
