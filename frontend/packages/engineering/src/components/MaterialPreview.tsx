import React, { useId, useState } from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import { sentence } from "@erp/shared/ui/entryValues";
import { compareFile, type Comparison, type Reference } from "../domain/materialFile";
import type { Run } from "./useRun";

const fields = ["Código", "Descrição", "Unidade"];
const columns = ["Linha", ...[...fields, "Resultado"].map((label) => ({ label, text: true }) as const)];

/** O que a caixa mostra do último arquivo: as linhas conferidas ou o erro que impediu a leitura. */
type Read = { file: string; rows: Comparison[] } | { file: string; error: string };

/**
 * Confere um CSV de materiais contra o cadastro atual. Nada é gravado. O arquivo que não dá para ler avisa aqui, junto do
 * campo, e não no aviso da página. O botão não sai do lugar ao abrir: o painel ocupa a linha de baixo.
 */
export function MaterialPreview({
  catalogs,
  run,
}: Readonly<{ catalogs: () => Promise<[Reference[], Reference[]]>; run: Run }>) {
  const [read, setRead] = useState<Read | null>(null);
  const [open, setOpen] = useState(false);
  const panel = useId();
  return (
    <>
      <button type="button" aria-expanded={open} aria-controls={panel} onClick={() => setOpen(!open)}>
        Prévia de materiais
      </button>
      <section id={panel} className="material-preview" aria-label="Conferência da planilha de materiais" hidden={!open}>
        <p>
          Confere uma planilha de materiais contra o cadastro antes de lançar: cada linha aparece como material novo,
          igual ao cadastro ou com diferença. Nada é gravado. O arquivo CSV precisa do cabeçalho
          código,descrição,unidade, com o código da unidade de medida.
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
          <>
            <h4>Conferência de {read.file}</h4>
            <DataTable
              label={"Conferência de " + read.file}
              columns={columns}
              rows={read.rows.map((row) => ({
                id: String(row.line),
                cells: [row.line, ...fields.map((_, index) => row.fields[index] ?? ""), row.result],
              }))}
            />
          </>
        )}
      </section>
    </>
  );
}
