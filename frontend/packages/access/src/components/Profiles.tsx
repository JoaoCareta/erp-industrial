import React from "react";
import { scopeLabels, type Directory, type Profile } from "../domain/administration";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { ProfileEditor } from "./ProfileEditor";
import type { Administration } from "./useAdministration";
import { counted } from "@erp/shared/domain/plural";

type ScreenProps = { directory: Directory; admin: Administration };

/** Cartões dos perfis da unidade, com quem usa cada um. */
export function ProfileDirectory({
  directory,
  edit,
  remove,
}: Readonly<{
  directory: Directory;
  edit: (p: Profile) => void;
  remove: (p: Profile) => void;
}>) {
  return (
    <div className="ua-cards">
      {directory.profiles.map((profile) => (
        <section className="ua-card" key={profile.id}>
          <small>{scopeLabels[profile.scope]}</small>
          <h3>{profile.name}</h3>
          {profile.description && <p>{profile.description}</p>}
          <p>
            <small>{profile.members ? counted(profile.members, "pessoa", "pessoas") : "Ninguém usa este perfil"}</small>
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

export function profileScreen({ directory, admin, profile }: ScreenProps & { profile?: Profile }) {
  const { screen, busy, open, submit } = admin;
  const cancel = () => open("profiles");
  const naming = { refused: admin.refusedName === "profiles", edited: () => admin.edited("profiles") };
  if (screen === "newProfile")
    return (
      <ProfileEditor
        key="newProfile"
        directory={directory}
        busy={busy}
        naming={naming}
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
        naming={naming}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "profiles", mode: "edit", item: profile, data })}
      />
    );
  if (screen === "deleteProfile")
    return (
      <DeleteConfirmation
        name={profile.name}
        kind="profiles"
        users={profile.members}
        busy={busy}
        confirm={() => void submit({ kind: "profiles", mode: "delete", item: profile })}
        cancel={cancel}
      />
    );
  return null;
}

export function ProfilesOverview({ directory, admin }: Readonly<ScreenProps>) {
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
