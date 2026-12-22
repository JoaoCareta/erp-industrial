import React, { type RefObject } from "react";
import { byDate, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { productivityPaths } from "../api";
import { reportCells, reportColumns, type PersonReport, type PersonRow } from "../domain/people";
import type { Period } from "../domain/productivity";

type EntriesProps = { items: PersonReport[] | "error" | null; reload: () => void };

function Entries({ items, reload }: Readonly<EntriesProps>) {
  const timeZone = useTimeZone();
  if (items === "error")
    return <ReadError retry={reload} message="Não foi possível carregar os apontamentos da pessoa." />;
  if (!items) return <Loading>Consultando apontamentos…</Loading>;
  if (items.length === 0) return <p>Nenhum apontamento no período.</p>;
  const rows = items.map((report) => ({ id: report.id, cells: reportCells(report, timeZone) }));
  return <DataTable columns={reportColumns} rows={rows} />;
}

type Props = {
  id: string;
  person: PersonRow;
  sector: string;
  period: Period;
  revision: number;
  title: RefObject<HTMLHeadingElement | null>;
};

/** Os apontamentos que somam a linha da [person], do mais recente para o mais antigo. */
export function PersonReports({ id, person, sector, period, revision, title }: Readonly<Props>) {
  const reports = usePagedRead<PersonReport>(
    useApi(),
    productivityPaths.personReports(person.id, period, sector),
    revision,
    { ...byDate, turned: () => goTo(title.current) },
  );
  return (
    <div className="productivity-list" id={id}>
      <h3 ref={title} tabIndex={-1}>
        {person.name} · apontamentos do período
      </h3>
      <Entries items={reports.items} reload={reports.reload} />
      {reports.nav}
    </div>
  );
}
