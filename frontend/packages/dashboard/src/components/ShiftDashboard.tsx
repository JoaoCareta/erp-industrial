import React, { useState } from "react";
import { FortnightAreas } from "@erp/planning";
import { periodProblem, todayIn } from "@erp/shared/format/dates";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { PeriodFields } from "@erp/shared/ui/PeriodFields";
import { ReadError } from "@erp/shared/ui/ReadError";
import { RefreshButton } from "@erp/shared/ui/RefreshButton";
import { Loading } from "@erp/shared/ui/Loading";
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
  if (!value) return <Loading>Consultando indicadores…</Loading>;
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

/**
 * Painel do turno: situação atual, a quinzena resumida e movimentos do período no calendário da fábrica. Revalida a cada
 * avanço da revisão da fábrica, no foco, ao voltar à aba e a cada 30 s com a aba visível.
 */
export function ShiftDashboard() {
  const api = useApi();
  const { plant } = usePlantSession();
  const timeZone = useTimeZone();
  const [period, setPeriod] = useState(() => ({ from: todayIn(timeZone), until: todayIn(timeZone) }));
  const [at, setAt] = useState<string | null>(null);
  const { revision: refresh, refresh: update } = useLiveRefresh(REFRESH_MS);
  const { whole, metrics: visible, periodNotice, canRead: can } = dashboardAccess(plant);
  const crowded = useDashboardChanges(api, update, whole);
  const problem = periodProblem(period.from, period.until);
  const query = new URLSearchParams(period).toString();
  const result = useRead<ShiftEvent[]>(api, problem || periodNotice ? null : "dashboard?" + query, refresh, true);
  // O período que o servidor recusa (fora de 2000 a 2100) mostra o motivo junto das datas; o painel fica de pé. As datas
  // ficam marcadas e a Gestão diz que espera um período válido, em vez de sumir (Terceiro dia, T1-14).
  const notice = problem ?? result.refusal;
  return (
    <div className="shift-dashboard">
      <div className="page-actions">
        <h2>Situação atual</h2>
        {crowded && <span className="shift-note">atualizando a cada 30 s</span>}
        <RefreshButton at={at} refresh={update} />
      </div>
      <CurrentSituation refresh={refresh} onRead={setAt} />
      {can("planning.read") && can("stock.read") && (
        <FortnightAreas path="dashboard/current/fortnight" refresh={refresh} compact />
      )}
      <h2>Movimentos do período</h2>
      {periodNotice ? (
        <p>{periodNotice}</p>
      ) : (
        <>
          <PeriodFields {...period} set={setPeriod} invalid={Boolean(notice)} />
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
