import React from "react";
import { counted, pluralOf } from "@erp/shared/domain/plural";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

type Kind = "people" | "teams" | "profiles";

const nouns: Record<Kind, string> = { people: "usuário", teams: "equipe", profiles: "perfil" };

/**
 * Dia na fábrica, A1-18 e R1-12: quantos perdem os acessos do perfil ou da equipe, no número certo; sem ninguém, só isso.
 */
function lost(kind: "teams" | "profiles", users: number) {
  if (!users) return kind === "profiles" ? "Ninguém usa este perfil." : "Ninguém está nesta equipe.";
  const who =
    kind === "profiles"
      ? counted(users, "pessoa usa", "pessoas usam") + " este perfil e " + pluralOf(users, "perderá", "perderão")
      : counted(users, "integrante perderá", "integrantes perderão");
  const kept = pluralOf(
    users,
    "Sua conta e seus registros serão preservados.",
    "Suas contas e seus registros serão preservados.",
  );
  return `${who} os acessos ${kind === "profiles" ? "dele" : "concedidos por esta equipe"}. ${kept}`;
}

/** A exclusão só sai depois desta janela. [users]: quantos usam o perfil ou estão na equipe. */
export function DeleteConfirmation({
  name,
  kind,
  users = 0,
  confirm,
  close,
}: Readonly<{ name: string; kind: Kind; users?: number; confirm: () => void; close: () => void }>) {
  return (
    <ConfirmDialog
      danger
      title={`Excluir ${name}?`}
      confirm={"Excluir " + nouns[kind]}
      cancel={"Manter " + nouns[kind]}
      onConfirm={confirm}
      close={close}
    >
      {kind === "people"
        ? `A conta perde o acesso ao ERP. O que a pessoa registrou continua, com o nome “${name} (Removido)”.`
        : lost(kind, users)}
    </ConfirmDialog>
  );
}
