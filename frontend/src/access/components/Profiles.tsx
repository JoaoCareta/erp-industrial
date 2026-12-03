import React, { useState } from "react";
import {
  profileMembers,
  scopeLabels,
  type Directory,
  type Profile,
  type ProfileInput,
  type ProfileScope,
} from "../domain/administration";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { EditorActions, RightsPicker, type EditorProps } from "./EditorParts";
import type { Administration } from "./useAdministration";
import { counted } from "../../shared/domain/plural";

type ScreenProps = { directory: Directory; admin: Administration };

/** Cartões dos perfis da unidade, com quem usa cada um. */
export function ProfileDirectory({
  directory,
  edit,
  remove,
}: {
  directory: Directory;
  edit: (p: Profile) => void;
  remove: (p: Profile) => void;
}) {
  return (
    <div className="ua-cards">
      {directory.profiles.map((profile) => (
        <section className="ua-card" key={profile.id}>
          <small>{scopeLabels[profile.scope]}</small>
          <h3>{profile.name}</h3>
          {profile.description && <p>{profile.description}</p>}
          <p>
            <small>
              {profileMembers(directory, profile.id)
                .map((p) => p.name)
                .join(", ") || "Ninguém usa este perfil"}
            </small>
          </p>
          <div className="ua-tools">
            {directory.capabilities.includes("profiles.write") && (
              <button onClick={() => edit(profile)}>Editar perfil</button>
            )}
            {directory.capabilities.includes("profiles.delete") && (
              <button className="ua-danger" onClick={() => remove(profile)}>
                Excluir perfil
              </button>
            )}
          </div>
        </section>
      ))}
      {!directory.profiles.length && <p>Nenhum perfil cadastrado.</p>}
    </div>
  );
}

/** Cria ou edita um perfil; a edição vale na hora para todos que o usam. */
export function ProfileEditor({
  directory,
  profile,
  busy,
  onSave,
  onCancel,
}: EditorProps<ProfileInput> & { profile?: Profile }) {
  const [rights, setRights] = useState(profile?.rights ?? []);
  const users = profile ? profileMembers(directory, profile.id).length : 0;
  function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    onSave({
      name: String(data.get("name")).trim(),
      description: String(data.get("description")).trim(),
      scope: String(data.get("scope")) as ProfileScope,
      rights,
    });
  }
  return (
    <form className="ua-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{profile ? "Editar perfil" : "Criar perfil"}</legend>
        <div className="ua-grid">
          <label>
            Nome do perfil
            <input required name="name" pattern=".*\S.*" maxLength={64} defaultValue={profile?.name} />
          </label>
          <label>
            Onde vale
            <select required name="scope" defaultValue={profile?.scope ?? "sectors"}>
              {(Object.keys(scopeLabels) as ProfileScope[]).map((scope) => (
                <option key={scope} value={scope}>
                  {scopeLabels[scope]}
                </option>
              ))}
            </select>
          </label>
          <label>
            Descrição
            <input name="description" maxLength={255} defaultValue={profile?.description} />
          </label>
        </div>
        <section className="ua-block">
          <h3>Acessos do perfil</h3>
          {users > 0 && (
            <p className="ua-hint">
              {counted(users, "pessoa usa", "pessoas usam")} este perfil; as mudanças valem para todas.
            </p>
          )}
          <RightsPicker directory={directory} rights={rights} change={setRights} />
        </section>
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label="Salvar perfil" />
    </form>
  );
}

export function profileScreen({ directory, admin, profile }: ScreenProps & { profile?: Profile }) {
  const { screen, busy, open, submit } = admin;
  const cancel = () => open("profiles");
  if (screen === "newProfile")
    return (
      <ProfileEditor
        key="newProfile"
        directory={directory}
        busy={busy}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "profiles", mode: "create", data })}
      />
    );
  if (!profile) return null;
  if (screen === "editProfile")
    return (
      <ProfileEditor
        key={profile.id}
        directory={directory}
        profile={profile}
        busy={busy}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "profiles", mode: "edit", item: profile, data })}
      />
    );
  if (screen === "deleteProfile")
    return (
      <DeleteConfirmation
        name={profile.name}
        person={false}
        busy={busy}
        confirm={() => void submit({ kind: "profiles", mode: "delete", item: profile })}
        cancel={cancel}
      />
    );
  return null;
}

export function ProfilesOverview({ directory, admin }: ScreenProps) {
  const pick = (next: "editProfile" | "deleteProfile") => (profile: Profile) => {
    admin.setProfile(profile.id);
    admin.open(next);
  };
  return (
    <>
      <div className="ua-heading">
        <div>
          <h2>Perfis de acesso</h2>
          <p>O perfil diz o que a pessoa pode ver e fazer; a equipe diz em que setor ela trabalha.</p>
        </div>
        <div className="ua-tools">
          <button onClick={() => admin.open("people")}>Voltar às pessoas</button>
          {directory.capabilities.includes("profiles.write") && (
            <button className="ua-primary" onClick={() => admin.open("newProfile")}>
              Criar perfil
            </button>
          )}
        </div>
      </div>
      <ProfileDirectory directory={directory} edit={pick("editProfile")} remove={pick("deleteProfile")} />
    </>
  );
}
