import React, { useState } from "react";
import { parameterKinds, type ParameterKind, type SectorParameter } from "@erp/shared/domain/parameters";
import type { DirectorySector } from "../domain/administration";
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
      <p>
        Calculam o tempo por peça (minutos por corte ÷ 2 × peças por placa), as placas que a OS consome e o Planejamento
        laser. Para tirar, desmarque &quot;Setor de corte a laser&quot;.
      </p>
    </div>
  );
}

/** Os campos que o cartão da etapa do setor mostra na ficha e a marca de corte a laser; grava a lista inteira. */
export function SectorParameters({ sector, admin }: Readonly<{ sector: DirectorySector; admin: Administration }>) {
  const [cutting, setCutting] = useState(sector.cutting);
  const [rows, setRows] = useState<Row[]>(sector.parameters.map((p, key) => ({ ...p, key })));
  const [refusal, setRefusal] = useState("");
  const replace = (next: Row) => setRows(rows.map((row) => (row.key === next.key ? next : row)));
  function save(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const parameters = rows.map(({ kind, name }) => ({ kind, name: name.trim() }));
    const repeated = new Set(parameters.map((p) => nameKey(p.name))).size < parameters.length;
    setRefusal(repeated ? REPEATED : "");
    if (repeated) return;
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
        <span>Tipo</span>
        <span>Nome do parâmetro</span>
        <span />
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
              required
              pattern=".*\S.*"
              maxLength={NAME_MAX}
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
      {refusal && (
        <p role="alert" className="ua-hint">
          {refusal}
        </p>
      )}
    </form>
  );
}
