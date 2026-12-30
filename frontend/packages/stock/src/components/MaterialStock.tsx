import React, { useState } from "react";
import { orderNumber } from "@erp/production";
import { formatDateTime } from "@erp/shared/format/dates";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { isCalculated, priceInUseText } from "@erp/shared/domain/priceInUse";
import { money } from "@erp/shared/format/money";
import { byName, PageNav, withCursor } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi, usePermission, useTimeZone } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { stockPaths } from "../api";
import { balanceCells, type BalanceCell } from "../domain/balances";
import { originLabels as labelsOf, STOCK_READ_ERROR, type Balance, type StockMaterial } from "../domain/movements";
import { MaterialLedger } from "./MaterialLedger";
import { StockAdjustment } from "./StockAdjustment";
import { StockEntry } from "./StockEntry";
import { RelatedItems, StockSummary } from "./StockSummary";
import { useOpenedHeading } from "./useOpenedHeading";
import { useStockCommand } from "./useStockCommand";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Loading } from "@erp/shared/ui/Loading";

/** O que cada OS devolveu da reserva ao livre: no encerramento ou ao receber peças do estoque, ainda aberta. */
function Releases({ balance, nav }: Readonly<{ balance: Balance; nav: React.ReactNode }>) {
  if (!balance.releases?.length) return null;
  return (
    <section>
      <h2>Reservas liberadas</h2>
      <p>
        Material que voltou ao livre: a sobra devolvida no encerramento e o que as peças do estoque poupam da reserva da
        OS.
      </p>
      <DataTable
        label="Reservas liberadas"
        columns={["OS", "Quantidade liberada"]}
        rows={balance.releases.map((r) => ({
          id: r.orderId,
          cells: [r.number == null ? "OS" : orderNumber(r.number), display(r.quantity, balance.unitCode)],
        }))}
      />
      {nav}
    </section>
  );
}

/**
 * O preço em uso de Compras, só para leitura e só para quem vê os custos do Estoque. O produto intermediário com ficha publicada não
 * tem preço em Compras: o custo dele é calculado pela ficha.
 */
function PriceInUseLine({ balance }: Readonly<{ balance: Balance }>) {
  if (!balance.showsCosts) return null;
  if (isCalculated(balance.priceInUse))
    return (
      <p className="price-in-use">
        Custo calculado pela ficha publicada do produto intermediário; o custo por unidade aparece na ficha, na
        Engenharia.
      </p>
    );
  return (
    <p className="price-in-use">
      Preço em uso: {priceInUseText(balance.priceInUse, balance.unitCode)}. O preço muda em Compras.
    </p>
  );
}

/** Os saldos do cartão; o preço por unidade e o valor do físico, só com os custos e fora do produto intermediário de custo calculado. */
function summaryCells(balance: Balance): BalanceCell[] {
  // Aqui o extrato já conta a história: o saldo zero aparece como zero, mesmo sem inventário inicial.
  const cells = balanceCells({ ...balance, opened: true }, (amount) => display(amount, balance.unitCode));
  if (!balance.showsCosts || isCalculated(balance.priceInUse)) return cells;
  const shown = (label: string, value?: string | null) => ({
    label,
    text: value ? money(value) : "—",
    short: value?.startsWith("-"),
  });
  return [
    ...cells,
    shown("Preço por " + balance.unitCode, balance.priceInUse?.unitPrice),
    shown("Valor em estoque", balance.stockValue),
  ];
}

type Props = { material: StockMaterial; changed: () => void };

export function MaterialStock({ material, changed }: Readonly<Props>) {
  const api = useApi();
  const canWrite = useAllowed("stock.write.unit", "stock.write");
  const administrator = usePermission("admin.open");
  const timeZone = useTimeZone();
  const heading = useOpenedHeading();
  // Pilhas de cursores do extrato e das reservas liberadas: vazias na primeira página de cada um.
  const [cursors, setCursors] = useState<string[]>([]);
  const [released, setReleased] = useState<string[]>([]);
  const ledgerPath = withCursor(stockPaths.material(material.id), cursors.at(-1));
  const stock = useRead<Balance>(api, withCursor(ledgerPath, released.at(-1), "releasesAfter"));
  const balance = stock.value && stock.value !== "error" ? stock.value : null;
  // Um lançamento devolve a primeira página de cada lista: quem estava em outra volta para ela.
  const current = {
    setValue: (b: Balance) => {
      changed();
      if (cursors.length + released.length === 0) stock.setValue(b);
      setCursors([]);
      setReleased([]);
    },
    refresh: () => {
      changed();
      stock.refresh();
    },
  };
  const { open, pending, busy, notice, source, confirm, send, clear } = useStockCommand(
    material.id,
    material.unitId,
    balance,
    current,
  );
  if (!stock.value) return <Loading>Consultando saldo…</Loading>;
  if (!balance) return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const formatDate = (instant: string) => formatDateTime(instant, timeZone);
  const originLabels = labelsOf(balance.movements, formatDate);
  return (
    <div className="stock-detail">
      <StockSummary item={material} heading={heading} balances={summaryCells(balance)} />
      <StockAdjustment
        path={stockPaths.material(material.id)}
        unit={balance.unitCode}
        physical={() => balance.physical}
        unitId={material.unitId}
        done={() => {
          setCursors([]);
          setReleased([]);
          current.refresh();
        }}
      />
      <RelatedItems category={material.category} items={material.usedIn} />
      <PriceInUseLine balance={balance} />
      <StatusLine>{notice}</StatusLine>
      {canWrite && (
        <section key={open?.requestId ?? "entry"} aria-label="Lançamentos de estoque">
          <StockEntry
            pending={open}
            busy={busy}
            canReceive={material.canReceive}
            opened={balance.opened}
            canOpen={administrator}
            unitCode={balance.unitCode}
            originLabels={originLabels}
            send={(operation) => void send(operation)}
            refused={clear}
          />
        </section>
      )}
      <Releases
        balance={balance}
        nav={<PageNav cursors={released} next={balance.releasesNext ?? null} go={setReleased} labels={byName} />}
      />
      <MaterialLedger
        movements={balance.movements}
        unitCode={balance.unitCode}
        originLabels={originLabels}
        formatDate={formatDate}
        reverse={canWrite ? { disabled: !!pending, choose: confirm } : undefined}
      />
      <PageNav cursors={cursors} next={balance.next} go={setCursors} />
      {source && (
        <ConfirmDialog
          danger
          title={"Estornar " + display(source.quantity, balance.unitCode) + "?"}
          confirm="Confirmar estorno"
          cancel="Manter lançamento"
          onConfirm={() => void send({ kind: "reversal", sourceId: source.requestId })}
          close={() => confirm(null)}
        >
          {originLabels.get(source.requestId)}. Esta quantidade sai do saldo físico e do disponível.
        </ConfirmDialog>
      )}
    </div>
  );
}
