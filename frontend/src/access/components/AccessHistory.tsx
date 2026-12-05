import React, { useState } from "react";
import { formatDateTime } from "../../shared/format/dates";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useTimeZone } from "../../shared/session/PlantSession";
import { administrationPaths, type AuditPage } from "../api";
import type { AccessModule } from "../domain/administration";
import { historyLabel, historyResult } from "../domain/history";

/** Histórico de acessos e operações da unidade, 50 linhas por página, da mais recente para a mais antiga. */
export function AccessHistory({ back, modules }: Readonly<{ back: () => void; modules: AccessModule[] }>) {
  const api = useApi();
  const zone = useTimeZone();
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
      <HistoryTable page={value} reload={reload} zone={zone} modules={modules} />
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
  modules,
}: Readonly<{ page: AuditPage | "error" | null; reload: () => void; zone: string; modules: AccessModule[] }>) {
  if (page === "error")
    return (
      <p role="alert">
        Histórico indisponível. <button onClick={reload}>Tentar novamente</button>
      </p>
    );
  if (!page) return <output>Consultando o histórico…</output>;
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
            <td>{historyLabel(entry.action, modules)}</td>
            <td>
              <small>{entry.target}</small>
            </td>
            <td>{historyResult(entry.result, entry.occurrences)}</td>
            <td>{entry.reason}</td>
            <td>{entry.ip ?? "—"}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
