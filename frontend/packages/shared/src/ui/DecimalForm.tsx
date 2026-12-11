import React, { useState } from "react";
import { decimalRefusal, parsePositiveDecimal } from "../domain/decimal";
import { AmountInput } from "./AmountInput";

const FORMAT = "Informe uma quantidade positiva com até 12 dígitos inteiros e 2 casas decimais.";

/**
 * Formulário de uma quantidade decimal positiva, que corta a 3ª casa enquanto se digita. Envia o texto canônico, nunca um
 * número de ponto flutuante.
 */
export function DecimalForm({
  label,
  unit,
  action,
  submit,
}: Readonly<{
  label: string;
  unit: string;
  action: string;
  submit: (quantity: string) => void;
}>) {
  const [input, setInput] = useState("");
  const [error, setError] = useState("");
  function save(e: React.FormEvent) {
    e.preventDefault();
    const decimal = parsePositiveDecimal(input);
    if (decimal === null) return setError(decimalRefusal(input, FORMAT));
    submit(decimal);
  }
  return (
    <form className="stock-form" onSubmit={save}>
      <label>
        {label}
        <AmountInput
          required
          value={input}
          aria-invalid={error !== ""}
          onValue={(text) => {
            setInput(text);
            setError("");
          }}
        />
      </label>
      <span>{unit}</span>
      <button type="submit">{action}</button>
      {error && <p role="alert">{error}</p>}
    </form>
  );
}
