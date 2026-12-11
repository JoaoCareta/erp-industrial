import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ApiError } from "../packages/shared/src/api/http";
import { EntryArea } from "../packages/shared/src/ui/EntryArea";
import { EntryForm } from "../packages/shared/src/ui/EntryForm";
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
  await send();
  expect(screen.getByText(/Entrada recusada: a OS já foi encerrada/)).toBeTruthy();
  await send();
  expect(submit).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/Entrada recusada/)).toBeNull();
  await act(async () => saving({}));
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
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
  await act(async () => fireEvent.click(screen.getByRole("button", { name: "Registrar o último" })));
  expect(screen.queryByRole("button", { name: "Registrar o último" })).toBeNull();
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Reabrir" }));
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Fechar" }));
  expect(screen.queryByRole("button", { name: "Registrar o último" })).toBeNull();
  expect(screen.queryByText("Registro confirmado.")).toBeNull();
});
