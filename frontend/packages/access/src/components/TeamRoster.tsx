import React, { useMemo, useState } from "react";
import type { ApiClient } from "@erp/shared/api/http";
import { itemAt } from "@erp/shared/domain/itemAt";
import { counted } from "@erp/shared/domain/plural";
import { stageName } from "@erp/shared/navigation/routes";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useNavigate, usePermission, usePlantSession, type Sector } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Loading } from "@erp/shared/ui/Loading";
import { accessPaths, type TeamMember } from "../api";
import { initials } from "../domain/initials";
import "../team.css";

/** A equipe de um setor; `null`, a leitura dela falhou. */
type SectorTeam = { sector: Sector; members: TeamMember[] | null };

/** Uma leitura só para a tela, na ordem dos setores: a falha de um não esconde os outros nem repete o aviso. */
const everyTeam =
  (api: ApiClient, sectors: Sector[]) =>
  (_path: string, _method?: string, _body?: unknown, signal?: AbortSignal): Promise<SectorTeam["members"][]> =>
    Promise.all(
      sectors.map((sector) =>
        api<TeamMember[]>(accessPaths.team(sector.id), "GET", undefined, signal).catch(() => null),
      ),
    );

/** Pessoas de todos os setores liberados para quem consulta; o setor e o nome filtram. Relida ao voltar para a aba. */
export function TeamRoster() {
  const { api, plant } = usePlantSession();
  const { sectors } = plant;
  const { revision } = useLiveRefresh();
  const read = useMemo(() => everyTeam(api, sectors) as ApiClient, [api, sectors]);
  const path = "sectors/" + sectors.map((sector) => sector.id).join();
  const { value, reload } = useRead<SectorTeam["members"][]>(read, path, revision);
  const { rows, problem } = useRows({ value, reload }, "Não foi possível carregar as pessoas do setor.");
  const [id, setId] = useState("");
  const [search, setSearch] = useState("");
  if (!sectors.length)
    return (
      <div className="team-query">
        <h2>Nenhum setor liberado para consulta</h2>
      </div>
    );
  const every = rows.map((members, i): SectorTeam => ({ sector: itemAt(sectors, i), members }));
  const teams = every.filter(({ sector }) => !id || sector.id === id);
  const failed = teams.filter((team) => !team.members).map(({ sector }) => stageName(sector.name));
  const which = failed.length < teams.length ? ` de ${failed.join(", ")}` : "";
  return (
    <>
      <div className="team-query row pricing-fields">
        {sectors.length > 1 && (
          <label>
            {"Setor"}
            <select value={id} onChange={(e) => setId(e.target.value)}>
              <option value="">Todos os setores</option>
              {sectors.map((s) => (
                <option key={s.id} value={s.id}>
                  {stageName(s.name)}
                </option>
              ))}
            </select>
          </label>
        )}
        <label>
          {"Pessoa"}
          <input
            type="search"
            placeholder="Buscar por nome"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
        <ManageTeams />
      </div>
      {value === null && <Loading>Carregando pessoas…</Loading>}
      {problem}
      {failed.length > 0 && (
        <ReadError retry={reload} message={`Não foi possível carregar as pessoas${which || " do setor"}.`} />
      )}
      {teams.length > failed.length && <Members teams={teams} search={search} />}
    </>
  );
}

/** Quem administra os acessos muda as equipes em Permissões. */
function ManageTeams() {
  const navigate = useNavigate();
  if (!usePermission("access.operations")) return null;
  return (
    <button type="button" onClick={() => navigate({ page: "access", tab: "teams" })}>
      Gerenciar equipes
    </button>
  );
}

const plain = (text: string) =>
  text
    .normalize("NFD")
    .replaceAll(/\p{M}+/gu, "")
    .toLocaleLowerCase("pt-BR");

/** Uma linha por pessoa em cada setor; os setores sem ninguém ficam juntos numa linha só. */
function Members({ teams, search }: Readonly<{ teams: SectorTeam[]; search: string }>) {
  const rows = teams.flatMap(({ sector, members }) => (members ?? []).map((member) => ({ sector, member })));
  if (!rows.length) return <StatusLine>Nenhuma pessoa nos setores</StatusLine>;
  const wanted = plain(search.trim());
  const found = rows.filter(({ member }) => plain(member.name).includes(wanted));
  const empty = teams.filter((team) => team.members?.length === 0).map(({ sector }) => stageName(sector.name));
  return (
    <>
      <p className="team-count">{counted(new Set(found.map(({ member }) => member.id)).size, "pessoa", "pessoas")}</p>
      {found.length > 0 ? (
        <div className="team-roster-table">
          <DataTable
            label="Pessoas do setor"
            columns={["Pessoa", { label: "Função", text: true }, { label: "Setor", text: true }]}
            rows={found.map(({ sector, member }) => ({
              id: sector.id + "|" + member.id,
              cells: [
                <span className="team-person" key="name">
                  <span className="team-initials" aria-hidden="true">
                    {initials(member.name)}
                  </span>
                  <strong>{member.name}</strong>
                </span>,
                member.role ?? "Função não informada",
                stageName(sector.name),
              ],
            }))}
          />
        </div>
      ) : (
        <p>Nenhuma pessoa encontrada.</p>
      )}
      {empty.length > 0 && (
        <p className="team-empty">
          Sem pessoas ({empty.length}): {empty.join(", ")}
        </p>
      )}
    </>
  );
}
