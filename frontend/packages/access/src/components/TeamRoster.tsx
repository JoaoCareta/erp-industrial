import React, { useState } from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { useRead } from "@erp/shared/reads/useRead";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { usePlantSession } from "@erp/shared/session/PlantSession";
import { accessPaths, type TeamMember } from "../api";
import { initials } from "../domain/initials";
import { counted } from "@erp/shared/domain/plural";
import "../team.css";

type Sector = { id: string; name: string };

/** Pessoas de todos os setores liberados para quem consulta; o setor é só um filtro. Relida ao voltar para a aba. */
export function TeamRoster() {
  const { sectors } = usePlantSession().plant;
  const [id, setId] = useState("");
  if (!sectors.length)
    return (
      <div className="team-query">
        <h2>Nenhum setor liberado para consulta</h2>
      </div>
    );
  const shown = id ? sectors.filter((s) => s.id === id) : sectors;
  return (
    <>
      {sectors.length > 1 && (
        <div className="team-query">
          <label>
            {"Setor"}
            <select value={id} onChange={(e) => setId(e.target.value)}>
              <option value="">Todos os setores</option>
              {sectors.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </select>
          </label>
        </div>
      )}
      {shown.map((sector) => (
        <SectorTeam key={sector.id} sector={sector} />
      ))}
    </>
  );
}

function SectorTeam({ sector }: Readonly<{ sector: Sector }>) {
  const { api } = usePlantSession();
  const { revision } = useLiveRefresh();
  const team = useRead<TeamMember[]>(api, accessPaths.team(sector.id), revision);
  const members = team.value;
  return (
    <section className="team-sector" aria-label={"Equipe de " + sector.name}>
      <h2>Equipe de {sector.name}</h2>
      {members === null && (
        <p className="team-loading">
          <output>Carregando equipe…</output>
        </p>
      )}
      {members === "error" && (
        <div role="alert" className="team-error">
          <p>Não foi possível carregar a equipe.</p>
          <button onClick={team.reload}>Tentar novamente</button>
        </div>
      )}
      {Array.isArray(members) && <Members members={members} />}
    </section>
  );
}

function Members({ members }: Readonly<{ members: TeamMember[] }>) {
  if (!members.length) return <StatusLine>Equipe vazia</StatusLine>;
  return (
    <>
      <p className="team-count">{counted(members.length, "pessoa", "pessoas")}</p>
      <ul className="team-roster" aria-label="Pessoas da equipe">
        {members.map((member) => (
          <li key={member.id}>
            <span className="team-initials" aria-hidden="true">
              {initials(member.name)}
            </span>
            <div>
              <strong>{member.name}</strong>
              <span className="team-role">{member.role ?? "Função não informada"}</span>
            </div>
          </li>
        ))}
      </ul>
    </>
  );
}
