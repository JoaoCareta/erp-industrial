import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ApiError } from "../packages/shared/src/api/http";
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
