import React from "react";

/** Deletion only happens after this explicit confirmation; people keep authorship as "(Removido)". */
export function DeleteConfirmation({
  name,
  person,
  busy,
  confirm,
  cancel,
}: Readonly<{
  name: string;
  person: boolean;
  busy: boolean;
  confirm: () => void;
  cancel: () => void;
}>) {
  return (
    <section className="ua-card ua-detail">
      <h2>Excluir {name}?</h2>
      {person ? (
        <>
          <p>A conta perderá o acesso ao ERP. Seus registros manterão a autoria.</p>
          <div>
            <small>Nome nos registros após excluir</small>
            <p>
              <strong>{name} (Removido)</strong>
            </p>
          </div>
        </>
      ) : (
        <p>
          Os integrantes perderão os acessos concedidos por esta equipe. Suas contas e seus registros serão preservados.
        </p>
      )}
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
