import React, { useState } from "react";
import { compareFile, type Comparison, type Reference } from "../domain/materialFile";
import type { Run } from "./useRun";

const titles = ["Linha", "Código", "Descrição", "Unidade", "Resultado"];

/** Confere um CSV de materiais contra o cadastro atual. Nada é gravado. */
export function MaterialPreview({
  catalogs,
  run,
}: Readonly<{ catalogs: () => Promise<[Reference[], Reference[]]>; run: Run }>) {
  const [rows, setRows] = useState<Comparison[]>([]);
  return (
    <details>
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
            setRows([]);
            if (file)
              void run(async () => {
                const [text, [materials, units]] = await Promise.all([file.text(), catalogs()]);
                setRows(compareFile(text, materials, units));
              });
          }}
        />
      </label>
      {rows.length > 0 && (
        <div className="table-scroll">
          <table>
            <caption>Conferência do arquivo</caption>
            <thead>
              <tr>
                {titles.map((title) => (
                  <th key={title}>{title}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.line}>
                  <td>{row.line}</td>
                  {row.fields.map((value, index) => (
                    <td key={titles[index + 1]}>{value}</td>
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
