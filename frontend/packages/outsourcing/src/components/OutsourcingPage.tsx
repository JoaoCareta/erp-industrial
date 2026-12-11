import React, { useRef, useState } from "react";
import { orderNumber } from "@erp/production";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { dispatchLot, outsourcingPaths } from "../api";
import {
  serviceOf,
  serviceOptions,
  unregisteredPieces,
  type LotSummary,
  type Shipment,
  type SourceOrder,
} from "../domain/lots";
import { LotDetail, LotQuantities } from "./LotDetail";
import "../lots.css";
import { StatusLine } from "@erp/shared/ui/StatusLine";

/** Totais de todos os lotes, somados pelo servidor: a lista ao lado mostra só uma página. */
function Overview({ summary }: Readonly<{ summary: LotSummary[] }>) {
  return (
    <div className="lot-overview">
      <h2>Serviços de terceiros</h2>
      {(["kit", "piece"] as const).map((unit) => {
        const group = summary.find((s) => s.contractUnit === unit);
        if (!group) return null;
        return (
          <dl className="lot-numbers" key={unit}>
            <div>
              <dt>Lotes por {unit === "kit" ? "kit" : "peça"}</dt>
              <dd>{group.lots}</dd>
            </div>
            <LotQuantities unit={unit} {...group} />
          </dl>
        );
      })}
      {summary.length === 0 && <p>Nenhuma remessa registrada.</p>}
    </div>
  );
}

/** Resumo, página de lotes com busca no servidor e o lote aberto, mesmo fora da página (link de outra tela). */
function useLots(lotId: string | undefined) {
  const api = useApi();
  const summary = useRead<LotSummary[]>(api, outsourcingPaths.summary);
  const [query, setQuery] = useState("");
  const shipments = usePagedRead<Shipment>(api, outsourcingPaths.shipments(useDebounced(query.trim())));
  const [selected, setSelected] = useState(lotId);
  const rows = Array.isArray(shipments.items) ? shipments.items : [];
  const outside = selected !== undefined && !rows.some((s) => s.id === selected);
  const single = useRead<Shipment>(api, outside && selected ? outsourcingPaths.shipment(selected) : null);
  const opened = single.value && single.value !== "error" ? single.value : undefined;
  return {
    summary,
    shipments,
    rows,
    /** A busca rodou e não achou lote; a recusada não diz que nenhum foi encontrado. */
    empty: rows.length === 0 && shipments.refusal === null,
    query,
    search: setQuery,
    select: setSelected,
    lot: (outside ? opened : undefined) ?? rows.find((s) => s.id === selected) ?? rows[0],
    refresh: () => {
      summary.refresh();
      shipments.refresh();
      single.refresh();
    },
  };
}

/** Aviso das peças que ficam fora da remessa por não estarem ligadas ao cadastro. */
function Unregistered({ orders }: Readonly<{ orders: SourceOrder[] }>) {
  const pieces = unregisteredPieces(orders, orderNumber);
  if (pieces.length === 0) return null;
  return <p>Peças da OS sem vínculo com o cadastro não vão a terceiros: {pieces.join(", ")}.</p>;
}

/**
 * A página de lotes: o lote aberto fica marcado. A busca sem resultado diz que nenhum lote foi encontrado mesmo com um lote
 * aberto fora da página (Dia na fábrica, A1-42); a recusada ([empty] falso) mostra só o motivo, junto do campo.
 */
function LotNav({
  rows,
  opened,
  open,
  empty,
  children,
}: Readonly<{
  rows: Shipment[];
  opened?: string;
  open: (id: string) => void;
  empty: boolean;
  children: React.ReactNode;
}>) {
  return (
    <nav aria-label="Lotes de terceiros">
      {rows.map((s) => (
        <button type="button" key={s.id} aria-pressed={opened === s.id} onClick={() => open(s.id)}>
          <strong>Lote {s.lotNumber}</strong>
          <span>
            {s.piece} · {s.partner}
          </span>
        </button>
      ))}
      {empty && <p>Nenhum lote encontrado.</p>}
      {children}
    </nav>
  );
}

/** Lotes enviados a terceiros, com remessa, retorno, perda e complemento idempotentes. */
export function OutsourcingPage({ lotId }: Readonly<{ lotId?: string }>) {
  const api = useApi();
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
  const orders = useRead<SourceOrder[]>(api, canWrite ? outsourcingPaths.orders : null);
  const sourceOrders = Array.isArray(orders.value) ? orders.value : [];
  const { summary, shipments, rows, empty, query, search, select, lot, refresh } = useLots(lotId);
  const [confirmation, setConfirmation] = useState("");
  const heading = useRef<HTMLHeadingElement>(null);
  /**
   * Depois de um registro, o foco volta ao detalhe, que segue na tela enquanto a lista é relida. Cada tentativa começa com
   * `confirmed("")`: a confirmação anterior some, e só fica a mensagem da última ação.
   */
  const confirmed = (message: string) => {
    setConfirmation(message);
    if (message) heading.current?.focus();
  };
  if (orders.value === "error" || shipments.items === "error" || summary.value === "error")
    return (
      <ReadError
        retry={() => {
          orders.reload();
          shipments.reload();
          summary.reload();
        }}
      />
    );
  if (!shipments.items || !summary.value) return <p>Consultando remessas…</p>;
  return (
    <>
      <Overview summary={summary.value} />
      <section className="lot-section">
        <h2 ref={heading} tabIndex={-1}>
          Detalhe do lote
        </h2>
        {confirmation && <StatusLine>{confirmation}</StatusLine>}
        <label>
          Pesquisar OS, peça ou terceiro <input value={query} onChange={(e) => search(e.target.value)} />
        </label>
        <div className="lot-layout">
          <LotNav
            rows={rows}
            opened={lot?.id}
            open={(id) => {
              select(id);
              setConfirmation("");
            }}
            empty={empty}
          >
            {shipments.nav}
          </LotNav>
          {lot && <LotDetail key={lot.id} lot={lot} refresh={refresh} confirmed={confirmed} />}
        </div>
      </section>
      {canWrite && (
        <details>
          <summary>Nova remessa</summary>
          <Unregistered orders={sourceOrders} />
          <EntryForm
            command="outsourcing.dispatch"
            label="Registrar remessa"
            fields={[
              { name: "piece", label: "OS e serviço", options: serviceOptions(sourceOrders, orderNumber) },
              { name: "partner", label: "Terceiro", maxLength: 160 },
              { name: "date", label: "Data de envio", kind: "date" },
              { name: "quantity", label: "Quantidade enviada", kind: "integer", min: "1" },
              { name: "unitPrice", label: "Valor unitário do serviço", kind: "money" },
            ]}
            submit={async (id, { piece, ...v }) => {
              confirmed("");
              await dispatchLot(api, id, { ...v, ...serviceOf(String(piece)) });
              select(id);
              search("");
              confirmed("Remessa registrada.");
            }}
            done={refresh}
          />
        </details>
      )}
    </>
  );
}
