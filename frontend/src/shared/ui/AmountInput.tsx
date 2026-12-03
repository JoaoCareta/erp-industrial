import React from "react";
import { moneyText } from "../format/money";

type Props = Omit<React.InputHTMLAttributes<HTMLInputElement>, "type" | "onChange"> & {
  onValue?: (text: string) => void;
};

/** Campo em reais ou percentual: troca ponto por vírgula e corta além de duas casas enquanto a pessoa digita. */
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
