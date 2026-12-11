import React, { useState } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { NumberInput } from "../packages/shared/src/ui/AmountInput";
import { DecimalForm } from "../packages/shared/src/ui/DecimalForm";
import { EntryForm } from "../packages/shared/src/ui/EntryForm";
import { renderWithPlant } from "./support/renderWithPlant";

/** Todo campo decimal digitado corta a 3ª casa enquanto se digita, como o de dinheiro (ADR 0016). */
const type = (label: string, value: string) => {
  const input = screen.getByLabelText<HTMLInputElement>(label);
  fireEvent.change(input, { target: { value } });
  return input.value;
};

test("o campo decimal do formulário de lançamento corta a 3ª casa e troca o ponto pela vírgula", () => {
  renderWithPlant(
    <EntryForm
      command="test.decimal"
      label="Registrar"
      fields={[{ name: "quantity", label: "Quantidade", kind: "decimal" }]}
      submit={vi.fn()}
      done={vi.fn()}
    />,
    { api: vi.fn() },
  );
  expect(type("Quantidade", "10,555")).toBe("10,55");
  expect(type("Quantidade", "1.555")).toBe("1,55");
  expect(type("Quantidade", "0,055")).toBe("0,05");
});

test("o formulário de uma quantidade corta a 3ª casa e envia o texto canônico", () => {
  const submit = vi.fn();
  render(<DecimalForm label="Quantidade inicial" unit="PL" action="Registrar" submit={submit} />);
  expect(type("Quantidade inicial", "10,555")).toBe("10,55");
  fireEvent.click(screen.getByRole("button", { name: "Registrar" }));
  expect(submit).toHaveBeenCalledWith("10.55");
});

test("o campo decimal de um número corta a 3ª casa, mantém a vírgula recém-digitada e esvazia sem valor", () => {
  const values: (number | undefined)[] = [];
  function Field() {
    const [value, setValue] = useState<number | undefined>(1.5);
    return (
      <label>
        Minutos
        <NumberInput
          value={value}
          onNumber={(next) => {
            values.push(next);
            setValue(next);
          }}
        />
      </label>
    );
  }
  render(<Field />);
  expect(screen.getByLabelText<HTMLInputElement>("Minutos").value).toBe("1,5");
  expect(type("Minutos", "2,555")).toBe("2,55");
  expect(type("Minutos", "2,")).toBe("2,");
  expect(type("Minutos", "")).toBe("");
  expect(type("Minutos", ",")).toBe("");
  expect(values).toEqual([2.55, 2, undefined, undefined]);
});
