import React, { useState } from "react";
import type { Directory } from "../domain/administration";
import type { Administration } from "./useAdministration";
import { counted } from "@erp/shared/domain/plural";

/** Setores da unidade, cadastrados na própria tela de equipes; só sai o setor que nenhuma equipe usa. */
export function SectorManager({ directory, admin }: Readonly<{ directory: Directory; admin: Administration }>) {
  const [name, setName] = useState("");
  const [office, setOffice] = useState(false);
  const writable = directory.capabilities.includes("sectors.write");
  const teams = (sector: string) => directory.teams.filter((t) => t.sectorId === sector).length;
  function create(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    void admin.submit({ kind: "sectors", mode: "create", data: { name: name.trim(), productionStep: !office } });
    setName("");
    setOffice(false);
  }
  return (
    <section className="ua-block">
      <h3>Setores</h3>
      <p className="ua-hint">
        Use o mesmo nome da etapa no roteiro (por exemplo, Pintura). Assim quem trabalha no setor vê e aponta essa
        etapa. Setor administrativo fica marcado como &quot;Não é uma etapa da produção&quot; e não aparece no roteiro.
      </p>
      <ul className="ua-sectors">
        {directory.sectors.map((s) => (
          <li key={s.id}>
            <span>
              {s.name} · {counted(teams(s.id), "equipe", "equipes")}
            </span>
            <label>
              <input
                type="checkbox"
                aria-label={`${s.name} não é uma etapa da produção`}
                checked={!s.productionStep}
                disabled={!writable || admin.busy}
                onChange={(e) =>
                  void admin.submit({
                    kind: "sectors",
                    mode: "edit",
                    item: { id: s.id },
                    data: { productionStep: !e.target.checked },
                  })
                }
              />
              <span aria-hidden="true">Não é uma etapa da produção</span>
            </label>
            {writable && !teams(s.id) && (
              <button
                type="button"
                className="ua-danger"
                disabled={admin.busy}
                aria-label={`Excluir setor ${s.name}`}
                onClick={() => void admin.submit({ kind: "sectors", mode: "delete", item: { id: s.id } })}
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
          <label>
            <input type="checkbox" checked={office} onChange={(e) => setOffice(e.target.checked)} />
            <span>Não é uma etapa da produção</span>
          </label>
          <button type="submit" className="ua-primary" disabled={admin.busy}>
            Cadastrar setor
          </button>
        </form>
      )}
    </section>
  );
}
