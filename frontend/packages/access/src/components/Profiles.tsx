import React, { useState } from "react";
import { goTo } from "@erp/shared/ui/goTo";
import { scopeLabels, type Directory, type Profile } from "../domain/administration";
import { CreateButton } from "./CreateButton";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { ProfileEditor } from "./ProfileEditor";
import type { Administration } from "./useAdministration";
import { counted } from "@erp/shared/domain/plural";

type ScreenProps = { directory: Directory; admin: Administration };

/** Cartões dos perfis da unidade, com quem usa cada um. */
function ProfileDirectory({
  directory,
  admin,
  remove,
}: Readonly<ScreenProps & { remove: (profile: Profile) => void }>) {
  const edit = (profile: Profile) => {
    admin.setProfile(profile.id);
    admin.open("editProfile");
  };
  return (
    <div className="ua-cards">
      {directory.profiles.map((profile) => (
        <section className="ua-card" key={profile.id}>
          <small>{scopeLabels[profile.scope]}</small>
          <h3 tabIndex={-1} ref={admin.arrival.id === profile.id ? goTo : undefined}>
            {profile.name}
          </h3>
          {profile.description && <p>{profile.description}</p>}
          <p>
            <small>{profile.members ? counted(profile.members, "pessoa", "pessoas") : "Ninguém usa este perfil"}</small>
          </p>
          <div className="ua-tools">
            {directory.capabilities.includes("profiles.write") && (
              <button onClick={() => edit(profile)}>Editar perfil</button>
            )}
            {directory.capabilities.includes("profiles.delete") && (
              <button className="danger" disabled={admin.busy} onClick={() => remove(profile)}>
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
  const cancel = () => open("profiles", profile?.id ?? "new");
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
  return null;
}

export function ProfilesOverview({ directory, admin }: Readonly<ScreenProps>) {
  const [removing, setRemoving] = useState<Profile | null>(null);
  return (
    <>
      <div className="page-actions">
        <div>
          <h2>Perfis de acesso</h2>
          <p>O perfil diz o que a pessoa pode ver e fazer; a equipe diz em que setor ela trabalha.</p>
        </div>
        {directory.capabilities.includes("profiles.write") && (
          <CreateButton admin={admin} screen="newProfile">
            Criar perfil
          </CreateButton>
        )}
      </div>
      <ProfileDirectory directory={directory} admin={admin} remove={setRemoving} />
      {removing && (
        <DeleteConfirmation
          name={removing.name}
          kind="profiles"
          users={removing.members}
          confirm={() => void admin.submit({ kind: "profiles", mode: "delete", item: removing })}
          close={() => setRemoving(null)}
        />
      )}
    </>
  );
}
