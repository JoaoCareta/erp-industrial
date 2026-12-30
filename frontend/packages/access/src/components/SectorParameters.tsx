import React, { useId, useState } from "react";
import { parameterKinds, type ParameterKind, type SectorParameter } from "@erp/shared/domain/parameters";
import { textLimits } from "@erp/shared/domain/textLimits";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
import type { DirectorySector } from "../domain/administration";
import { nameProblem } from "./EditorParts";
import type { Administration } from "./useAdministration";

/** O limite do servidor de parâmetros por setor. */
const PARAMETERS_MAX = 20;
const REPEATED = "Use nomes diferentes, sem repetir o mesmo nome em maiúsculas ou sem acento.";

type Row = SectorParameter & { key: number };
const rowsOf = (sector: DirectorySector): Row[] => sector.parameters.map((p, key) => ({ ...p, key }));
/** A lista como o servidor a guarda. */
const listed = (rows: SectorParameter[]) => rows.map(({ kind, name }) => ({ kind, name: name.trim() }));
const same = (a: SectorParameter[], b: SectorParameter[]) => JSON.stringify(listed(a)) === JSON.stringify(listed(b));
const nameKey = (name: string) =>
  name
    .trim()
    .normalize("NFD")
    .replaceAll(/\p{M}+/gu, "")
    .toLocaleLowerCase("pt-BR");

/** A recusa do nome de cada linha, ou vazio: em branco, longo demais ou repetido, sem diferenciar caixa nem acento. */
function rowProblems(rows: Row[], tried: boolean) {
  const keys = rows.map((row) => nameKey(row.name));
  const repeated = (key: string) => tried && keys.indexOf(key) !== keys.lastIndexOf(key);
  return rows.map(
    (row, index) =>
      nameProblem(row.name, `do parâmetro ${index + 1}`, tried, textLimits.stepName) ||
      (repeated(itemAt(keys, index)) ? REPEATED : ""),
  );
}

/**
 * Os campos que o cartão da etapa do setor mostra na ficha; grava a lista inteira. A releitura do setor troca os campos só
 * enquanto ninguém os mudou: a edição fica, e vai com a revisão da lista sobre a qual foi feita (ADR 0043).
 */
export function SectorParameters({ sector, admin }: Readonly<{ sector: DirectorySector; admin: Administration }>) {
  const [base, setBase] = useState(sector);
  const [rows, setRows] = useState(() => rowsOf(sector));
  // As linhas que o servidor tem, até onde esta tela sabe. A edição só passa à revisão relida se a lista ainda for essa, e
  // nunca com um envio em curso: a lista igual à de antes pode ser de outra pessoa, gravada por cima da enviada.
  const [clean, setClean] = useState(rows);
  // Não serve o `admin.busy`: ele cai antes de `clean` receber as linhas gravadas, e a revisão avançaria nesse meio.
  const [sending, setSending] = useState(false);
  const untouched = rows === clean;
  if (base !== sector && (untouched || (!sending && same(sector.parameters, clean)))) {
    setBase(sector);
    if (untouched) {
      const next = rowsOf(sector);
      setRows(next);
      setClean(next);
    }
  }
  // Depois da primeira tentativa, a recusa acompanha a lista: marca os repetidos e o nome em branco, e sai quando eles somem.
  const [tried, setTried] = useState(false);
  const problems = rowProblems(rows, tried);
  const problemId = useId();
  const replace = (next: Row) => setRows(rows.map((row) => (row.key === next.key ? next : row)));
  function save(e: React.SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    setTried(true);
    const refused = rowProblems(rows, true).findIndex(Boolean);
    if (refused >= 0) {
      admin.clearMessage();
      e.currentTarget.querySelector<HTMLInputElement>(`[name="p${refused}"]`)?.focus();
      return;
    }
    const parameters = listed(rows);
    const item = { id: base.id, revision: base.revision };
    setSending(true);
    void admin.submit({ kind: "sectors", mode: "edit", item, data: { parameters } }).then((saved) => {
      setSending(false);
      if (!saved) return;
      // Trocadas por uma releitura durante o envio, as linhas do servidor são as dela.
      setClean((current) => (current === clean ? rows : current));
      setTried(false);
    });
  }
  return (
    <form className="ua-sector-parameters" aria-label={`Parâmetros de ${stageName(sector.name)}`} onSubmit={save}>
      <div className="ua-parameter-grid">
        {rows.length > 0 && (
          <>
            <span>Tipo</span>
            <span>Nome do parâmetro</span>
            <span />
          </>
        )}
        {rows.map((row, index) => (
          <React.Fragment key={row.key}>
            <select
              aria-label={`Tipo do parâmetro ${index + 1}`}
              value={row.kind}
              onChange={(e) => replace({ ...row, kind: e.target.value as ParameterKind })}
            >
              {Object.entries(parameterKinds).map(([kind, label]) => (
                <option key={kind} value={kind}>
                  {label}
                </option>
              ))}
            </select>
            <div>
              <input
                name={"p" + index}
                aria-label={`Nome do parâmetro ${index + 1}`}
                aria-invalid={!!problems[index] || undefined}
                aria-describedby={problems[index] ? problemId + index : undefined}
                value={row.name}
                onChange={(e) => replace({ ...row, name: e.target.value })}
              />
              {problems[index] && (
                <span id={problemId + index} role="alert" className="ua-field-error">
                  {problems[index]}
                </span>
              )}
            </div>
            <button
              type="button"
              aria-label={`Remover parâmetro ${index + 1}`}
              onClick={() => setRows(rows.filter((other) => other.key !== row.key))}
            >
              Remover
            </button>
          </React.Fragment>
        ))}
        <button
          type="button"
          className="ua-grid-footer"
          disabled={rows.length >= PARAMETERS_MAX}
          onClick={() => setRows([...rows, { kind: "info", name: "", key: (rows.at(-1)?.key ?? -1) + 1 }])}
        >
          <span aria-hidden="true">+ </span>Incluir parâmetro
        </button>
        <button type="submit" className="ua-primary" disabled={admin.busy} aria-busy={admin.busy}>
          Salvar parâmetros
        </button>
      </div>
    </form>
  );
}
