import React, { useState } from "react";
import { toggledIds, type Directory, type Person, type PersonInput } from "../domain/administration";
import { Credentials } from "./Credentials";
import { EditorActions, RefusedReason, type EditorProps, type FieldRefusal } from "./EditorParts";
import { Rules } from "./Rules";
import { counted } from "@erp/shared/domain/plural";
import { formText } from "@erp/shared/ui/forms";
import { goTo } from "@erp/shared/ui/goTo";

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
  refusal,
  change,
}: Readonly<{
  administrator: boolean;
  canDelegate: boolean;
  refusal: FieldRefusal;
  change: (administrator: boolean) => void;
}>) {
  const refused = refusal.fields.includes("administrator");
  const described = [administrator && "ua-admin-help", refused && "ua-admin-refusal"].filter(Boolean).join(" ");
  return (
    <>
      <label>
        {"Tipo de acesso"}
        <select
          disabled={!canDelegate}
          value={administrator ? "admin" : "custom"}
          aria-invalid={refused || undefined}
          aria-describedby={described || undefined}
          onChange={(e) => {
            change(e.target.value === "admin");
            refusal.edited("administrator");
          }}
        >
          <option value="custom">Personalizado</option>
          <option value="admin">Administrador</option>
        </select>
      </label>
      <RefusedReason refusal={refusal} name="administrator" id="ua-admin-refusal" />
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
  refusal,
  onSave,
  onCancel,
}: Readonly<EditorProps<PersonInput> & { person?: Person; refusal: FieldRefusal }>) {
  const [administrator, setAdministrator] = useState(person?.administrator ?? false);
  const [teamIds, setTeamIds] = useState(person?.teamIds ?? []);
  const [rules, setRules] = useState(person?.rules ?? []);
  const [profileId, setProfileId] = useState(profileOf(person));
  const canDelegate = directory.capabilities.includes("people.delegate");
  function submit(e: React.SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    // O navegador confere os campos sem a bolha dele: cada um diz a própria recusa, e o foco vai ao primeiro.
    if (!e.currentTarget.checkValidity()) {
      e.currentTarget.querySelector<HTMLInputElement>("input:invalid")?.focus();
      return;
    }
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
    <form className="ua-form" noValidate onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend tabIndex={-1} ref={goTo}>
          {person ? "Editar usuário" : "Cadastrar usuário"}
        </legend>
        <Credentials person={person} refusal={refusal} />
        <section className="ua-block">
          <AccessType
            administrator={administrator}
            canDelegate={canDelegate}
            refusal={refusal}
            change={setAdministrator}
          />
          {!administrator && <ProfileSelect directory={directory} profileId={profileId} change={setProfileId} />}
          <TeamChecks directory={directory} teamIds={teamIds} change={setTeamIds} />
        </section>
        {!administrator && (
          <details className="ua-block action-disclosure">
            <summary>
              Ajustar acessos deste usuário
              {rules.length > 0 && " · " + counted(rules.length, "ajuste", "ajustes")}
            </summary>
            <Rules directory={directory} rules={rules} teamIds={teamIds} profileId={profileId} change={setRules} />
          </details>
        )}
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label={person ? "Salvar alterações" : "Salvar usuário"} />
    </form>
  );
}
