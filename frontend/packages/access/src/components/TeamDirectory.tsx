import React, { useState } from "react";
import { stageName } from "@erp/shared/navigation/routes";
import { goTo } from "@erp/shared/ui/goTo";
import { type Directory, type Team } from "../domain/administration";
import { scheduleSummary } from "../domain/schedule";
import { counted } from "@erp/shared/domain/plural";
import { CreateButton } from "./CreateButton";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { SectorManager } from "./Sectors";
import type { Administration } from "./useAdministration";

/** Quem está na equipe, em ordem de nome: o cartão diz quem trabalha nela sem abrir "Editar equipe". */
const members = (team: Team) => [...team.memberNames].sort((a, b) => a.localeCompare(b, "pt-BR")).join(", ");

type ScreenProps = { directory: Directory; admin: Administration };

function TeamDirectory({ directory, admin, remove }: Readonly<ScreenProps & { remove: (team: Team) => void }>) {
  const edit = (team: Team) => {
    admin.setTeam(team.id);
    admin.open("editTeam");
  };
  return (
    <div className="ua-cards">
      {directory.teams.map((team) => (
        <section className="ua-card" key={team.id}>
          <small>{stageName(directory.sectors.find((s) => s.id === team.sectorId)?.name ?? "")}</small>
          <h3 tabIndex={-1} ref={admin.arrival.id === team.id ? goTo : undefined}>
            {team.name}
          </h3>
          <p>
            {team.memberIds.length
              ? `${counted(team.memberIds.length, "pessoa", "pessoas")}: ${members(team)}`
              : "Sem integrantes"}
          </p>
          {scheduleSummary(team.schedule).map((line) => (
            <p key={line} className="ua-hours">
              {line}
            </p>
          ))}
          <div className="ua-tools">
            {directory.capabilities.includes("teams.write") && (
              <button onClick={() => edit(team)}>Editar equipe</button>
            )}
            {directory.capabilities.includes("teams.delete") && (
              <button className="danger" disabled={admin.busy} onClick={() => remove(team)}>
                Excluir equipe
              </button>
            )}
          </div>
        </section>
      ))}
      {!directory.teams.length && <p>Nenhuma equipe cadastrada.</p>}
    </div>
  );
}

export function TeamsOverview({ directory, admin }: Readonly<ScreenProps>) {
  const [removing, setRemoving] = useState<Team | null>(null);
  return (
    <>
      <div className="page-actions">
        <h2>Equipes da unidade</h2>
        {directory.capabilities.includes("teams.write") && (
          <CreateButton admin={admin} screen="newTeam">
            Criar equipe
          </CreateButton>
        )}
      </div>
      <TeamDirectory directory={directory} admin={admin} remove={setRemoving} />
      {removing && (
        <DeleteConfirmation
          name={removing.name}
          kind="teams"
          users={removing.memberIds.length}
          confirm={() => void admin.submit({ kind: "teams", mode: "delete", item: removing })}
          close={() => setRemoving(null)}
        />
      )}
      <SectorManager directory={directory} admin={admin} />
    </>
  );
}
