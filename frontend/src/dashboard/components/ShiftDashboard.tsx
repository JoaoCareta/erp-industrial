import React, { useState } from "react";
import { todayIn } from "../../shared/format/dates";
import { useLiveRefresh } from "../../shared/reads/useLiveRefresh";
import { useRead } from "../../shared/reads/useRead";
import { useApi, usePlantSession, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import type { ShiftEvent } from "../domain/indicators";
import { useDashboardChanges } from "../hooks/useDashboardChanges";
import { CurrentSituation } from "./CurrentSituation";
import { ManagementIndicator } from "./ManagementIndicator";
import { PeriodEvents } from "./PeriodEvents";
import "../dashboard.css";

const metrics = ["sales", "outsourcing"] as const;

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
  const { revision: refresh, refresh: update } = useLiveRefresh(30_000);
  useDashboardChanges(api, update);
  const valid = Boolean(from && until && from <= until);
  const query = new URLSearchParams({ from, until }).toString();
  const result = useRead<ShiftEvent[]>(api, valid ? "dashboard?" + query : null, refresh);
  const can = (action: string) => plant.actions.includes(action);
  const visible = metrics.filter((key) => can("dashboard.management") && can(key + ".read"));
  return (
    <div className="shift-dashboard">
      <div className="shift-title">
        <h2>Situação atual</h2>
        <button onClick={update}>Atualizar painel</button>
      </div>
      <CurrentSituation refresh={refresh} />
      <h2>Movimentos do período</h2>
      <div className="shift-dates">
        <label>
          Início do período
          <input
            type="date"
            value={from}
            onInput={(e) => setFrom(e.currentTarget.value)}
            onChange={(e) => setFrom(e.target.value)}
          />
        </label>
        <label>
          Fim do período
          <input
            type="date"
            value={until}
            onInput={(e) => setUntil(e.currentTarget.value)}
            onChange={(e) => setUntil(e.target.value)}
          />
        </label>
        <span>Calendário da fábrica · {timeZone}</span>
      </div>
      {!valid ? (
        <p>Confira as datas do período.</p>
      ) : (
        <>
          {result.value === "error" ? (
            <ReadError retry={result.reload} message="Falha ao atualizar os movimentos do período." />
          ) : !result.value ? (
            <p>Consultando indicadores…</p>
          ) : (
            <PeriodEvents events={result.value} />
          )}
          {visible.length > 0 && (
            <>
              <h2>Gestão</h2>
              <div className="shift-grid">
                {visible.map((metric) => (
                  <ManagementIndicator key={metric} metric={metric} query={query} refresh={refresh} />
                ))}
              </div>
            </>
          )}
        </>
      )}
    </div>
  );
}
