import React, { useState } from "react";
import { decimalRefusal, parseDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import { AmountInput } from "@erp/shared/ui/AmountInput";

const FORMAT = "Informe uma quantidade positiva com até 12 dígitos inteiros e 2 casas decimais.";

/**
 * Formulário de uma quantidade decimal positiva, que corta a 3ª casa enquanto se digita. Envia o texto canônico, nunca um
 * número de ponto flutuante. O zero é recusado com o texto do mínimo da quantidade de Compras, e a recusa avisa [refused], que tira a
 * mensagem da ação anterior (Dia na fábrica, A1-28).
 */
export function DecimalForm({
  label,
  unit,
  action,
  submit,
  refused,
}: Readonly<{
  label: string;
  unit: string;
  action: string;
  submit: (quantity: string) => void;
  refused?: () => void;
}>) {
  const [input, setInput] = useState("");
  const [error, setError] = useState("");
  function save(e: React.SubmitEvent) {
    e.preventDefault();
    const decimal = parsePositiveDecimal(input);
    if (decimal === null) {
      refused?.();
      const zero = parseDecimal(input) !== null;
      return setError(zero ? label + ": informe uma quantidade a partir de 0,01." : decimalRefusal(input, FORMAT));
    }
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
