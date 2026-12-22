import { useEffect, useRef } from "react";

/**
 * O botão que envia fica desabilitado enquanto grava, e o navegador larga o foco no alto da página. Terminado o envio, o foco volta ao
 * botão, sem rolar, a menos que a pessoa ou a tela já o tenha levado a outro lugar.
 */
export function useKeptFocus(busy: boolean) {
  const button = useRef<HTMLButtonElement>(null);
  const sent = useRef(false);
  useEffect(() => {
    if (sent.current && !busy && document.activeElement === document.body)
      button.current?.focus({ preventScroll: true });
    sent.current = busy;
  }, [busy]);
  return button;
}
