import React, { useState } from "react";
import { sentence } from "@erp/shared/ui/entryValues";
import { compareFile, type Comparison, type Reference } from "../domain/materialFile";
import type { Run } from "./useRun";

const titles = ["Linha", "Código", "Descrição", "Unidade", "Resultado"];
const COLUMNS = titles.slice(1, -1);

/** O que a caixa mostra do último arquivo: as linhas conferidas ou o erro que impediu a leitura. */
type Read = { file: string; rows: Comparison[] } | { file: string; error: string };

/**
 * Confere um CSV de materiais contra o cadastro atual. Nada é gravado. O arquivo que não dá para ler avisa aqui, junto do
 * campo, e não no aviso da página.
 */
export function MaterialPreview({
  catalogs,
  run,
}: Readonly<{ catalogs: () => Promise<[Reference[], Reference[]]>; run: Run }>) {
  const [read, setRead] = useState<Read | null>(null);
  return (
    <details className="material-preview">
      <summary>Prévia de materiais</summary>
      <p>
        Confere uma planilha de materiais contra o cadastro antes de lançar: cada linha aparece como material novo,
        igual ao cadastro ou com diferença. Nada é gravado. O arquivo CSV precisa do cabeçalho código,descrição,unidade,
        com o código da unidade de medida.
      </p>
      <label>
        Arquivo CSV (código,descrição,unidade){" "}
        <input
          type="file"
          accept=".csv,text/csv"
          onChange={(event) => {
            const file = event.currentTarget.files?.[0];
            event.currentTarget.value = "";
            setRead(null);
            if (file)
              void run(() =>
                Promise.all([file.text(), catalogs()])
                  .then(([text, [materials, units]]) => compareFile(text, materials, units))
                  .then(
                    (rows) => setRead({ file: file.name, rows }),
                    (error: Error) => setRead({ file: file.name, error: file.name + ": " + sentence(error.message) }),
                  ),
              );
          }}
        />
      </label>
      {read && "error" in read && <p role="alert">{read.error}</p>}
      {read && "rows" in read && read.rows.length > 0 && (
        <div className="table-scroll">
          <table>
            <caption>Conferência de {read.file}</caption>
            <thead>
              <tr>
                {titles.map((title) => (
                  <th key={title}>{title}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {read.rows.map((row) => (
                <tr key={row.line}>
                  <td>{row.line}</td>
                  {COLUMNS.map((title, index) => (
                    <td key={title}>{row.fields[index] ?? ""}</td>
                  ))}
                  <td>{row.result}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </details>
  );
}
