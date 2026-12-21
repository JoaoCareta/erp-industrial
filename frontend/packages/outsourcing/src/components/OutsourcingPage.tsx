import React, { useRef, useState } from "react";
import { todayIn } from "@erp/shared/format/dates";
import { displayInteger } from "@erp/shared/format/quantity";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { outsourcingPaths } from "../api";
import type { LotSummary, Shipment, SourceOrder } from "../domain/lots";
import { openingFilter } from "../domain/statement";
import { goTo } from "@erp/shared/ui/goTo";
import { LotDetail, LotQuantities } from "./LotDetail";
import { NewDispatch } from "./NewDispatch";
import { PartnerStatement } from "./PartnerStatement";
import "../lots.css";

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
              <dt>Lotes por {unit === "kit" ? "produto" : "peça"}</dt>
              <dd>{displayInteger(group.lots)}</dd>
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
  const partners = useRead<string[]>(api, outsourcingPaths.partners);
  const zone = useTimeZone();
  const [filter, setFilter] = useState(() => openingFilter(todayIn(zone)));
  const [revision, setRevision] = useState(0);
  const [query, setQuery] = useState("");
  const shipments = usePagedRead<Shipment>(api, outsourcingPaths.shipments(useDebounced(query.trim())));
  const [selected, setSelected] = useState(lotId);
  const rows = Array.isArray(shipments.items) ? shipments.items : [];
  const outside = selected !== undefined && !rows.some((s) => s.id === selected);
  const single = useRead<Shipment>(api, outside && selected ? outsourcingPaths.shipment(selected) : null);
  const opened = single.value && single.value !== "error" ? single.value : undefined;
  return {
    summary,
    partners,
    statement: { filter, setFilter, revision },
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
      partners.refresh();
      setRevision((n) => n + 1);
      shipments.refresh();
      single.refresh();
    },
  };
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
  const { summary, partners, statement, shipments, rows, empty, query, search, select, lot, refresh } = useLots(lotId);
  const heading = useRef<HTMLHeadingElement>(null);
  /** Depois de um registro, o foco volta ao detalhe, que segue na tela enquanto a lista é relida. */
  const focus = () => heading.current?.focus();
  const openLot = (id: string) => {
    select(id);
    goTo(heading.current);
  };
  // O lote pedido por outra tela (Painel) fica abaixo do resumo: quando ele chega, a tela vai ao detalhe, uma vez só.
  const arriving = useRef(lotId !== undefined);
  const arrive = () => {
    if (arriving.current) goTo(heading.current);
    arriving.current = false;
  };
  if (
    orders.value === "error" ||
    shipments.items === "error" ||
    summary.value === "error" ||
    partners.value === "error"
  )
    return (
      <ReadError
        retry={() => {
          orders.reload();
          shipments.reload();
          summary.reload();
          partners.reload();
        }}
      />
    );
  if (!shipments.items || !summary.value || !partners.value) return <p>Consultando remessas…</p>;
  // Só a confirmação da última ação fica, a do formulário que registrou (Dia na fábrica, A1-43).
  return (
    <LastAction>
      <Overview summary={summary.value} />
      <PartnerStatement {...statement} names={partners.value} open={openLot} shown={arrive} />
      <section className="lot-section">
        <h2 ref={heading} tabIndex={-1}>
          Detalhe do lote
        </h2>
        <label>
          Pesquisar OS, peça ou terceiro {/* A busca recusada fica marcada, junto do motivo (Dia na fábrica, R1-11). */}
          <input aria-invalid={shipments.refusal !== null} value={query} onChange={(e) => search(e.target.value)} />
        </label>
        <div className="lot-layout">
          <LotNav rows={rows} opened={lot?.id} open={select} empty={empty}>
            {shipments.nav}
          </LotNav>
          {lot && <LotDetail key={lot.id} lot={lot} refresh={refresh} focus={focus} />}
        </div>
      </section>
      {canWrite && (
        <NewDispatch
          orders={orders.value}
          partners={partners.value}
          sent={(id) => {
            openLot(id);
            search("");
          }}
          done={refresh}
        />
      )}
    </LastAction>
  );
}
