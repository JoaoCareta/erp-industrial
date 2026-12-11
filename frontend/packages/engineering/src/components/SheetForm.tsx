import React from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Props = {
  canPublish: boolean;
  submit: (publish: boolean) => void;
  cancel: () => void;
  /** A confirmação do último envio ("Rascunho salvo."), logo abaixo dos botões. */
  saved?: string;
  children: React.ReactNode;
};

/** Formulário de uma ficha em edição: os campos dela e os botões de salvar o rascunho, publicar e cancelar. */
export function SheetForm({ canPublish, submit, cancel, saved, children }: Readonly<Props>) {
  return (
    <form
      className="sheet-editor"
      onSubmit={(e) => {
        e.preventDefault();
        submit((e.nativeEvent as SubmitEvent).submitter?.getAttribute("value") === "publish");
      }}
    >
      {children}
      <div className="row">
        <button type="submit" value="save">
          Salvar rascunho
        </button>
        {canPublish && (
          <button type="submit" value="publish">
            Publicar ficha
          </button>
        )}
        <button type="button" onClick={cancel}>
          Cancelar edição
        </button>
      </div>
      {saved && <StatusLine>{saved}</StatusLine>}
    </form>
  );
}
