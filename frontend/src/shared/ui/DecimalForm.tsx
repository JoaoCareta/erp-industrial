import React, { useState } from "react";
import { parsePositiveDecimal } from "../domain/decimal";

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
  const [error, setError] = useState(false);
  function save(e: React.FormEvent) {
    e.preventDefault();
    const decimal = parsePositiveDecimal(input);
    if (decimal === null) return setError(true);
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
          aria-invalid={error}
          onChange={(e) => {
            setInput(e.target.value);
            setError(false);
          }}
        />
      </label>
      <span>{unit}</span>
      <button type="submit">{action}</button>
      {error && <p role="alert">Informe uma quantidade positiva com até 12 dígitos inteiros e 6 casas decimais.</p>}
    </form>
  );
}
