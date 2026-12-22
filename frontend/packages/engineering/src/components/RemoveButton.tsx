import React, { useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

type Props = {
  /** O texto do botão; [name] o completa para o leitor de tela, como "Remover peça". */
  label: string;
  name?: string;
  className?: string;
  disabled?: boolean;
  /** A janela: a pergunta, o botão que confirma, o que desiste e o efeito ([children]). */
  title: string;
  confirm: string;
  cancel: string;
  children: ReactNode;
  /** Nada preenchido a perder: tira direto, sem perguntar. */
  blank?: boolean;
  remove: () => void;
};

/** Excluir ou remover na Engenharia: o botão vermelho e a janela que diz o efeito antes. */
export function RemoveButton(props: Readonly<Props>) {
  const { label, name, className = "", disabled, blank = false, children, remove, ...dialog } = props;
  const [confirming, setConfirming] = useState(false);
  return (
    <>
      <button
        type="button"
        className={("danger " + className).trim()}
        aria-label={name}
        disabled={disabled}
        onClick={() => (blank ? remove() : setConfirming(true))}
      >
        {label}
      </button>
      {/* Fora do formulário da tela: formulário dentro de formulário não vale em HTML. */}
      {confirming &&
        createPortal(
          <ConfirmDialog danger {...dialog} onConfirm={remove} close={() => setConfirming(false)}>
            {children}
          </ConfirmDialog>,
          document.body,
        )}
    </>
  );
}
