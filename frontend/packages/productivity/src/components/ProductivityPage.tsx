import React, { useState } from "react";
import { periodProblem, todayIn } from "@erp/shared/format/dates";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { PeriodFields } from "@erp/shared/ui/PeriodFields";
import { ReadError } from "@erp/shared/ui/ReadError";
import { productivityPaths } from "../api";
import type { MachineBoard } from "../domain/machines";
import { openingPeriod, type Period, type Report } from "../domain/productivity";
import { Machines } from "./Machines";
import { MaintenanceHistory } from "./MaintenanceHistory";
import { PeopleSection } from "./PeopleSection";
import { SectorTable } from "./SectorTable";

import "../productivity.css";

type ResultProps = { period: Period; report: Report | "error" | null; reload: () => void };

function SectorResult({ period, report, reload }: Readonly<ResultProps>) {
  if (report === "error") return <ReadError retry={reload} />;
  if (!report) return <p>Consultando produtividade…</p>;
  return <SectorTable period={period} report={report} />;
}

/**
 * Quanto cada setor produziu diante das horas das equipes, o total de cada pessoa (ADR 0024) e a manutenção das máquinas
 * (pedido do cliente de 15/12/2026).
 */
export function ProductivityPage() {
  const api = useApi();
  const timeZone = useTimeZone();
  const [period, setPeriod] = useState(() => openingPeriod(todayIn(timeZone)));
  // Cresce a cada registro da tela: a manutenção muda a conta, as próximas datas e o histórico.
  const [revision, setRevision] = useState(0);
  const changed = () => setRevision((n) => n + 1);
  const problem = periodProblem(period.from, period.until);
  const report = useRead<Report>(api, problem ? null : productivityPaths.report(period), revision);
  const board = useRead<MachineBoard>(api, productivityPaths.machines, revision);
  const notice = problem ?? report.refusal;
  return (
    <LastAction>
      <div className="shift-dashboard productivity">
        <h2>Produtividade por setor</h2>
        <PeriodFields {...period} set={setPeriod} invalid={notice !== null} />
        {notice ? (
          <p role={problem ? undefined : "alert"}>{notice}</p>
        ) : (
          <SectorResult period={period} report={report.value} reload={report.reload} />
        )}
        <PeopleSection people={loaded(report.value)?.people} period={period} revision={revision} />
        <h2>Manutenção das máquinas</h2>
        <Machines board={board.value} reload={board.reload} changed={changed} />
        {notice === null && <MaintenanceHistory period={period} revision={revision} changed={changed} />}
      </div>
    </LastAction>
  );
}
