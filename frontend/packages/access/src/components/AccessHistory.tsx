import React, { useState } from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useApi, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { PeriodFields } from "@erp/shared/ui/PeriodFields";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { administrationPaths, type AuditPage, type HistoryFilter } from "../api";
import type { Directory, PersonEntry } from "../domain/administration";
import { historyLabel, historyReason, historyResult, historyTarget, type HistoryNames } from "../domain/history";
import { usePeopleSearch } from "./usePeopleSearch";

type Entry = AuditPage["entries"][number];
const anyone = { id: "", name: "" };

/** Quem fez: as pessoas da unidade, cem por vez; a escolhida continua na lista ao mudar de página. */
function PersonFilter({
  person,
  choose,
}: Readonly<{ person: typeof anyone; choose: (person: typeof anyone) => void }>) {
  const { list } = usePeopleSearch();
  const { rows: people, problem } = useRows<PersonEntry>(
    { ...list, value: list.items },
    "Não foi possível carregar a lista de pessoas.",
  );
  const away = person.id && !people.some((p) => p.id === person.id) ? [person] : [];
  return (
    <div className="ua-history-person">
      <label>
        {"Pessoa"}
        <select
          value={person.id}
          onChange={(e) => choose([...away, ...people].find((p) => p.id === e.target.value) ?? anyone)}
        >
          <option value="">Todas as pessoas</option>
          {[...away, ...people].map((p) => (
            <option key={p.id} value={p.id}>
              {p.name}
            </option>
          ))}
        </select>
      </label>
      {problem ?? list.nav}
    </div>
  );
}

/** Histórico de acessos e operações da unidade, da mais recente para a mais antiga. */
export function AccessHistory({ directory }: Readonly<{ directory: Directory }>) {
  const [person, setPerson] = useState(anyone);
  const [period, setPeriod] = useState({ from: "", until: "" });
  // O servidor recusa o período ao contrário: a tela diz antes, sem perder os filtros.
  const reversed = !!period.from && !!period.until && period.from > period.until;
  const filter = { person: person.id, ...period };
  return (
    <>
      <div>
        <h2>Histórico de acessos</h2>
        <p>Quem fez o quê nesta unidade, inclusive as tentativas negadas. O histórico não pode ser alterado.</p>
      </div>
      <div className="ua-history-filter">
        <PersonFilter person={person} choose={setPerson} />
        <PeriodFields {...period} invalid={reversed} set={setPeriod} />
      </div>
      {reversed ? (
        <p role="alert" className="field-refusal">
          O início do período é depois do fim.
        </p>
      ) : (
        <HistoryPages key={JSON.stringify(filter)} filter={filter} directory={directory} />
      )}
    </>
  );
}

/** As páginas de um filtro, 50 linhas cada; outro filtro recomeça da primeira. */
function HistoryPages({ filter, directory }: Readonly<{ filter: HistoryFilter; directory: Directory }>) {
  const plant = usePlantSession().plant.id;
  const zone = useTimeZone();
  const [cursors, setCursors] = useState<number[]>([]);
  const { value, reload, refusal } = useRead<AuditPage>(useApi(), administrationPaths.history(filter, cursors.at(-1)));
  if (value === null) return <Loading>Consultando o histórico…</Loading>;
  if (value === "error")
    return <ReadError retry={reload} refusal={refusal} message="Não foi possível carregar o histórico de acessos." />;
  const { entries, names, next } = value;
  return (
    <>
      <HistoryTable entries={entries} zone={zone} names={{ ...directory, plant, cited: names }} />
      <div className="ua-tools">
        {cursors.length > 0 && <button onClick={() => setCursors(cursors.slice(0, -1))}>Mais recentes</button>}
        {next !== null && <button onClick={() => setCursors([...cursors, next])}>Mais antigos</button>}
      </div>
    </>
  );
}

/** Em quem ou no quê, o motivo e o IP de onde veio; sem nenhum deles, "—". */
function Detail({ entry, names }: Readonly<{ entry: Entry; names: HistoryNames }>) {
  const target = historyTarget(entry.target, names, entry.action);
  const reason = historyReason(entry.reason, names, entry.action);
  const lines = [target === "—" ? "" : target, reason].filter(Boolean);
  if (!lines.length && !entry.ip) return "—";
  return (
    <div>
      {lines.map((line) => (
        <div key={line}>{line}</div>
      ))}
      {entry.ip && <small>IP {entry.ip}</small>}
    </div>
  );
}

const columns = [
  "Quando",
  { label: "Quem", text: true },
  { label: "O quê", text: true },
  { label: "Resultado", text: true },
  { label: "Detalhe", text: true },
] as const;

function HistoryTable({ entries, zone, names }: Readonly<{ entries: Entry[]; zone: string; names: HistoryNames }>) {
  if (!entries.length) return <p>Nenhum registro.</p>;
  return (
    <div className="ua-history">
      <DataTable
        label="Histórico de acessos"
        columns={columns}
        rows={entries.map((entry) => ({
          id: String(entry.id),
          cells: [
            <div className="ua-when" key="when">
              {formatDateTime(entry.at, zone, true)}
              {entry.lastAt && <small>até {formatDateTime(entry.lastAt, zone, true)}</small>}
            </div>,
            entry.actorName ?? "Conta desconhecida",
            historyLabel(entry.action, names.modules, entry.result),
            <span className="status-tag" data-tone={entry.result === "denied" ? "danger" : undefined} key="result">
              {historyResult(entry.result, entry.occurrences)}
            </span>,
            <Detail entry={entry} names={names} key="detail" />,
          ],
        }))}
      />
    </div>
  );
}
