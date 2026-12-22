import React from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { OPEN_LOTS, pendingText, stateLabels, type LotFilter, type LotState, type Shipment } from "../domain/lots";
import { LotDetail } from "./LotDetail";
import type { useLots } from "./useLots";

const tones: Partial<Record<LotState, string>> = { partial: "attention", closed: "done" };

/** Um lote da lista: a situação e o que falta voltar, sem precisar abri-lo. */
function LotButton({ lot, opened, open }: Readonly<{ lot: Shipment; opened: boolean; open: () => void }>) {
  const pending = pendingText(lot);
  return (
    <button type="button" aria-pressed={opened} onClick={open}>
      <strong>Lote {lot.lotNumber}</strong>
      <span className="status-tag" data-tone={tones[lot.state]}>
        {stateLabels[lot.state]}
      </span>
      <span>
        {lot.piece} · {lot.partner}
      </span>
      {pending && <span>{pending}</span>}
    </button>
  );
}

const emptyText = ({ q, state }: LotFilter) =>
  state === OPEN_LOTS && !q.trim() ? "Nenhum lote em aberto." : "Nenhum lote encontrado.";

type Props = { lots: ReturnType<typeof useLots>; refresh: () => void };

/** Os lotes, com os que têm o que receber primeiro, e o lote aberto ao lado (embaixo, em tela estreita). */
export function LotsPanel({ lots, refresh }: Readonly<Props>) {
  const { shipments, rows, filter, setFilter, lot, missing } = lots;
  if (shipments.items === "error")
    return <ReadError message="Não foi possível carregar os lotes." retry={shipments.reload} />;
  if (!shipments.items) return <Loading>Consultando remessas…</Loading>;
  return (
    <>
      <div className="row pricing-fields">
        <label>
          Situação{" "}
          <select value={filter.state} onChange={(e) => setFilter({ ...filter, state: e.target.value })}>
            <option value={OPEN_LOTS}>Em aberto</option>
            <option value="closed">Encerrados</option>
            <option value="">Todos</option>
          </select>
        </label>
        <label>
          Pesquisar OS, peça ou terceiro
          {/* A busca recusada fica marcada, junto do motivo (Dia na fábrica, R1-11). */}
          <input
            aria-invalid={shipments.refusal !== null}
            value={filter.q}
            onChange={(e) => setFilter({ ...filter, q: e.target.value })}
          />
        </label>
      </div>
      <div className="lot-layout">
        <nav aria-label="Lotes de terceiros">
          {rows.map((s) => (
            <LotButton key={s.id} lot={s} opened={lot?.id === s.id} open={() => lots.open(s.id)} />
          ))}
          {/* A busca recusada não rodou: só o motivo aparece, junto do campo (Dia na fábrica, A1-42). */}
          {rows.length === 0 && shipments.refusal === null && <p>{emptyText(filter)}</p>}
          {shipments.nav}
        </nav>
        {lot && <LotDetail key={lot.id} lot={lot} heading={lots.heading} refresh={refresh} focus={lots.focus} />}
        {missing && (
          <ReadError message="Não foi possível carregar o lote." refusal={missing.refusal} retry={missing.reload} />
        )}
      </div>
    </>
  );
}
