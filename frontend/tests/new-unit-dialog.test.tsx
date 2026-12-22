import React, { StrictMode } from "react";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { NewUnitDialog } from "../packages/engineering/src/components/NewUnitDialog";
import { FamilySelect } from "../packages/engineering/src/components/FamilySelect";
import { blankValue } from "../packages/engineering/src/domain/catalog";

test("no modo estrito a janela abre uma vez só e, sem unidades, diz que não há nenhuma", () => {
  const showModal = vi.spyOn(HTMLDialogElement.prototype, "showModal");
  render(
    <StrictMode>
      <NewUnitDialog units={[]} save={vi.fn()} chosen={vi.fn()} close={vi.fn()} />
    </StrictMode>,
  );
  expect(showModal).toHaveBeenCalledTimes(1);
  expect(screen.getByText("Já cadastradas: nenhuma")).toBeTruthy();
  showModal.mockRestore();
});

test("o erro do servidor fica na janela e Cancelar fecha sem escolher unidade", async () => {
  const chosen = vi.fn();
  const close = vi.fn();
  const save = vi.fn(async () => {
    throw new Error("Código já cadastrado.");
  });
  render(<NewUnitDialog units={[]} save={save} chosen={chosen} close={close} />);
  fireEvent.change(screen.getByLabelText("Código"), { target: { value: "KG" } });
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Quilo" } });
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Salvar e usar" }));
  });
  expect(screen.getByRole("alert").textContent).toBe("Código já cadastrado.");
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  expect(close).toHaveBeenCalledTimes(1);
  expect(chosen).not.toHaveBeenCalled();
});

test("Esc tira o foco do ⓘ da família, e as outras teclas não", () => {
  render(<FamilySelect options={null} value={blankValue()} set={vi.fn()} />);
  const info = screen.getByRole("button", { name: "Sobre a família do material" });
  info.focus();
  fireEvent.keyDown(info, { key: "Tab" });
  expect(document.activeElement).toBe(info);
  fireEvent.keyDown(info, { key: "Escape" });
  expect(document.activeElement).not.toBe(info);
});

test("a dica da família vale para a matéria-prima e para o subproduto", () => {
  render(<FamilySelect options={null} value={blankValue()} set={vi.fn()} />);
  expect(screen.getByRole("tooltip", { hidden: true }).textContent).toContain(
    "O Tipo já diz se o item é matéria-prima ou subproduto.",
  );
});
