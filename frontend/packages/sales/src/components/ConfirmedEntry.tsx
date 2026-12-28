import React, { useRef, useState, type ReactNode } from "react";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

type Props = {
  /** Se este envio pede a janela; sem ela, todos pedem. */
  when?: (form: HTMLFormElement) => boolean;
  title: string;
  /** O que o envio faz, dito na janela. */
  effect: ReactNode;
  confirm: string;
  cancel: string;
  /** Cancela ou estorna: o botão do formulário e o da janela ficam vermelhos. */
  danger?: boolean;
  children: ReactNode;
};

/** O formulário [children] que só é enviado depois de confirmado numa janela; desistir não envia e mantém o que foi digitado. */
export function ConfirmedEntry({ when, effect, children, ...dialog }: Readonly<Props>) {
  const [form, setForm] = useState<HTMLFormElement | null>(null);
  const confirmed = useRef(false);
  const intercept = (e: React.SubmitEvent) => {
    const target = e.target as HTMLFormElement;
    if (confirmed.current || when?.(target) === false) {
      confirmed.current = false;
      return;
    }
    e.preventDefault();
    e.stopPropagation();
    setForm(target);
  };
  return (
    <>
      <div className={dialog.danger ? "sale-danger" : undefined} onSubmitCapture={intercept}>
        {children}
      </div>
      {form && (
        <ConfirmDialog
          {...dialog}
          onConfirm={() => {
            confirmed.current = true;
            form.requestSubmit();
          }}
          close={() => setForm(null)}
        >
          {effect}
        </ConfirmDialog>
      )}
    </>
  );
}
