import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ApiError } from "../packages/shared/src/api/http";
import { EntryArea } from "../packages/shared/src/ui/EntryArea";
import { EntryForm } from "../packages/shared/src/ui/EntryForm";
import { boundsRefusal, decimalRefusal } from "../packages/shared/src/ui/entryValues";
import { renderWithPlant } from "./support/renderWithPlant";

test("a nova tentativa apaga a mensagem da anterior enquanto grava: só fica a da última ação", async () => {
  let saving: (value: unknown) => void = () => undefined;
  const submit = vi
    .fn()
    .mockRejectedValueOnce(new ApiError(409, "Entrada recusada: a OS já foi encerrada"))
    .mockReturnValueOnce(new Promise((resolve) => (saving = resolve)));
  renderWithPlant(
    <EntryForm
      command="test.entry"
      label="Registrar entrada"
      fields={[{ name: "quantity", label: "Quantidade", kind: "integer" }]}
      submit={submit}
      done={vi.fn()}
    />,
    { api: vi.fn() },
  );
  const send = () =>
    act(async () => {
      fireEvent.change(screen.getByLabelText("Quantidade"), { target: { value: "2" } });
      fireEvent.click(screen.getByRole("button", { name: "Registrar entrada" }));
    });
  // O leitor de tela só anuncia o que muda numa região que já existia: ela nasce vazia, e só o texto muda.
  const region = screen.getByRole("status");
  expect(region.textContent).toBe("");
  await send();
  expect(screen.getByText(/Entrada recusada: a OS já foi encerrada/)).toBe(region);
  await send();
  expect(submit).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/Entrada recusada/)).toBeNull();
  // O botão corre enquanto grava e mostra o ✓ quando a confirmação chega.
  const button = screen.getByRole("button", { name: "Registrar entrada" });
  expect(button.getAttribute("aria-busy")).toBe("true");
  expect(button.dataset.done).toBe("false");
  await act(async () => saving({}));
  expect(screen.getByText("Registro confirmado.")).toBe(region);
  expect(button.getAttribute("aria-busy")).toBe("false");
  expect(button.dataset.done).toBe("true");
});

/** Revalidação R2CN01: a última ação tira o formulário da tela, e a confirmação dela fica no lugar até a área reabrir. */
test("a área guarda a confirmação quando a última ação tira o formulário da tela", async () => {
  function Remaining() {
    const [left, setLeft] = React.useState(1);
    return (
      <>
        <button type="button" onClick={() => setLeft(1)}>
          Reabrir
        </button>
        <button type="button" onClick={() => setLeft(0)}>
          Fechar
        </button>
        <EntryArea open={left > 0}>
          <EntryForm
            command="test.last"
            label="Registrar o último"
            fields={[]}
            submit={async () => undefined}
            done={() => setLeft(0)}
          />
        </EntryArea>
      </>
    );
  }
  renderWithPlant(<Remaining />, { api: vi.fn() });
  // A região da área já está na página, vazia, antes de a última ação tirar o formulário.
  const region = screen.getAllByRole("status").at(-1);
  await act(async () => fireEvent.click(screen.getByRole("button", { name: "Registrar o último" })));
  expect(screen.queryByRole("button", { name: "Registrar o último" })).toBeNull();
  expect(screen.getByText("Registro confirmado.")).toBe(region);
  fireEvent.click(screen.getByRole("button", { name: "Reabrir" }));
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Fechar" }));
  expect(screen.queryByRole("button", { name: "Registrar o último" })).toBeNull();
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
});

/** Terceiro dia, Q1-08: o que o navegador barra pelo `required`, `min` e `max` sai como frase da tela. */
test("a recusa do limite do campo diz o que falta ou o que cabe; sem violação, não há recusa", () => {
  const none = { valueMissing: false, rangeOverflow: false, rangeUnderflow: false, stepMismatch: false };
  const date = { name: "date", label: "Data", kind: "date" } as const;
  const count = { name: "quantity", label: "Quantidade", kind: "integer" } as const;
  const choice = { name: "channel", label: "Canal", options: [{ value: "a", label: "A" }] };
  expect(boundsRefusal(date, { ...none, valueMissing: true })).toEqual({
    name: "date",
    text: "Data: informe uma data.",
  });
  expect(boundsRefusal(date, { ...none, rangeOverflow: true }, "2000-01-01", "2026-12-12")?.text).toBe(
    "Data: informe uma data até 12/12/2026.",
  );
  expect(boundsRefusal(date, { ...none, rangeUnderflow: true }, "2000-01-01", "2026-12-12")?.text).toBe(
    "Data: informe uma data a partir de 01/01/2000.",
  );
  expect(boundsRefusal(count, { ...none, valueMissing: true })?.text).toBe("Quantidade: informe um número.");
  expect(boundsRefusal(count, { ...none, rangeOverflow: true }, "1", "3")?.text).toBe(
    "Quantidade: informe um número até 3.",
  );
  expect(boundsRefusal(count, { ...none, rangeUnderflow: true }, "1", "3")?.text).toBe(
    "Quantidade: informe um número a partir de 1.",
  );
  expect(boundsRefusal(choice, { ...none, valueMissing: true })?.text).toBe("Canal: escolha uma opção.");
  expect(boundsRefusal(date, none, "2000-01-01", "2026-12-12")).toBeNull();
});

/** Terceiro dia, R1-01 e R1-02: o texto vazio pede "um texto", e a recusa do decimal diz o campo. */
test("o campo de texto vazio pede um texto e o decimal malformado diz o nome do campo", () => {
  const none = { valueMissing: false, rangeOverflow: false, rangeUnderflow: false, stepMismatch: false };
  const supplier = { name: "supplier", label: "Fornecedor" };
  expect(boundsRefusal(supplier, { ...none, valueMissing: true })?.text).toBe("Fornecedor: informe um texto.");
  const quantity = { name: "quantity", label: "Quantidade comprada", kind: "decimal", min: "0.01" } as const;
  expect(decimalRefusal([quantity], { quantity: "5," })?.text).toBe(
    "Quantidade comprada: informe um número com até 12 dígitos inteiros e duas casas decimais.",
  );
});

/** Terceiro dia, R1-03: o fracionado num campo inteiro (Vendas, Peças) diz a frase em vez da bolha do navegador. */
test("o fracionado num campo inteiro pede um número inteiro", () => {
  const count = { name: "quantity", label: "Quantidade", kind: "integer" } as const;
  const none = { valueMissing: false, rangeOverflow: false, rangeUnderflow: false, stepMismatch: false };
  expect(boundsRefusal(count, { ...none, stepMismatch: true })?.text).toBe("Quantidade: informe um número inteiro.");
});
