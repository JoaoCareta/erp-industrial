import React, { useState } from "react";
import { parsePositiveDecimal } from "../domain/decimal";

/** Formulário de uma quantidade decimal positiva. Envia o texto canônico, nunca um número de ponto flutuante. */
export function DecimalForm({
  label,
  unit,
  action,
  submit,
}: {
  label: string;
  unit: string;
  action: string;
  submit: (quantity: string) => void;
}) {
  const [input, change] = useState("");
  const [error, showError] = useState(false);
  function save(e: React.FormEvent) {
    e.preventDefault();
    const decimal = parsePositiveDecimal(input);
    if (decimal === null) return showError(true);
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
            change(e.target.value);
            showError(false);
          }}
        />
      </label>
      <span>{unit}</span>
      <button type="submit">{action}</button>
      {error && <p role="alert">Informe uma quantidade positiva com até 12 dígitos inteiros e 6 casas decimais.</p>}
    </form>
  );
}
