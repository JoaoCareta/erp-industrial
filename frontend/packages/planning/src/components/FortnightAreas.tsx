import React from "react";
import { useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi, useNavigate } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { RefreshButton } from "@erp/shared/ui/RefreshButton";
import { Loading } from "@erp/shared/ui/Loading";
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
import { fortnightSummary } from "../domain/summary";
import { FortnightTable } from "./FortnightTable";

import "../planning.css";

type Props = {
  /** `planning/fortnight` ou `dashboard/current/fortnight`. */
  path: string;
  /** A revisão de quem abriga: cada avanço relê. */
  refresh: number;
  /** O resumo do Painel: o que tem sugestão à vista e o resto recolhido, com menos colunas e sem a explicação. */
  compact?: boolean;
};

type AreaProps = { area: FortnightArea; view: FortnightView; compact: boolean };

/** Uma área: o que pede ação à vista (no Planejamento, a tabela inteira junto) e o que está em dia a um clique. */
function Area({ area, view, compact }: Readonly<AreaProps>) {
  const items = view[area];
  const pending = pendingOf(items);
  const shown = !compact && pending.length > 0 ? items : pending;
  const calm = items.filter((item) => !shown.includes(item));
  return (
    <section className="fortnight-area" aria-label={AREAS[area].title}>
      <header>
        <h3>{AREAS[area].title}</h3>
        {pending.length > 0 && <span className="fortnight-count">{areaCount(area, items)}</span>}
      </header>
      {items.length === 0 && <p>Sem venda, uso nem pedido nesta quinzena.</p>}
      {shown.length > 0 && <FortnightTable area={area} view={view} items={shown} compact={compact} />}
      {calm.length > 0 && (
        <details>
          <summary>Ver {calm.length} em dia</summary>
          <FortnightTable area={area} view={view} items={calm} compact={compact} />
        </details>
      )}
    </section>
  );
}

/** O caminho do resumo à conta inteira. */
function OpenPlanning() {
  const navigate = useNavigate();
  return (
    <button type="button" onClick={() => navigate({ page: "planning" })}>
      Abrir o Planejamento
    </button>
  );
}

/**
 * A tendência dos últimos 15 dias e a sugestão para os próximos 15, nas cinco áreas, do que se compra ao que se monta.
 * Relê a cada revisão de quem abriga e à meia-noite da fábrica, quando a janela anda um dia.
 */
export function FortnightAreas({ path, refresh, compact = false }: Readonly<Props>) {
  const api = useApi();
  // O resumo do Painel (`compact`) relê sozinho e espera a leitura em curso.
  const result = useRead<FortnightView>(api, path, refresh, compact);
  const view = result.value && result.value !== "error" ? result.value : null;
  // A meia-noite e o botão releem sem apagar a tela: as áreas ficam montadas até a resposta chegar.
  useSnapshotExpiry(view, result.refresh);
  return (
    <section className="fortnight" aria-label="Tendência e sugestão da quinzena">
      <div className="page-actions">
        <h2>Tendência e sugestão da quinzena</h2>
        {compact ? <OpenPlanning /> : <RefreshButton at={view?.asOf} refresh={result.refresh} />}
      </div>
      {result.value === "error" && (
        <ReadError
          retry={result.reload}
          message="Não foi possível carregar a tendência da quinzena."
          refusal={result.refusal}
        />
      )}
      {result.value === null && <Loading>Consultando a quinzena…</Loading>}
      {view && (
        <>
          <p className="fortnight-period">
            <strong>{fortnightSummary(view)}</strong> Vendas e uso de{" "}
            <strong>
              {dayMonth(view.from)} a {dayMonth(view.until)}
            </strong>{" "}
            (15 dias até hoje) · sugestão para{" "}
            <strong>
              {dayMonth(dayAfter(view.until))} a {dayMonth(view.next)}
            </strong>
          </p>
          <div className={compact ? "fortnight-areas fortnight-compact" : "fortnight-areas"}>
            {AREA_ORDER.map((area) => (
              <Area key={area} area={area} view={view} compact={compact} />
            ))}
          </div>
          {compact && <p className="fortnight-note">A sugestão vem das fichas, do kit até a matéria-prima.</p>}
        </>
      )}
    </section>
  );
}
