import type { InputRefusals } from "../domain/pricing";

/** Leva o foco ao primeiro campo recusado de [form]; [refusals] vem na ordem da tela, pelo `name` do campo. */
export function focusFirst(form: HTMLFormElement, refusals: InputRefusals) {
  const [name] = Object.keys(refusals);
  if (name) form.querySelector<HTMLElement>(`[name="${name}"]`)?.focus();
}
