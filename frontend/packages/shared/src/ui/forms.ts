import type { SyntheticEvent } from "react";

/** Texto de um campo do formulário. Campo ausente (ou arquivo) vira texto vazio, nunca `[object File]`. */
export function formText(data: FormData, name: string): string {
  const value = data.get(name);
  return typeof value === "string" ? value : "";
}

/** `ref` que foca o campo quando ele aparece. Referência estável: o React só chama na montagem. */
export function focusOnMount(element: HTMLElement | null) {
  element?.focus();
}

/**
 * A tela já mostra a frase deste campo ([refused]): o navegador não abre a bolha dele por cima. O `min`/`max` do campo fica
 * para ajudar a seta; a frase é da tela (ADR 0019).
 */
export const quiet = (refused: boolean) => (e: SyntheticEvent<HTMLInputElement>) => {
  if (!refused) return;
  e.preventDefault();
  e.currentTarget.focus();
};
