import React, { useState } from "react";
import { CENT_DIGITS, moneyText, moneyValue } from "../format/money";

type Props = Omit<React.InputHTMLAttributes<HTMLInputElement>, "type" | "onChange"> & {
  onValue?: (text: string) => void;
  /** Casas que o campo aceita: duas, ou as quatro da quantidade de matéria-prima da ficha (ADR 0018). */
  places?: number;
  /** Mantém o "-" digitado, para a tela recusar o negativo com a frase em vez de cortá-lo em silêncio. */
  keepSign?: boolean;
};

/**
 * Todo campo decimal digitado (ADR 0016): dinheiro, percentual, tempo, peso e quantidade. Troca ponto por vírgula e corta
 * além de [places] casas enquanto a pessoa digita.
 */
export function AmountInput({ onValue, places = CENT_DIGITS, keepSign = false, ...props }: Props) {
  return (
    <input
      pattern={String.raw`\d+(,\d{1,${places}})?`}
      title={`Use até ${places === CENT_DIGITS ? "duas" : "quatro"} casas decimais, com vírgula`}
      {...props}
      type="text"
      inputMode="decimal"
      autoComplete="off"
      onChange={(e) => {
        const text = moneyText(e.target.value, places, keepSign);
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
export function NumberInput({ value, onNumber, places, ...props }: NumberProps) {
  const [draft, setDraft] = useState("");
  const typing = draft !== "" && Number(moneyValue(draft)) === value;
  const saved = value === undefined ? "" : moneyText(String(value), places);
  return (
    <AmountInput
      {...props}
      places={places}
      value={typing ? draft : saved}
      onValue={(text) => {
        const decimal = moneyValue(text);
        setDraft(text);
        onNumber(decimal === "" ? undefined : Number(decimal));
      }}
    />
  );
}
