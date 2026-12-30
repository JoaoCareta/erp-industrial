import React, { useState } from "react";
import {
  grantableModules,
  offeredRights,
  scopeLabels,
  type Profile,
  type ProfileInput,
  type ProfileScope,
} from "../domain/administration";
import { EditorActions, nameProblem, NameField, RightsPicker, type EditorProps } from "./EditorParts";
import { textLimits } from "@erp/shared/domain/textLimits";
import { formText } from "@erp/shared/ui/forms";
import { goTo } from "@erp/shared/ui/goTo";
import { counted, pluralOf } from "@erp/shared/domain/plural";

/**
 * O que cada alcance oferece e o que fica de fora. A dica da unidade inteira cita as caixas pelo nome que elas têm, e
 * são as que "Corrigir conferência" marca junto.
 */
const scopeHints: Record<ProfileScope, string> = {
  sectors:
    "Num perfil por setor aparecem só Ordens de produção, Kanban, Pessoas, Painel do turno e Produtividade, e só o que " +
    "vale no setor das equipes da pessoa. Criar, liberar, conferir, corrigir e encerrar OS pedem um perfil da unidade inteira.",
  unit:
    "Corrigir conferência e as divergências abertas pedem, na unidade inteira, Consultar, Custos de produção e materiais " +
    "e Nomes dos responsáveis de Ordens de produção: marcar Corrigir conferência marca as três.",
};

const PROFILE = "do perfil";

type Naming = { refused: boolean; edited: () => void };

/** Quantos usam o perfil (a edição vale para todos) e o que o alcance escolhido oferece. */
function ProfileNotes({ users, scope }: Readonly<{ users: number; scope: ProfileScope }>) {
  return (
    <>
      {users > 0 && (
        <p className="ua-hint">
          {counted(users, "pessoa usa", "pessoas usam")} este perfil; as mudanças valem para{" "}
          {pluralOf(users, "ela", "todas")}.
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
  // O perfil sem acesso nenhum não serve a ninguém.
  const [empty, setEmpty] = useState(false);
  const [tried, setTried] = useState(false);
  const modules = grantableModules(directory, scope === "sectors");
  function submit(e: React.SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    setTried(true);
    const granted = offeredRights(modules, rights);
    setEmpty(!granted.length);
    if (nameProblem(formText(data, "name"), PROFILE))
      return e.currentTarget.querySelector<HTMLInputElement>('[name="name"]')?.focus();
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
    <form className="ua-form" noValidate onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend tabIndex={-1} ref={goTo}>
          {profile ? "Editar perfil" : "Criar perfil"}
        </legend>
        <div className="ua-grid">
          <NameField label="Nome do perfil" of={PROFILE} defaultValue={profile?.name} naming={naming} tried={tried} />
          <label>
            {"Onde vale"}
            <select name="scope" value={scope} onChange={(e) => setScope(e.currentTarget.value as ProfileScope)}>
              {(Object.keys(scopeLabels) as ProfileScope[]).map((scope) => (
                <option key={scope} value={scope}>
                  {scopeLabels[scope]}
                </option>
              ))}
            </select>
          </label>
          <label>
            {"Descrição"}
            <input name="description" maxLength={textLimits.description} defaultValue={profile?.description} />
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
