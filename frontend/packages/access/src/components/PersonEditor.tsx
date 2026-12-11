import React, { useState } from "react";
import { toggledIds, type Directory, type Person, type PersonInput } from "../domain/administration";
import { EditorActions, PersonField, type EditorProps } from "./EditorParts";
import { Rules } from "./Rules";
import { formText } from "@erp/shared/ui/forms";

function Credentials({ person }: Readonly<{ person?: Person }>) {
  const preserveLogin = person?.login === "";
  return (
    <div className="ua-grid">
      <PersonField
        label="Nome"
        name="name"
        required
        pattern=".*\S.*"
        maxLength={128}
        defaultValue={person?.name}
        error="Informe o nome do usuário."
      />
      <PersonField
        label="Login"
        name="login"
        required={!preserveLogin}
        pattern="\s*[a-z0-9._\-]{3,64}\s*"
        maxLength={64}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.login}
        help={preserveLogin ? "Deixe em branco para manter o login atual." : undefined}
        error="Use no login de 3 a 64 letras minúsculas sem acento, números, ponto, hífen ou sublinhado."
      />
      <PersonField
        label="E-mail"
        name="email"
        type="email"
        maxLength={254}
        autoCapitalize="none"
        spellCheck={false}
        autoComplete="off"
        defaultValue={person?.email}
        help="Opcional. É para ele que vai o link de “Esqueceu sua senha?”; sem e-mail, só um administrador redefine a senha."
        error="Informe um e-mail válido ou deixe em branco."
      />
      <PersonField
        label="Senha temporária"
        name="password"
        type="password"
        autoComplete="new-password"
        required={!person}
        minLength={12}
        maxLength={128}
        help={
          (person ? "Deixe em branco para manter a senha atual. " : "") +
          "Use de 12 a 128 caracteres. O usuário deverá trocar a senha temporária no próximo acesso." +
          (person?.administrator ? " A senha de um administrador só pode ser trocada por ele mesmo." : "")
        }
        error="Informe uma senha temporária de 12 a 128 caracteres."
      />
    </div>
  );
}

function TeamChecks({
  directory,
  teamIds,
  change,
}: Readonly<{
  directory: Directory;
  teamIds: string[];
  change: (ids: string[]) => void;
}>) {
  return (
    <fieldset>
      <legend>Equipes</legend>
      {directory.teams.length ? (
        <div className="ua-checks">
          {directory.teams.map((t) => (
            <label key={t.id}>
              <input
                type="checkbox"
                checked={teamIds.includes(t.id)}
                onChange={() => change(toggledIds(teamIds, t.id))}
              />
              {t.name}
            </label>
          ))}
        </div>
      ) : (
        <p>Nenhuma equipe cadastrada.</p>
      )}
    </fieldset>
  );
}

const profileOf = (person?: Person) => person?.profileId ?? null;

/** O perfil marca de uma vez o que a pessoa pode ver e fazer; a descrição ajuda a escolher. */
function ProfileSelect({
  directory,
  profileId,
  change,
}: Readonly<{
  directory: Directory;
  profileId: string | null;
  change: (id: string | null) => void;
}>) {
  const profile = directory.profiles.find((p) => p.id === profileId);
  return (
    <div>
      <label>
        {"Perfil"}
        <select value={profileId ?? ""} onChange={(e) => change(e.target.value || null)}>
          <option value="">Sem perfil</option>
          {directory.profiles.map((p) => (
            <option key={p.id} value={p.id}>
              {p.name}
            </option>
          ))}
        </select>
      </label>
      {profile && <small className="ua-hint">{profile.description}</small>}
    </div>
  );
}

/** "Tipo de acesso" é o único controle de administrador: a caixa repetida do pé do formulário saiu (dia na fábrica, A1-21). */
function AccessType({
  administrator,
  canDelegate,
  change,
}: Readonly<{ administrator: boolean; canDelegate: boolean; change: (administrator: boolean) => void }>) {
  return (
    <>
      <label>
        {"Tipo de acesso"}
        <select
          disabled={!canDelegate}
          value={administrator ? "admin" : "custom"}
          aria-describedby={administrator ? "ua-admin-help" : undefined}
          onChange={(e) => change(e.target.value === "admin")}
        >
          <option value="custom">Personalizado</option>
          <option value="admin">Administrador</option>
        </select>
      </label>
      {administrator && (
        <small id="ua-admin-help" className="ua-hint">
          Concede acesso total ao ERP e permite nomear outros administradores.
        </small>
      )}
    </>
  );
}

export function PersonEditor({
  directory,
  person,
  busy,
  onSave,
  onCancel,
}: Readonly<EditorProps<PersonInput> & { person?: Person }>) {
  const [administrator, setAdministrator] = useState(person?.administrator ?? false);
  const [teamIds, setTeamIds] = useState(person?.teamIds ?? []);
  const [rules, setRules] = useState(person?.rules ?? []);
  const [profileId, setProfileId] = useState(profileOf(person));
  const canDelegate = directory.capabilities.includes("people.delegate");
  function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const temporaryPassword = formText(data, "password");
    onSave({
      name: formText(data, "name").trim(),
      login: formText(data, "login").trim(),
      email: formText(data, "email").trim(),
      administrator,
      teamIds,
      rules,
      profileId: administrator ? null : profileId,
      ...(temporaryPassword && { temporaryPassword }),
    });
  }
  return (
    <form className="ua-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{person ? "Editar usuário" : "Cadastrar usuário"}</legend>
        <Credentials person={person} />
        <section className="ua-block">
          <AccessType administrator={administrator} canDelegate={canDelegate} change={setAdministrator} />
          {!administrator && <ProfileSelect directory={directory} profileId={profileId} change={setProfileId} />}
          <TeamChecks directory={directory} teamIds={teamIds} change={setTeamIds} />
        </section>
        {!administrator && (
          <Rules directory={directory} rules={rules} teamIds={teamIds} profileId={profileId} change={setRules} />
        )}
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label={person ? "Salvar alterações" : "Salvar usuário"} />
    </form>
  );
}
