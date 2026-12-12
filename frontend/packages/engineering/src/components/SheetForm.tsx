import React, { useState } from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { SectorCheck } from "./SectorSteps";
import type { Outcome } from "./useRun";

type Props = {
  canPublish: boolean;
  submit: (publish: boolean) => void;
  cancel: () => void;
  /** A confirmação ("Rascunho salvo.") ou a recusa do último envio, logo abaixo dos botões. */
  saved: Outcome;
  children: React.ReactNode;
};

/** O "Setor" da primeira etapa sem setor do formulário, das peças ou do produto. */
const unsectored = (form: HTMLFormElement) =>
  [...form.querySelectorAll<HTMLSelectElement>("select[data-sector]")].find((select) => !select.value);

/**
 * Formulário de uma ficha em edição: os campos dela e os botões de salvar o rascunho, publicar e cancelar. Publicar com etapa
 * sem setor não envia: marca o "Setor" de cada etapa sem ele e põe o foco no primeiro (dia na fábrica, R2-01).
 */
export function SheetForm({ canPublish, submit, cancel, saved, children }: Readonly<Props>) {
  const [publishing, setPublishing] = useState(false);
  return (
    <form
      className="sheet-editor"
      onSubmit={(e) => {
        e.preventDefault();
        const publish = (e.nativeEvent as SubmitEvent).submitter?.getAttribute("value") === "publish";
        setPublishing(publish);
        const missing = publish ? unsectored(e.currentTarget) : undefined;
        if (missing) missing.focus();
        else submit(publish);
      }}
    >
      <SectorCheck.Provider value={publishing}>{children}</SectorCheck.Provider>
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
      {saved.text && <StatusLine refusal={saved.refusal}>{saved.text}</StatusLine>}
    </form>
  );
}
