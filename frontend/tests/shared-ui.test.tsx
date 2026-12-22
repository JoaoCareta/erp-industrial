import React, { useState } from "react";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ConfirmDialog } from "../packages/shared/src/ui/ConfirmDialog";
import { DataTable } from "../packages/shared/src/ui/DataTable";
import { EntryForm } from "../packages/shared/src/ui/EntryForm";
import { RefreshButton } from "../packages/shared/src/ui/RefreshButton";
import { Tabs } from "../packages/shared/src/ui/Tabs";
import { useKeptFocus } from "../packages/shared/src/ui/useKeptFocus";
import { zoneName } from "../packages/shared/src/format/dates";
import { renderWithPlant } from "./support/renderWithPlant";

const tabs = [
  { id: "a", label: "Primeira" },
  { id: "b", label: "Segunda" },
  { id: "c", label: "Terceira" },
] as const;

function Tabbed() {
  const [current, choose] = useState<"a" | "b" | "c">("a");
  return <Tabs label="Seções" tabs={tabs} current={current} choose={choose} panel="painel" />;
}

test("as abas andam com as setas, Home e End, dão a volta e levam o foco", () => {
  render(<Tabbed />);
  const press = (key: string) => {
    fireEvent.keyDown(screen.getByRole("tab", { selected: true }), { key });
    const open = screen.getByRole("tab", { selected: true });
    expect(document.activeElement).toBe(open);
    return open.textContent;
  };
  fireEvent.click(screen.getByRole("tab", { name: "Segunda" }));
  expect(screen.getByRole("tab", { selected: true }).textContent).toBe("Segunda");
  screen.getByRole("tab", { selected: true }).focus();
  expect(["ArrowRight", "ArrowRight", "ArrowLeft", "Home", "End", "Enter"].map(press)).toEqual([
    "Terceira",
    "Primeira",
    "Terceira",
    "Primeira",
    "Terceira",
    "Terceira",
  ]);
  expect(screen.getByRole("tab", { selected: true }).getAttribute("aria-controls")).toBe("painel");
});

test("a tabela marca a coluna de texto e a linha estornada", () => {
  render(
    <DataTable
      label="Compras"
      columns={["Data", { label: "Fornecedor", text: true }, "Valor"]}
      rows={[
        { id: "1", cells: ["22/12", "Serraria", "R$ 10,00"] },
        { id: "2", cells: ["21/12", "Ferragens", "R$ 5,00"], voided: true },
      ]}
    />,
  );
  const table = screen.getByRole("table", { name: "Compras" });
  const head = within(table).getAllByRole("columnheader");
  expect(head.map((cell) => cell.hasAttribute("data-text"))).toEqual([false, true, false]);
  const [, first, second] = within(table).getAllByRole("row");
  expect([first, second].map((row) => row.hasAttribute("data-void"))).toEqual([false, true]);
  expect(within(second).getByText("Ferragens").getAttribute("data-label")).toBe("Fornecedor");
});

test("a janela que apaga abre com o foco em manter; a comum, no botão que confirma", () => {
  const dialog = (danger: boolean) => (
    <ConfirmDialog
      title="Excluir?"
      confirm="Excluir"
      cancel="Manter"
      danger={danger}
      onConfirm={vi.fn()}
      close={vi.fn()}
    >
      O texto.
    </ConfirmDialog>
  );
  const view = render(dialog(true));
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Manter" }));
  expect(screen.getByRole("button", { name: "Excluir" }).className).toBe("danger");
  view.unmount();
  render(dialog(false));
  expect(document.activeElement).not.toBe(screen.getByRole("button", { name: "Manter" }));
  expect(screen.getByRole("button", { name: "Excluir" }).className).toBe("");
});

test("o formulário mostra todas as recusas de uma vez, cada uma no seu campo", async () => {
  const submit = vi.fn();
  renderWithPlant(
    <EntryForm
      command="teste"
      label="Gravar"
      fields={[
        { name: "nome", label: "Nome" },
        { name: "quantidade", label: "Quantidade", kind: "decimal" },
      ]}
      submit={submit}
      done={vi.fn()}
    />,
    { api: vi.fn() },
  );
  fireEvent.click(screen.getByRole("button", { name: "Gravar" }));
  const name = screen.getByLabelText("Nome");
  const quantity = screen.getByLabelText("Quantidade");
  const reason = (field: HTMLElement) =>
    document.getElementById(field.getAttribute("aria-describedby") ?? "")?.textContent ?? "";
  expect(reason(name)).toMatch(/^Nome: /);
  expect(reason(quantity)).toMatch(/^Quantidade: /);
  expect(document.activeElement).toBe(name);
  fireEvent.change(name, { target: { value: "MDF" } });
  expect(name.getAttribute("aria-invalid")).toBe("false");
  expect(quantity.getAttribute("aria-invalid")).toBe("true");
  expect(submit).not.toHaveBeenCalled();
});

test("Atualizar mostra a hora da leitura e o fuso tem nome de gente", () => {
  const refresh = vi.fn();
  renderWithPlant(<RefreshButton at="2026-12-22T15:30:00Z" refresh={refresh} />, {
    api: vi.fn(),
    timeZone: "America/Sao_Paulo",
  });
  expect(screen.getByText("Atualizado às 12:30")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Atualizar" }));
  expect(refresh).toHaveBeenCalledOnce();
  expect(zoneName("America/Sao_Paulo")).toMatch(/Brasília/);
});

function Saving({ busy }: Readonly<{ busy: boolean }>) {
  const button = useKeptFocus(busy);
  return (
    <>
      <button ref={button}>Gravar</button>
      <input aria-label="Outro" />
    </>
  );
}

test("o foco perdido enquanto grava volta ao botão, e o que a pessoa levou a outro campo fica lá", () => {
  const view = render(<Saving busy={false} />);
  // Na abertura ninguém enviou nada: o foco não é roubado.
  expect(document.activeElement).toBe(document.body);
  view.rerender(<Saving busy />);
  view.rerender(<Saving busy={false} />);
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Gravar" }));
  view.rerender(<Saving busy />);
  screen.getByLabelText("Outro").focus();
  view.rerender(<Saving busy={false} />);
  expect(document.activeElement).toBe(screen.getByLabelText("Outro"));
});
