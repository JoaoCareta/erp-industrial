import React, { useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { useLiveRefresh } from "../../shared/reads/useLiveRefresh";
import { usePlantSession } from "../../shared/session/PlantSession";
import { accessPaths, type TeamMember } from "../api";
import { initials } from "../domain/initials";

/** Equipe de um setor liberado para a pessoa. Relida ao voltar para a aba do posto. */
export function TeamRoster() {
  const { api, plant } = usePlantSession();
  const { sectors } = plant;
  const [id, select] = useState(sectors.length === 1 ? sectors[0].id : "");
  const { revision } = useLiveRefresh();
  const team = useRead<TeamMember[]>(api, id ? accessPaths.team(id) : null, revision);
  const members = team.value;
  return (
    <>
      <div className="team-query">
        {sectors.length > 1 ? (
          <label>
            Setor
            <select value={id} onChange={(e) => select(e.target.value)}>
              <option value="" disabled>
                Escolha um setor
              </option>
              {sectors.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </select>
          </label>
        ) : (
          <h2>{sectors.length ? "Equipe de " + sectors[0].name : "Nenhum setor liberado para consulta"}</h2>
        )}
      </div>
      {id && members === null && (
        <p role="status" className="team-loading">
          Carregando equipe…
        </p>
      )}
      {members === "error" && (
        <div role="alert" className="team-error">
          <p>Não foi possível carregar a equipe.</p>
          <button onClick={team.reload}>Tentar novamente</button>
        </div>
      )}
      {Array.isArray(members) && <Members members={members} />}
    </>
  );
}

function Members({ members }: { members: TeamMember[] }) {
  if (!members.length) return <p role="status">Equipe vazia</p>;
  return (
    <>
      <p className="team-count">
        {members.length} {members.length === 1 ? "pessoa" : "pessoas"}
      </p>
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
