import React from "react";
import { counted, pluralOf } from "@erp/shared/domain/plural";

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

/**
 * Deletion only happens after this explicit confirmation; people keep authorship as "(Removido)". [users] is how many people
 * use the profile or belong to the team.
 */
export function DeleteConfirmation({
  name,
  kind,
  busy,
  users = 0,
  confirm,
  cancel,
}: Readonly<{
  name: string;
  kind: "people" | "teams" | "profiles";
  busy: boolean;
  users?: number;
  confirm: () => void;
  cancel: () => void;
}>) {
  return (
    <section className="ua-card ua-detail">
      <h2>Excluir {name}?</h2>
      {kind === "people" && (
        <>
          <p>A conta perderá o acesso ao ERP. Seus registros manterão a autoria.</p>
          <div>
            <small>Nome nos registros após excluir</small>
            <p>
              <strong>{name} (Removido)</strong>
            </p>
          </div>
        </>
      )}
      {kind !== "people" && <p>{lost(kind, users)}</p>}
      <div className="ua-tools">
        <button className="ua-danger" disabled={busy} onClick={confirm}>
          Confirmar exclusão
        </button>
        <button disabled={busy} onClick={cancel}>
          Cancelar
        </button>
      </div>
    </section>
  );
}
