import React, { useId, useState, type ReactNode, type SyntheticEvent } from "react";

type Field = HTMLInputElement | HTMLSelectElement;
const isField = (el: EventTarget): el is Field => el instanceof HTMLInputElement || el instanceof HTMLSelectElement;

/** O primeiro campo que o envio barrou, na ordem da tela, recebe o foco. */
const focusFirst = (form: HTMLFormElement | null) =>
  [...(form?.elements ?? [])]
    .filter(isField)
    .find((el) => el.willValidate && !el.validity.valid)
    ?.focus();

/**
 * O campo que o envio barra diz o porquê logo abaixo dele, no lugar da bolha do navegador, que só mostra o primeiro. [missing]: a
 * frase do campo vazio. O campo que já mostra a própria recusa (o inteiro fora da faixa) não a repete.
 */
export function Refusable({ missing, children }: Readonly<{ missing: string; children: ReactNode }>) {
  const [refused, setRefused] = useState<{ field: Field; text: string } | null>(null);
  const hint = useId();
  function explain(event: SyntheticEvent<HTMLDivElement>) {
    const { target, currentTarget } = event;
    if (!isField(target)) return;
    event.preventDefault();
    focusFirst(target.form);
    if (currentTarget.querySelector("[role=alert]")) return;
    target.setAttribute("aria-invalid", "true");
    if (!target.hasAttribute("aria-describedby")) target.setAttribute("aria-describedby", hint);
    setRefused({ field: target, text: target.validity.valueMissing ? missing : target.validationMessage });
  }
  function clear() {
    if (!refused) return;
    refused.field.removeAttribute("aria-invalid");
    if (refused.field.getAttribute("aria-describedby") === hint) refused.field.removeAttribute("aria-describedby");
    setRefused(null);
  }
  return (
    <div
      className="entry-field"
      onInvalidCapture={explain}
      onChange={clear}
      onClick={(e) => e.target instanceof HTMLButtonElement && clear()}
    >
      {children}
      {refused && (
        <p id={hint} role="alert" className="field-error">
          {refused.text}
        </p>
      )}
    </div>
  );
}
