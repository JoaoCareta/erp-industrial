import React, { useState } from "react";
import { parameterKinds, type ParameterKind, type SectorParameter } from "@erp/shared/domain/parameters";
import type { DirectorySector } from "../domain/administration";
import { nameProblem } from "./EditorParts";
import type { Administration } from "./useAdministration";

/** Os limites do servidor: até 20 parâmetros por setor, nomes de até 80 caracteres. */
const PARAMETERS_MAX = 20;
const NAME_MAX = 80;
const REPEATED = "Use nomes diferentes, sem repetir o mesmo nome em maiúsculas ou sem acento.";

type Row = SectorParameter & { key: number };
const nameKey = (name: string) =>
  name
    .trim()
    .normalize("NFD")
    .replaceAll(/\p{M}+/gu, "")
    .toLocaleLowerCase("pt-BR");

/** Os nomes que aparecem mais de uma vez, sem caixa nem acento; o vazio fica com a frase da linha ([nameProblem]). */
function repeatedNames(rows: Row[]) {
  const keys = rows.map((row) => nameKey(row.name)).filter(Boolean);
  return new Set(keys.filter((key, index) => keys.indexOf(key) !== index));
}

/** O bloco do sistema que a marca de corte a laser liga: os campos do corte e o que eles calculam. */
function CutBlock() {
  return (
    <div className="ua-cut-block">
      <strong>Cálculo do corte a laser (do sistema)</strong>
      <ul>
        <li>Espessura (mm)</li>
        <li>Peças por placa</li>
        <li>Minutos por corte</li>
      </ul>
      {/* PLATES_PER_CUT da Engenharia: duas placas são cortadas juntas em cada ciclo do laser. */}
      <p>
        Calculam o tempo por peça, as placas que a OS consome e o Planejamento por ciclo. Tempo por peça = minutos por
        corte ÷ (2 × peças por placa): cada ciclo do laser corta duas placas juntas. Para tirar, desmarque &quot;Setor
        de corte a laser&quot;.
      </p>
    </div>
  );
}

/** Os campos que o cartão da etapa do setor mostra na ficha e a marca de corte a laser; grava a lista inteira. */
export function SectorParameters({ sector, admin }: Readonly<{ sector: DirectorySector; admin: Administration }>) {
  const [cutting, setCutting] = useState(sector.cutting);
  const [rows, setRows] = useState<Row[]>(sector.parameters.map((p, key) => ({ ...p, key })));
  // Depois da primeira tentativa, a recusa acompanha a lista: marca os repetidos e o nome em branco, e sai quando eles somem.
  const [tried, setTried] = useState(false);
  const repeated = tried ? repeatedNames(rows) : new Set<string>();
  const problems = rows.map((row, index) => nameProblem(row.name, `do parâmetro ${index + 1}`, tried, NAME_MAX));
  const replace = (next: Row) => setRows(rows.map((row) => (row.key === next.key ? next : row)));
  function save(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setTried(true);
    if (problems.some(Boolean) || repeatedNames(rows).size) {
      admin.clearMessage();
      return;
    }
    const parameters = rows.map(({ kind, name }) => ({ kind, name: name.trim() }));
    void admin.submit({ kind: "sectors", mode: "edit", item: { id: sector.id }, data: { cutting, parameters } });
  }
  return (
    <form className="ua-sector-parameters" aria-label={`Parâmetros de ${sector.name}`} onSubmit={save}>
      <label className="ua-sector-office">
        <input type="checkbox" checked={cutting} onChange={(e) => setCutting(e.target.checked)} />
        <span>Setor de corte a laser</span>
      </label>
      {cutting && <CutBlock />}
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
            <input
              aria-label={`Nome do parâmetro ${index + 1}`}
              aria-invalid={!!problems[index] || repeated.has(nameKey(row.name)) || undefined}
              value={row.name}
              onChange={(e) => replace({ ...row, name: e.target.value })}
            />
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
        <button type="submit" className="ua-primary" disabled={admin.busy}>
          Salvar parâmetros
        </button>
      </div>
      {problems.map(
        (problem, index) =>
          problem && (
            <p key={rows[index].key} role="alert" className="ua-field-error">
              {problem}
            </p>
          ),
      )}
      {repeated.size > 0 && (
        <p role="alert" className="ua-hint">
          {REPEATED}
        </p>
      )}
    </form>
  );
}
