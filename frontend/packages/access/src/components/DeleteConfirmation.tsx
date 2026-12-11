import React from "react";
import { counted } from "@erp/shared/domain/plural";

const consequences = {
  teams:
    "Os integrantes perderão os acessos concedidos por esta equipe. Suas contas e seus registros serão preservados.",
  profiles: "Quem usa este perfil perderá os acessos dele. Suas contas e seus registros serão preservados.",
};

/** Dia na fábrica, A1-18: a exclusão do perfil diz quantas pessoas perdem os acessos dele. */
function profileUsers(users: number) {
  if (!users) return "Ninguém usa este perfil.";
  return (
    counted(users, "pessoa usa", "pessoas usam") +
    " este perfil e " +
    (users === 1 ? "perderá" : "perderão") +
    " os acessos dele."
  );
}

/**
 * Deletion only happens after this explicit confirmation; people keep authorship as "(Removido)". [users] is how many people
 * use the profile.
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
      {kind === "profiles" && <p>{profileUsers(users)}</p>}
      {kind !== "people" && <p>{consequences[kind]}</p>}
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
