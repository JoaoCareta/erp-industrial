import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import type { Filled } from "../domain/filled";
import "../engineering.css";

/**
 * A ficha aberta veio de um rascunho salvo antes ([savedAt]): de quando ele é e o que já veio preenchido ([filled]), para a
 * matéria-prima que ninguém acabou de escolher não parecer escolha do sistema. Sem data, a ficha não veio de um rascunho.
 */
export function DraftNotice({ savedAt, filled }: Readonly<{ savedAt?: string | null; filled: Filled }>) {
  const timeZone = useTimeZone();
  if (!savedAt) return null;
  return (
    <div className="draft-notice" role="note" aria-label="Rascunho salvo">
      <p>
        <strong>Esta ficha é um rascunho salvo em {formatDateTime(savedAt, timeZone)}, ainda não publicado.</strong>
        {filled.length > 0 && " Já veio preenchido nele:"}
      </p>
      {filled.length > 0 && (
        <ul>
          {filled.map(({ label, names }) => (
            <li key={label}>
              <strong>{label}:</strong> {names}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
