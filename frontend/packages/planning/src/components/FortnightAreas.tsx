import React, { useState, type ReactNode } from "react";
import { useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import {
  AREAS,
  AREA_ORDER,
  areaCount,
  dayAfter,
  dayMonth,
  pendingOf,
  type FortnightArea,
  type FortnightView,
} from "../domain/fortnight";
import { FortnightTable } from "./FortnightTable";

import "../planning.css";

type Props = {
  /** `planning/fortnight` ou `dashboard/current/fortnight`. */
  path: string;
  /** A revisão de quem abriga: cada avanço relê. */
  refresh: number;
  /** O painel: tabelas curtas lado a lado, sem os quadros e sem a explicação. */
  compact?: boolean;
  /** O botão de atualizar de quem abriga; sem ele, "Atualizar análise". */
  action?: ReactNode;
};

/** Os quadros de cima: quantos itens de cada área pedem ação. */
function Summary({ view }: Readonly<{ view: FortnightView }>) {
  return (
    <dl className="stock-balances fortnight-summary">
      {AREA_ORDER.map((area) => (
        <div key={area}>
          <dt>
            {AREAS[area].verb} · {AREAS[area].title}
          </dt>
          <dd>
            {pendingOf(view[area])} de {view[area].length}
          </dd>
        </div>
      ))}
    </dl>
  );
}

function Areas({ view, compact }: Readonly<{ view: FortnightView; compact: boolean }>) {
  const [open, setOpen] = useState<Partial<Record<FortnightArea, string | null>>>({});
  const toggle = (area: FortnightArea) => (id: string) =>
    setOpen((now) => ({ ...now, [area]: now[area] === id ? null : id }));
  return (
    <div className={compact ? "fortnight-areas fortnight-compact" : "fortnight-areas"}>
      {AREA_ORDER.map((area) => (
        <section key={area} className="fortnight-area" aria-label={AREAS[area].title}>
          <header>
            <h3>{AREAS[area].title}</h3>
            <span className="fortnight-count">{areaCount(area, view[area])}</span>
          </header>
          <FortnightTable area={area} view={view} compact={compact} open={open[area] ?? null} toggle={toggle(area)} />
        </section>
      ))}
    </div>
  );
}

/**
 * A tendência dos últimos 15 dias e a sugestão para os próximos 15, nas cinco áreas, do que se compra ao que se monta.
 * Relê a cada revisão de quem abriga e à meia-noite da fábrica, quando a janela anda um dia.
 */
export function FortnightAreas({ path, refresh, compact = false, action }: Readonly<Props>) {
  const api = useApi();
  const result = useRead<FortnightView>(api, path, refresh);
  const view = result.value && result.value !== "error" ? result.value : null;
  // A meia-noite e o botão releem sem apagar a tela: as áreas ficam montadas até a resposta chegar.
  useSnapshotExpiry(view, result.refresh);
  return (
    <section className="fortnight" aria-label="Tendência e sugestão da quinzena">
      <div className="fortnight-title">
        <h2>Tendência e sugestão da quinzena</h2>
        {action ?? (
          <button type="button" onClick={result.refresh}>
            Atualizar análise
          </button>
        )}
      </div>
      {result.value === "error" && <ReadError retry={result.reload} refusal={result.refusal} />}
      {result.value === null && <StatusLine>Consultando a quinzena…</StatusLine>}
      {view && (
        <>
          <p className="fortnight-period">
            Vendas e uso de{" "}
            <strong>
              {dayMonth(view.from)} a {dayMonth(view.until)}
            </strong>{" "}
            (15 dias até hoje) · sugestão para{" "}
            <strong>
              {dayMonth(dayAfter(view.until))} a {dayMonth(view.next)}
            </strong>
          </p>
          {!compact && <Summary view={view} />}
          <Areas view={view} compact={compact} />
          {compact && (
            <p className="fortnight-note">
              A sugestão vem das fichas, do kit até a matéria-prima. O material abre o extrato; os demais itens, o
              Planejamento.
            </p>
          )}
        </>
      )}
    </section>
  );
}
