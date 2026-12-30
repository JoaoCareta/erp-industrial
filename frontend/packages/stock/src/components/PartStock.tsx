import React, { useState, type ComponentProps } from "react";
import { PageNav, withCursor } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { formatDateTime } from "@erp/shared/format/dates";
import { displayInteger } from "@erp/shared/format/quantity";
import { useApi, usePermission, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Loading } from "@erp/shared/ui/Loading";
import { stockPaths, type PartDetail, type PartEntry } from "../api";
import { partCells, pieces } from "../domain/balances";
import { relationLabels } from "../domain/categories";
import { STOCK_READ_ERROR } from "../domain/movements";
import { canMovePart, canReverse, moveTitle } from "../domain/partMovements";
import { countedStages, offeredText, physicalAt, stockStageLabel } from "../domain/partStages";
import { PartMovementForm } from "./PartMovementForm";
import { ReversePart } from "./ReversePart";
import { StockAdjustment } from "./StockAdjustment";
import { StockSummary } from "./StockSummary";
import { useOpenedHeading } from "./useOpenedHeading";

/** Por que parte das livres não vai para as OS, o saldo de cada etapa e os produtos que usam a peça. */
function PartPlaces({ part }: Readonly<{ part: PartDetail }>) {
  const [title, emptyMessage] = relationLabels.part;
  const offered = offeredText(part.free, part.offered);
  return (
    <>
      {offered && <p>{offered}</p>}
      {part.stages.length > 0 && (
        <section>
          <h3>Paradas em cada etapa</h3>
          <DataTable
            label="Paradas em cada etapa"
            columns={["Etapa", ...partCells(part).map((cell) => cell.label)]}
            rows={part.stages.map((row) => ({
              id: row.stage,
              cells: [stockStageLabel(row.stage), ...partCells(row).map((cell) => cell.text)],
            }))}
          />
        </section>
      )}
      <section className="stock-relations" aria-labelledby="stock-part-uses">
        <h3 id="stock-part-uses">{title}</h3>
        {part.usedIn.length ? (
          <ul>
            {part.usedIn.map((use) => (
              <li key={use.productId}>
                {use.productName} ({use.perKit} por unidade)
              </li>
            ))}
          </ul>
        ) : (
          <p>{emptyMessage}</p>
        )}
      </section>
    </>
  );
}

/** O histórico em colunas; [reversal]: quem pode estornar recebe o Estornar do lançamento que o servidor diz que cabe. */
function PartHistory({
  items,
  reversal,
}: Readonly<{ items: PartEntry[]; reversal?: Omit<ComponentProps<typeof ReversePart>, "entry"> }>) {
  const timeZone = useTimeZone();
  const administrator = usePermission("admin.open");
  if (!items.length) return <p>Sem movimentos para esta peça.</p>;
  const undoes = (entry: PartEntry) => canReverse(entry, administrator);
  const acts = !!reversal && items.some(undoes);
  return (
    <DataTable
      label="Histórico da peça"
      columns={[
        "Data e hora",
        { label: "Movimento", text: true },
        "Quantidade",
        { label: "Motivo", text: true },
        { label: "Quem", text: true },
        ...(acts ? [{ label: "Ação", text: true } as const] : []),
      ]}
      rows={items.map((entry) => ({
        id: entry.id,
        cells: [
          entry.createdAt ? (
            <time key="when" dateTime={entry.createdAt}>
              {formatDateTime(entry.createdAt, timeZone)}
            </time>
          ) : (
            "—"
          ),
          moveTitle(entry) + (entry.stage ? " · " + stockStageLabel(entry.stage) : ""),
          // O ajuste sai com o sinal: a quantidade sozinha não diz se entrou ou saiu.
          displayInteger(entry.kind === "adjust" ? entry.physical : entry.quantity),
          entry.reason,
          entry.actorName ?? "—",
          ...(acts ? [undoes(entry) ? <ReversePart key="act" entry={entry} {...reversal} /> : null] : []),
        ],
      }))}
    />
  );
}

/** Saldo, onde a peça é usada e o histórico paginado; lança e estorna quem lança no estoque ou é administrador. */
export function PartStock({ partId, changed }: Readonly<{ partId: string; changed: () => void }>) {
  const canMove = canMovePart(usePlantSession().plant);
  const heading = useOpenedHeading();
  const [cursors, setCursors] = useState<string[]>([]);
  const [notice, setNotice] = useState({ text: "", refusal: false });
  const read = useRead<PartDetail>(useApi(), withCursor(stockPaths.part(partId), cursors.at(-1)));
  if (!read.value) return <Loading>Consultando saldo…</Loading>;
  if (read.value === "error") return <ReadError retry={read.reload} message={STOCK_READ_ERROR} />;
  const part = read.value;
  const done = () => {
    setCursors([]);
    read.refresh();
    changed();
  };
  const say = (text: string, refusal = false) => setNotice({ text, refusal });
  return (
    <div className="stock-detail">
      <StockSummary
        item={{ id: partId, code: part.code, name: part.name }}
        heading={heading}
        photo={false}
        balances={partCells(part)}
        origin={[
          { label: "Produzidas nas OS", text: pieces(part.produced) },
          { label: "Inventário e ajustes", text: pieces(part.adjusted) },
          { label: "Usadas na montagem", text: pieces(part.assembled) },
        ]}
      />
      <StockAdjustment
        path={stockPaths.part(partId)}
        unit="peças"
        physical={(stage) => physicalAt(part, stage)}
        stages={countedStages(part)}
        done={done}
      />
      <PartPlaces part={part} />
      {canMove && <PartMovementForm partId={partId} part={part} done={done} />}
      <section className="stock-history">
        <h2>Histórico</h2>
        <StatusLine refusal={notice.refusal}>{notice.text}</StatusLine>
        <PartHistory items={part.history.items} reversal={canMove ? { partId, done, say } : undefined} />
        <PageNav cursors={cursors} next={part.history.next} go={setCursors} />
      </section>
    </div>
  );
}
