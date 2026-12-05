import React, { type ReactNode, useEffect, useId, useRef } from "react";

type Props = {
  title: string;
  children: ReactNode;
  /** Rótulo do botão que confirma; o outro botão, Esc e o fechar da janela desistem. */
  confirm: string;
  cancel: string;
  onConfirm: () => void;
  close: () => void;
};

/** Janela modal que pede confirmação antes de uma ação que descarta ou apaga dados. */
export function ConfirmDialog({ title, children, confirm, cancel, onConfirm, close }: Readonly<Props>) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  // O modo estrito roda o efeito duas vezes; abrir uma janela já aberta é erro.
  useEffect(() => {
    if (!ref.current?.open) ref.current?.showModal();
  }, []);
  return (
    <dialog ref={ref} className="confirm-dialog" aria-labelledby={titleId} onClose={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          // No React o envio subiria pela árvore até um formulário da tela, que gravaria os campos.
          e.stopPropagation();
          ref.current?.close();
          onConfirm();
        }}
      >
        <h3 id={titleId}>{title}</h3>
        <p>{children}</p>
        <button type="submit">{confirm}</button>
        <button type="button" onClick={() => ref.current?.close()}>
          {cancel}
        </button>
      </form>
    </dialog>
  );
}
