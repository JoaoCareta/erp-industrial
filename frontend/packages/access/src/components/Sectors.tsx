import React, { useState } from "react";
import { counted } from "@erp/shared/domain/plural";
import { stageName } from "@erp/shared/navigation/routes";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import type { Directory, DirectorySector } from "../domain/administration";
import { NewSector } from "./NewSector";
import { SectorParameters } from "./SectorParameters";
import type { Administration } from "./useAdministration";

/** O setor a excluir ([remove]) ou a tirar das etapas da produção (ou devolver a elas), à espera da confirmação. */
type Asking = { sector: DirectorySector; remove: boolean };

/** O que a confirmação diz: a exclusão, ou o efeito da marca no roteiro da Engenharia, nos dois sentidos. */
function question({ sector, remove }: Asking) {
  const name = stageName(sector.name);
  if (remove)
    return {
      title: `Excluir o setor ${name}?`,
      text: `${name} será excluído da unidade. Na Engenharia, a etapa que usa este setor passa a aparecer fora da lista.`,
      confirm: "Excluir setor",
      cancel: "Manter setor",
    };
  if (sector.productionStep)
    return {
      title: `Tirar ${name} das etapas da produção?`,
      text: `${name} deixa de aparecer no Setor das etapas do roteiro da Engenharia. Os parâmetros dele ficam guardados e voltam se ele voltar a ser etapa.`,
      confirm: "Tirar das etapas",
      cancel: "Manter como etapa",
    };
  return {
    title: `Voltar ${name} às etapas da produção?`,
    text: `${name} volta ao Setor das etapas do roteiro da Engenharia, com os parâmetros que tinha.`,
    confirm: "Voltar às etapas",
    cancel: "Manter fora das etapas",
  };
}

/** Grava a exclusão ou a marca só depois do "sim": um clique errado não tira uma etapa da fábrica. */
function SectorConfirmation({
  asking,
  admin,
  close,
}: Readonly<{ asking: Asking; admin: Administration; close: () => void }>) {
  const { title, text, confirm, cancel } = question(asking);
  const { id, revision, productionStep } = asking.sector;
  const command = () =>
    asking.remove
      ? admin.submit({ kind: "sectors", mode: "delete", item: { id } })
      : admin.submit({
          kind: "sectors",
          mode: "edit",
          item: { id, revision },
          data: { productionStep: !productionStep },
        });
  return (
    <ConfirmDialog
      danger={asking.remove}
      title={title}
      confirm={confirm}
      cancel={cancel}
      onConfirm={() => void command()}
      close={close}
    >
      {text}
    </ConfirmDialog>
  );
}

/** Por que o setor não pode ser excluído, ou vazio quando nada o usa. */
function inUse({ id, usage }: DirectorySector, directory: Directory) {
  const teams = usage?.teams ?? directory.teams.filter((team) => team.sectorId === id).length;
  const uses = [
    teams > 0 && counted(teams, "equipe", "equipes"),
    !!usage?.people && counted(usage.people, "acesso ajustado", "acessos ajustados"),
    !!usage?.links && counted(usage.links, "vínculo antigo", "vínculos antigos"),
  ].filter(Boolean);
  return uses.length ? "Em uso em " + uses.join(", ") : "";
}

/**
 * Setores da unidade, cadastrados na própria tela de equipes; só sai o setor que nenhuma equipe usa. O setor da produção
 * abre os parâmetros que o cartão da etapa dele mostra na ficha.
 */
export function SectorManager({ directory, admin }: Readonly<{ directory: Directory; admin: Administration }>) {
  const [opened, setOpened] = useState("");
  const [asking, setAsking] = useState<Asking | null>(null);
  const writable = directory.capabilities.includes("sectors.write");
  return (
    <section className="ua-block">
      <h3>Setores</h3>
      <p className="ua-hint">
        Use o mesmo nome da etapa no roteiro (por exemplo, Pintura). Assim quem trabalha no setor vê e aponta essa
        etapa. Os parâmetros cadastrados no setor aparecem no cartão da etapa, na ficha da Engenharia. Setor
        administrativo fica desmarcado em &quot;É etapa da produção&quot; e não aparece no roteiro.
      </p>
      <ul className="ua-sectors">
        {directory.sectors.map((s) => (
          <li key={s.id}>
            <span>{stageName(s.name)}</span>
            <label className="ua-sector-office">
              <input
                type="checkbox"
                aria-label={`${stageName(s.name)} é etapa da produção`}
                checked={s.productionStep}
                disabled={!writable || admin.busy}
                onChange={() => setAsking({ sector: s, remove: false })}
              />
              <span aria-hidden="true">É etapa da produção</span>
            </label>
            {writable && s.productionStep ? (
              <button
                type="button"
                aria-label={`Parâmetros de ${stageName(s.name)}`}
                aria-expanded={opened === s.id}
                onClick={() => setOpened(opened === s.id ? "" : s.id)}
              >
                Parâmetros ({s.parameters.length}) {opened === s.id ? "▴" : "▾"}
              </button>
            ) : (
              <span />
            )}
            {writable && !inUse(s, directory) ? (
              <button
                type="button"
                className="danger"
                disabled={admin.busy}
                aria-label={`Excluir setor ${stageName(s.name)}`}
                onClick={() => setAsking({ sector: s, remove: true })}
              >
                Excluir
              </button>
            ) : (
              <small>{inUse(s, directory)}</small>
            )}
            {opened === s.id && s.productionStep && (
              <SectorParameters key={JSON.stringify(s.parameters)} sector={s} admin={admin} />
            )}
          </li>
        ))}
      </ul>
      {!directory.sectors.length && <p>Nenhum setor cadastrado. Cadastre o setor antes de criar a equipe.</p>}
      {writable && <NewSector admin={admin} />}
      {asking && <SectorConfirmation asking={asking} admin={admin} close={() => setAsking(null)} />}
    </section>
  );
}
