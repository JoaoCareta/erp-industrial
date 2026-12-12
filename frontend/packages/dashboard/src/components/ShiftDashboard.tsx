import React, { useState } from "react";
import { todayIn, withinYear } from "@erp/shared/format/dates";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { dashboardAccess } from "../domain/access";
import type { ShiftEvent } from "../domain/indicators";
import { useDashboardChanges } from "../hooks/useDashboardChanges";
import { CurrentSituation } from "./CurrentSituation";
import { ManagementIndicator } from "./ManagementIndicator";
import { PeriodEvents } from "./PeriodEvents";

const REFRESH_MS = 30_000;

import "../dashboard.css";

/** Movimentos do período, a consulta em andamento ou a falha com nova tentativa. */
function PeriodResult({ value, reload }: Readonly<{ value: ShiftEvent[] | "error" | null; reload: () => void }>) {
  if (value === "error") return <ReadError retry={reload} message="Falha ao atualizar os movimentos do período." />;
  if (!value) return <p>Consultando indicadores…</p>;
  return <PeriodEvents events={value} />;
}

type ManagementProps = {
  metrics: ReturnType<typeof dashboardAccess>["metrics"];
  query: string;
  refresh: number;
  /** O período recusado: a Gestão não consulta e diz que espera um válido. */
  waiting: boolean;
};

/** Os indicadores de Gestão do período ([query]); com o período recusado, a Gestão diz que espera um (Terceiro dia, T1-14). */
function Management({ metrics, query, refresh, waiting }: Readonly<ManagementProps>) {
  return (
    <>
      <h2>Gestão</h2>
      {waiting ? (
        <p>Os indicadores da Gestão aguardam um período válido.</p>
      ) : (
        <div className="shift-grid">
          {metrics.map((metric) => (
            <ManagementIndicator key={metric} metric={metric} query={query} refresh={refresh} />
          ))}
        </div>
      )}
    </>
  );
}

/** O que falta nas datas antes de consultar. */
const periodProblem = (ordered: boolean) => (ordered ? "O período máximo é de 1 ano." : "Confira as datas do período.");

/**
 * Painel do turno: situação atual e movimentos do período no calendário da fábrica. Revalida a cada
 * avanço da revisão da fábrica, no foco, ao voltar à aba e a cada 30 s com a aba visível.
 */
export function ShiftDashboard() {
  const api = useApi();
  const { plant } = usePlantSession();
  const timeZone = useTimeZone();
  const [from, setFrom] = useState(() => todayIn(timeZone));
  const [until, setUntil] = useState(() => todayIn(timeZone));
  const { revision: refresh, refresh: update } = useLiveRefresh(REFRESH_MS);
  const { whole, metrics: visible, periodNotice } = dashboardAccess(plant);
  const crowded = useDashboardChanges(api, update, whole);
  const ordered = Boolean(from && until && from <= until);
  const valid = ordered && withinYear(from, until);
  const query = new URLSearchParams({ from, until }).toString();
  const result = useRead<ShiftEvent[]>(api, valid && !periodNotice ? "dashboard?" + query : null, refresh);
  // O período que o servidor recusa (fora de 2000 a 2100) mostra o motivo junto das datas; o painel fica de pé. As datas
  // ficam marcadas e a Gestão diz que espera um período válido, em vez de sumir (Terceiro dia, T1-14).
  const notice = valid ? result.refusal : periodProblem(ordered);
  return (
    <div className="shift-dashboard">
      <div className="shift-title">
        <h2>Situação atual</h2>
        {crowded && <span className="shift-note">atualizando a cada 30 s</span>}
        <button onClick={update}>Atualizar painel</button>
      </div>
      <CurrentSituation refresh={refresh} />
      <h2>Movimentos do período</h2>
      {periodNotice ? (
        <p>{periodNotice}</p>
      ) : (
        <>
          <div className="shift-dates">
            <label>
              Início do período{" "}
              <input
                type="date"
                value={from}
                aria-invalid={Boolean(notice)}
                onInput={(e) => setFrom(e.currentTarget.value)}
                onChange={(e) => setFrom(e.target.value)}
              />
            </label>
            <label>
              Fim do período{" "}
              <input
                type="date"
                value={until}
                aria-invalid={Boolean(notice)}
                onInput={(e) => setUntil(e.currentTarget.value)}
                onChange={(e) => setUntil(e.target.value)}
              />
            </label>
            <span>Calendário da fábrica · {timeZone}</span>
          </div>
          {notice ? (
            <p role={result.refusal ? "alert" : undefined}>{notice}</p>
          ) : (
            <PeriodResult value={result.value} reload={result.reload} />
          )}
          {visible.length > 0 && (
            <Management metrics={visible} query={query} refresh={refresh} waiting={Boolean(notice)} />
          )}
        </>
      )}
    </div>
  );
}
