import React, { useState } from "react";
import { periodProblem, todayIn } from "@erp/shared/format/dates";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { PeriodFields } from "@erp/shared/ui/PeriodFields";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Tabs, type Tab } from "@erp/shared/ui/Tabs";
import { Loading } from "@erp/shared/ui/Loading";
import { productivityPaths } from "../api";
import type { MachineBoard } from "../domain/machines";
import { openingPeriod, type Period, type Report } from "../domain/productivity";
import { Machines } from "./Machines";
import { MaintenanceHistory } from "./MaintenanceHistory";
import { PeopleSection } from "./PeopleSection";
import { SectorTable } from "./SectorTable";

import "../productivity.css";

type View = "output" | "machines";
const VIEWS: readonly Tab<View>[] = [
  { id: "output", label: "Produtividade" },
  { id: "machines", label: "Manutenção das máquinas" },
];
const PANEL = "productivity-panel";

type ResultProps = { period: Period; report: Report | "error" | null; reload: () => void };

function SectorResult({ period, report, reload }: Readonly<ResultProps>) {
  if (report === "error")
    return <ReadError retry={reload} message="Não foi possível carregar a produtividade do período." />;
  if (!report) return <Loading>Consultando produtividade…</Loading>;
  return <SectorTable period={period} report={report} />;
}

/**
 * Quanto cada setor produziu diante das horas das equipes, o total de cada pessoa (ADR 0024) e, em aba própria, a manutenção
 * das máquinas (pedido do cliente de 15/12/2026). O período, no alto, vale para as duas abas.
 */
export function ProductivityPage() {
  const api = useApi();
  const timeZone = useTimeZone();
  const [view, setView] = useState<View>("output");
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
        <PeriodFields {...period} set={setPeriod} invalid={notice !== null} />
        {notice && (
          <p role="alert" className="field-refusal">
            {notice}
          </p>
        )}
        <Tabs label="Telas da Produtividade" tabs={VIEWS} current={view} choose={setView} panel={PANEL} />
        {/* As duas abas ficam montadas: trocar não apaga o que foi digitado nem fecha a pessoa aberta. */}
        <div id={PANEL} role="tabpanel" aria-labelledby={PANEL + "-tab-" + view}>
          <div className="productivity-view" hidden={view !== "output"}>
            {!notice && (
              <>
                <h2>Por setor</h2>
                <SectorResult period={period} report={report.value} reload={report.reload} />
              </>
            )}
            <PeopleSection people={loaded(report.value)?.people} period={period} revision={revision} />
          </div>
          <div className="productivity-view" hidden={view !== "machines"}>
            <Machines board={board.value} reload={board.reload} changed={changed} />
            {notice === null && <MaintenanceHistory period={period} revision={revision} changed={changed} />}
          </div>
        </div>
      </div>
    </LastAction>
  );
}
