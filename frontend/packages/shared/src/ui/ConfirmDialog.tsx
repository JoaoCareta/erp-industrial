import React, { type ReactNode, useEffect, useId, useRef } from "react";
import { createPortal } from "react-dom";

type Props = {
  title: string;
  children: ReactNode;
  /** Rótulo do botão que confirma; o outro botão, Esc e o fechar da janela desistem. */
  confirm: string;
  cancel: string;
  /** Apaga ou estorna: o botão fica vermelho, e a janela abre com o foco no outro, para um Enter distraído não confirmar. */
  danger?: boolean;
  onConfirm: () => void;
  close: () => void;
};

/**
 * Janela modal que pede confirmação antes de uma ação que descarta ou apaga dados. Fica no corpo da página, e não dentro da linha
 * da tabela que a abre: lá ela herdaria o alinhamento, o riscado e o botão em forma de link da tabela.
 */
export function ConfirmDialog({ title, children, confirm, cancel, danger = false, onConfirm, close }: Readonly<Props>) {
  const ref = useRef<HTMLDialogElement>(null);
  const keep = useRef<HTMLButtonElement>(null);
  const titleId = useId();
  // O modo estrito roda o efeito duas vezes; abrir uma janela já aberta é erro.
  useEffect(() => {
    if (!ref.current?.open) ref.current?.showModal();
    if (danger) keep.current?.focus();
  }, [danger]);
  return createPortal(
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
        <button type="submit" className={danger ? "danger" : undefined}>
          {confirm}
        </button>
        <button ref={keep} type="button" onClick={() => ref.current?.close()}>
          {cancel}
        </button>
      </form>
    </dialog>,
    document.body,
  );
}
