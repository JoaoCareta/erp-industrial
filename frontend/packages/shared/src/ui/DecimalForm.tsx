import React, { useState } from "react";
import { decimalRefusal, parsePositiveDecimal } from "../domain/decimal";

const FORMAT = "Informe uma quantidade positiva com até 12 dígitos inteiros e 2 casas decimais.";

/** Formulário de uma quantidade decimal positiva. Envia o texto canônico, nunca um número de ponto flutuante. */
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
        <input
          type="text"
          inputMode="decimal"
          required
          value={input}
          aria-invalid={error !== ""}
          onChange={(e) => {
            setInput(e.target.value);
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
