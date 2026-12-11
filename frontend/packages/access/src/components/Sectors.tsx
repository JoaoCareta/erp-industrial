import React, { useState } from "react";
import type { Directory } from "../domain/administration";
import type { Administration } from "./useAdministration";
import { counted } from "@erp/shared/domain/plural";
import { SectorParameters } from "./SectorParameters";

/**
 * Setores da unidade, cadastrados na própria tela de equipes; só sai o setor que nenhuma equipe usa. O setor da produção
 * abre os parâmetros que o cartão da etapa dele mostra na ficha.
 */
export function SectorManager({ directory, admin }: Readonly<{ directory: Directory; admin: Administration }>) {
  const [name, setName] = useState("");
  const [office, setOffice] = useState(false);
  const [opened, setOpened] = useState("");
  const writable = directory.capabilities.includes("sectors.write");
  const teams = (sector: string) => directory.teams.filter((t) => t.sectorId === sector).length;
  async function create(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    // A recusa mantém o nome para corrigir ou reenviar com a mesma chave.
    if (
      !(await admin.submit({ kind: "sectors", mode: "create", data: { name: name.trim(), productionStep: !office } }))
    )
      return;
    setName("");
    setOffice(false);
  }
  return (
    <section className="ua-block">
      <h3>Setores</h3>
      <p className="ua-hint">
        Use o mesmo nome da etapa no roteiro (por exemplo, Pintura). Assim quem trabalha no setor vê e aponta essa
        etapa. Os parâmetros cadastrados no setor aparecem no cartão da etapa, na ficha da Engenharia. Setor
        administrativo fica marcado como &quot;Não é uma etapa da produção&quot; e não aparece no roteiro.
      </p>
      <ul className="ua-sectors">
        {directory.sectors.map((s) => (
          <li key={s.id}>
            <span>
              {s.name} · {counted(teams(s.id), "equipe", "equipes")}
            </span>
            <label className="ua-sector-office">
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
            {writable && s.productionStep ? (
              <button
                type="button"
                aria-label={`Parâmetros de ${s.name}`}
                aria-expanded={opened === s.id}
                onClick={() => setOpened(opened === s.id ? "" : s.id)}
              >
                Parâmetros ({s.parameters.length}) {opened === s.id ? "▴" : "▾"}
              </button>
            ) : (
              <span />
            )}
            {writable && !teams(s.id) ? (
              <button
                type="button"
                className="ua-danger"
                disabled={admin.busy}
                aria-label={`Excluir setor ${s.name}`}
                onClick={() => void admin.submit({ kind: "sectors", mode: "delete", item: { id: s.id } })}
              >
                Excluir
              </button>
            ) : (
              <span />
            )}
            {opened === s.id && s.productionStep && (
              <SectorParameters key={JSON.stringify([s.cutting, s.parameters])} sector={s} admin={admin} />
            )}
          </li>
        ))}
      </ul>
      {!directory.sectors.length && <p>Nenhum setor cadastrado. Cadastre o setor antes de criar a equipe.</p>}
      {writable && (
        <form className="ua-new-sector" onSubmit={(e) => void create(e)}>
          <label>
            <span>Novo setor</span>
            {/* Revalidação R3AN03: travado durante o envio, como os outros comandos; o nome não muda até a resposta. */}
            <input
              required
              pattern=".*\S.*"
              maxLength={128}
              value={name}
              disabled={admin.busy}
              aria-invalid={admin.refusedName === "sectors" || undefined}
              onChange={(e) => {
                setName(e.target.value);
                admin.edited("sectors");
              }}
            />
          </label>
          <label className="ua-sector-office">
            <input
              type="checkbox"
              checked={office}
              disabled={admin.busy}
              onChange={(e) => setOffice(e.target.checked)}
            />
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
