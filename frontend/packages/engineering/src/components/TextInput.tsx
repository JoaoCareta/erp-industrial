import React, { useEffect, useRef } from "react";
import { textLimits } from "@erp/shared/domain/textLimits";
import { Refusable } from "./Refusable";
import type { Feedback } from "./saveFeedback";

type TextInputProps = { label: string; value: string; max: number; set: (text: string) => void; invalid?: boolean };

/** O que barra o campo, no tom da regra do servidor ("Informe código de até 40 caracteres…"); vazio quando vale. */
export function textRefusal(label: string, value: string, max: number): string {
  const field = label.toLowerCase();
  if (!value.trim()) return "Informe " + field + ".";
  if (value.length > max) return "Informe " + field + " de até " + max + " caracteres (tem " + value.length + ").";
  return "";
}

/**
 * Os tetos repetem os do servidor (`CatalogRules`). Só espaços ou acima do teto, o envio é barrado com a mensagem acima
 * embaixo do campo; o texto colado longo não é cortado calado, fica marcado.
 */
export function TextInput({ label, value, max, set, invalid = false }: Readonly<TextInputProps>) {
  const input = useRef<HTMLInputElement>(null);
  const refusal = textRefusal(label, value, max);
  useEffect(() => input.current?.setCustomValidity(refusal), [refusal]);
  return (
    <Refusable missing={refusal}>
      <label>
        {label}{" "}
        <input
          ref={input}
          required
          value={value}
          aria-invalid={invalid || (value !== "" && refusal !== "")}
          onChange={(e) => set(e.target.value)}
        />
      </label>
    </Refusable>
  );
}

/** A Descrição do cadastro, que é o nome do item. */
export function NameInput({ value, set }: Readonly<Pick<TextInputProps, "value" | "set">>) {
  return <TextInput label="Descrição" value={value} max={textLimits.name} set={set} />;
}

type CodeProps = { value: string; set: (code: string) => void; feedback: Feedback };

/** O Código do cadastro: a recusa do servidor que fala do código ("Código já cadastrado") marca o campo. */
export function CodeInput({ value, set, feedback }: Readonly<CodeProps>) {
  const refused = feedback?.role === "alert" && feedback.text.startsWith("Código");
  return <TextInput label="Código" value={value} max={textLimits.code} invalid={refused} set={set} />;
}
