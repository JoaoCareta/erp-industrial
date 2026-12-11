import React, { useState } from "react";
import {
  grantableModules,
  offeredRights,
  scopeLabels,
  type Profile,
  type ProfileInput,
  type ProfileScope,
} from "../domain/administration";
import { EditorActions, RightsPicker, type EditorProps } from "./EditorParts";
import { formText } from "@erp/shared/ui/forms";
import { counted } from "@erp/shared/domain/plural";

/** Dia na fábrica, A1-09 e A2-15: o que cada alcance oferece e o que fica de fora. */
const scopeHints: Record<ProfileScope, string> = {
  sectors:
    "Num perfil por setor aparecem só Ordens de produção, Kanban, Equipe e Painel do turno, e só o que vale no setor das " +
    "equipes da pessoa. Criar, liberar, conferir, corrigir e encerrar OS pedem um perfil da unidade inteira.",
  unit: "Corrigir conferência e as divergências abertas pedem, na unidade inteira, Consultar, Custos e Pessoas de Ordens de produção.",
};

type Naming = { refused: boolean; edited: () => void };

/** Quantos usam o perfil (a edição vale para todos) e o que o alcance escolhido oferece. */
function ProfileNotes({ users, scope }: Readonly<{ users: number; scope: ProfileScope }>) {
  return (
    <>
      {users > 0 && (
        <p className="ua-hint">
          {counted(users, "pessoa usa", "pessoas usam")} este perfil; as mudanças valem para todas.
        </p>
      )}
      <p className="ua-hint">{scopeHints[scope]}</p>
    </>
  );
}

/** Cria ou edita um perfil; a edição vale na hora para todos que o usam. Só vai ao servidor o que o alcance oferece. */
export function ProfileEditor({
  directory,
  profile,
  busy,
  naming,
  onSave,
  onCancel,
}: Readonly<EditorProps<ProfileInput> & { profile?: Profile; naming: Naming }>) {
  const [rights, setRights] = useState(profile?.rights ?? []);
  const [scope, setScope] = useState<ProfileScope>(profile?.scope ?? "sectors");
  // Dia na fábrica, A1-11: o perfil sem acesso nenhum não serve a ninguém.
  const [empty, setEmpty] = useState(false);
  const modules = grantableModules(directory, scope === "sectors");
  function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const granted = offeredRights(modules, rights);
    setEmpty(!granted.length);
    if (!granted.length) return;
    onSave({
      name: formText(data, "name").trim(),
      description: formText(data, "description").trim(),
      scope,
      rights: granted,
    });
  }
  const change = (next: string[]) => {
    setRights(next);
    setEmpty(false);
  };
  return (
    <form className="ua-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{profile ? "Editar perfil" : "Criar perfil"}</legend>
        <div className="ua-grid">
          <label>
            {"Nome do perfil"}
            <input
              required
              name="name"
              pattern=".*\S.*"
              maxLength={128}
              defaultValue={profile?.name}
              aria-invalid={naming.refused || undefined}
              onChange={naming.edited}
            />
          </label>
          <label>
            {"Onde vale"}
            <select
              required
              name="scope"
              value={scope}
              onChange={(e) => setScope(e.currentTarget.value as ProfileScope)}
            >
              {(Object.keys(scopeLabels) as ProfileScope[]).map((scope) => (
                <option key={scope} value={scope}>
                  {scopeLabels[scope]}
                </option>
              ))}
            </select>
          </label>
          <label>
            {"Descrição"}
            <input name="description" maxLength={255} defaultValue={profile?.description} />
          </label>
        </div>
        <section className="ua-block">
          <h3>Acessos do perfil</h3>
          <ProfileNotes users={profile?.members ?? 0} scope={scope} />
          <RightsPicker modules={modules} rights={rights} change={change} />
          {empty && (
            <p className="ua-field-error" role="alert">
              Marque ao menos um acesso.
            </p>
          )}
        </section>
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label="Salvar perfil" />
    </form>
  );
}
