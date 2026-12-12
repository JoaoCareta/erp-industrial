import React, { useState } from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { administrationPaths, type AuditPage } from "../api";
import type { Directory } from "../domain/administration";
import { historyLabel, historyReason, historyResult, historyTarget, type HistoryNames } from "../domain/history";

/** Histórico de acessos e operações da unidade, 50 linhas por página, da mais recente para a mais antiga. */
export function AccessHistory({ back, directory }: Readonly<{ back: () => void; directory: Directory }>) {
  const api = useApi();
  const zone = useTimeZone();
  const plant = usePlantSession().plant.id;
  const [cursors, setCursors] = useState<number[]>([]);
  const { value, reload } = useRead<AuditPage>(api, administrationPaths.history(cursors.at(-1)));
  return (
    <>
      <div className="ua-heading">
        <div>
          <h2>Histórico de acessos</h2>
          <p>Quem fez o quê nesta unidade, inclusive as tentativas negadas. O histórico não pode ser alterado.</p>
        </div>
        <div className="ua-tools">
          <button onClick={back}>Voltar</button>
        </div>
      </div>
      <HistoryTable
        page={value}
        reload={reload}
        zone={zone}
        names={value && value !== "error" ? { ...directory, plant, cited: value.names } : null}
      />
      <div className="ua-tools">
        {cursors.length > 0 && <button onClick={() => setCursors(cursors.slice(0, -1))}>Mais recentes</button>}
        {value && value !== "error" && value.next !== null && (
          <button onClick={() => setCursors([...cursors, value.next as number])}>Mais antigos</button>
        )}
      </div>
    </>
  );
}

function HistoryTable({
  page,
  reload,
  zone,
  names,
}: Readonly<{ page: AuditPage | "error" | null; reload: () => void; zone: string; names: HistoryNames | null }>) {
  if (page === "error")
    return (
      <p role="alert">
        Histórico indisponível. <button onClick={reload}>Tentar novamente</button>
      </p>
    );
  if (!page || !names) return <output>Consultando o histórico…</output>;
  if (page.entries.length === 0) return <p>Nenhum registro.</p>;
  return (
    <table className="ua-history">
      <thead>
        <tr>
          <th>Quando</th>
          <th>Quem</th>
          <th>O quê</th>
          <th>Alvo</th>
          <th>Resultado</th>
          <th>Motivo</th>
          <th>IP</th>
        </tr>
      </thead>
      <tbody>
        {page.entries.map((entry) => (
          <tr key={entry.id} className={entry.result === "denied" ? "ua-denied" : undefined}>
            <td>
              {formatDateTime(entry.at, zone, true)}
              {entry.lastAt && <small> até {formatDateTime(entry.lastAt, zone, true)}</small>}
            </td>
            <td>{entry.actorName ?? "Conta desconhecida"}</td>
            <td>{historyLabel(entry.action, names.modules, entry.result)}</td>
            <td>
              <small>{historyTarget(entry.target, names, entry.action)}</small>
            </td>
            <td>{historyResult(entry.result, entry.occurrences)}</td>
            <td>{historyReason(entry.reason, names, entry.action)}</td>
            <td>{entry.ip ?? "—"}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
