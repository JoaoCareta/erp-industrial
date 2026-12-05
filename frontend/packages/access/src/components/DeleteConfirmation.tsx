import React from "react";

const consequences = {
  teams:
    "Os integrantes perderão os acessos concedidos por esta equipe. Suas contas e seus registros serão preservados.",
  profiles: "Quem usa este perfil perderá os acessos dele. Suas contas e seus registros serão preservados.",
};

/** Deletion only happens after this explicit confirmation; people keep authorship as "(Removido)". */
export function DeleteConfirmation({
  name,
  kind,
  busy,
  confirm,
  cancel,
}: Readonly<{
  name: string;
  kind: "people" | "teams" | "profiles";
  busy: boolean;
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
