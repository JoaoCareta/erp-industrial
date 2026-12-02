import React, { useState } from "react";
import type { Directory } from "../domain/administration";
import type { Administration } from "./useAdministration";
import { counted } from "../../shared/domain/plural";

/** Setores da unidade, cadastrados na própria tela de equipes; só sai o setor que nenhuma equipe usa. */
export function SectorManager({ directory, admin }: Readonly<{ directory: Directory; admin: Administration }>) {
  const [name, setName] = useState("");
  const writable = directory.capabilities.includes("sectors.write");
  const teams = (sector: string) => directory.teams.filter((t) => t.sectorId === sector).length;
  function create(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    void admin.submit({ kind: "sectors", mode: "create", data: { name: name.trim() } });
    setName("");
  }
  return (
    <section className="ua-block">
      <h3>Setores</h3>
      <p className="ua-hint">
        Use o mesmo nome da etapa no roteiro (por exemplo, Pintura). Assim quem trabalha no setor vê e aponta essa
        etapa.
      </p>
      <ul className="ua-sectors">
        {directory.sectors.map((s) => (
          <li key={s.id}>
            <span>
              {s.name} · {counted(teams(s.id), "equipe", "equipes")}
            </span>
            {writable && !teams(s.id) && (
              <button
                type="button"
                className="ua-danger"
                disabled={admin.busy}
                aria-label={`Excluir setor ${s.name}`}
                onClick={() => void admin.submit({ kind: "sectors", mode: "delete", item: { id: s.id, revision: 0 } })}
              >
                Excluir
              </button>
            )}
          </li>
        ))}
      </ul>
      {!directory.sectors.length && <p>Nenhum setor cadastrado. Cadastre o setor antes de criar a equipe.</p>}
      {writable && (
        <form className="ua-new-sector" onSubmit={create}>
          <label>
            <span>Novo setor</span>
            <input required pattern=".*\S.*" maxLength={128} value={name} onChange={(e) => setName(e.target.value)} />
          </label>
          <button type="submit" className="ua-primary" disabled={admin.busy}>
            Cadastrar setor
          </button>
        </form>
      )}
    </section>
  );
}
