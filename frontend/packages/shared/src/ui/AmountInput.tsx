import React, { useState } from "react";
import { moneyText, moneyValue } from "../format/money";

type Props = Omit<React.InputHTMLAttributes<HTMLInputElement>, "type" | "onChange"> & {
  onValue?: (text: string) => void;
};

/**
 * Todo campo decimal digitado (ADR 0016): dinheiro, percentual, tempo, peso e quantidade. Troca ponto por vírgula e corta
 * além de duas casas enquanto a pessoa digita.
 */
export function AmountInput({ onValue, ...props }: Props) {
  return (
    <input
      pattern="\d+(,\d{1,2})?"
      title="Use até duas casas decimais, com vírgula"
      {...props}
      type="text"
      inputMode="decimal"
      autoComplete="off"
      onChange={(e) => {
        const text = moneyText(e.target.value);
        e.target.value = text;
        onValue?.(text);
      }}
    />
  );
}

type NumberProps = Omit<Props, "value" | "onValue"> & {
  value: number | undefined;
  onNumber: (value: number | undefined) => void;
};

/** O `AmountInput` de um valor guardado como número: a vírgula recém-digitada ("2,") fica na tela enquanto o número não muda. */
export function NumberInput({ value, onNumber, ...props }: NumberProps) {
  const [draft, setDraft] = useState("");
  const typing = draft !== "" && Number(moneyValue(draft)) === value;
  const saved = value === undefined ? "" : moneyText(String(value));
  return (
    <AmountInput
      {...props}
      value={typing ? draft : saved}
      onValue={(text) => {
        const decimal = moneyValue(text);
        setDraft(text);
        onNumber(decimal === "" ? undefined : Number(decimal));
      }}
    />
  );
}
