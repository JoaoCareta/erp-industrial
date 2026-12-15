import React, { useId, useState } from "react";
import { displayInteger } from "../format/quantity";

type Props = Omit<
  React.InputHTMLAttributes<HTMLInputElement>,
  "type" | "value" | "onChange" | "min" | "max" | "pattern"
> & {
  label: React.ReactNode;
  value: number | undefined;
  /** O inteiro digitado; `undefined` com o campo vazio ou fora da faixa. */
  onInteger: (value: number | undefined) => void;
  /** A faixa que o servidor aceita para o campo. */
  min: number;
  max: number;
};

const DIGITS = /^\d+$/;

/**
 * Campo de número inteiro (peças, kits): esvazia, tira o zero à esquerda e nunca troca o número digitado. Ponto, vírgula ou
 * valor fora de [min]..[max] ficam na tela como foram digitados, marcados com o aviso da faixa, e o formulário não envia. A
 * tela também marca o campo por uma regra dela (`aria-invalid`).
 */
export function IntegerInput({ label, value, onInteger, min, max, ...props }: Readonly<Props>) {
  const [draft, setDraft] = useState<string | null>(null);
  const hint = useId();
  const parse = (text: string) => {
    const number = Number(text);
    return DIGITS.test(text) && number >= min && number <= max ? number : undefined;
  };
  // O rascunho fica enquanto é o próprio valor, ou enquanto ainda não é um número; um valor novo de fora o substitui.
  const typing = draft !== null && (parse(draft) === undefined || parse(draft) === value);
  const text = typing ? draft : (value?.toString() ?? "");
  const refusal =
    text !== "" && parse(text) === undefined
      ? "Informe um número inteiro de " + displayInteger(min) + " a " + displayInteger(max) + "."
      : "";
  // O aviso fica fora do rótulo, para não entrar no nome do campo.
  return (
    <>
      <label>
        {label}{" "}
        <input
          {...props}
          type="text"
          inputMode="numeric"
          autoComplete="off"
          value={text}
          aria-invalid={refusal !== "" || props["aria-invalid"] === true}
          aria-describedby={refusal ? hint : undefined}
          ref={(input) => input?.setCustomValidity(refusal)}
          onChange={(e) => {
            const next = e.target.value.trim().replace(/^0+(?=\d)/, "");
            setDraft(next);
            onInteger(parse(next));
          }}
        />
      </label>
      {refusal && (
        <small id={hint} role="alert" className="field-refusal">
          {refusal}
        </small>
      )}
    </>
  );
}
