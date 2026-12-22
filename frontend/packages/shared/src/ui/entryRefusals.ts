import {
  boundsRefusal,
  decimalRefusal,
  textRefusal,
  type Check,
  type EntryField,
  type EntryRefusal,
  type Raw,
} from "./entryValues";

type Control = HTMLInputElement | HTMLSelectElement;
const isControl = (el: unknown): el is Control => el instanceof HTMLInputElement || el instanceof HTMLSelectElement;
const attr = (control: Element, name: string) => control.getAttribute(name) ?? undefined;

/** O que o navegador barraria em [field]; lê `validity`, porque `checkValidity` dispara outro `invalid`. */
function native(form: HTMLFormElement, field: EntryField): EntryRefusal | null {
  const control = form.elements.namedItem(field.name);
  if (!isControl(control) || control.validity.valid) return null;
  return boundsRefusal(field, control.validity, attr(control, "min"), attr(control, "max"));
}

/**
 * As recusas de todos os campos de uma vez, na ordem da tela, uma por campo. A da tela ([check], o decimal, o texto) diz o
 * porquê e vem antes da do navegador (`required`, `min`, `max`) no mesmo campo.
 */
export function entryRefusals(form: HTMLFormElement, fields: EntryField[], values: Raw, check?: Check): EntryRefusal[] {
  const own = check?.(values);
  return fields.flatMap(
    (field) =>
      (own?.name === field.name ? own : null) ??
      decimalRefusal([field], values) ??
      textRefusal([field], values) ??
      native(form, field) ??
      [],
  );
}

/** Leva o foco ao primeiro campo recusado. */
export function focusRefused(form: HTMLFormElement, refusals: EntryRefusal[]) {
  const control = refusals.length ? form.elements.namedItem(refusals[0].name) : null;
  if (isControl(control)) control.focus();
}
