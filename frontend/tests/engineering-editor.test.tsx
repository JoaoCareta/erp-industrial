import React from "react";
import { act, fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";
import { checkNotNull } from "./support/checkNotNull";

const product = { id: "kit", value: { code: "KIT", name: "Kit", active: true } };
const material = { id: "mdf", value: { code: "MDF", name: "Madeira", active: true, unitId: "pl" } };
const unit = { id: "pl", value: { code: "PL", name: "Placa", active: true } };
const savedMaterial = { materialId: "mdf", quantity: 2, unitId: "pl" };
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });

async function openProduct(published = true) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/product": [product],
    "catalog/material": [material],
    "catalog/unit": [unit],
    "route-steps": ["Pintura", "Estampa"],
    "products/kit/versions": published ? [1] : [],
    "products/kit/versions/1": {
      version: 1,
      product,
      sheet: { pieces: [], materials: [savedMaterial] },
      parts: [],
      materials: [{ material, unit }],
    },
  };
  renderWithPlant(<EngineeringPage />, {
    actions: ["engineering.edit", "engineering.publish"],
    api: async <T,>(path: string, method?: string, data?: unknown) => {
      if (method) {
        write(path, method, JSON.parse(toJson(data)));
        return { id: "draft", revision: 1 } as T;
      }
      return (reads[path] ?? []) as T;
    },
  });
  await screen.findByRole("option", { name: "Kit" });
  await act(async () => {
    change("Produto pai", "kit");
  });
  if (published) fireEvent.click(button("Editar composição"));
  return write;
}

test("adiciona o item ao fim da composição mista e permite trocar seu tipo no lugar", async () => {
  const write = await openProduct();
  fireEvent.click(button("Adicionar item"));
  const types = () => screen.getAllByLabelText<HTMLSelectElement>("Tipo de item");
  expect(types().map((select) => select.value)).toEqual(["material", "part"]);
  expect(document.activeElement).toBe(types()[1]);
  change("Peça do kit", "busca de peça");
  fireEvent.click(button("Adicionar item"));
  fireEvent.change(types()[1], { target: { value: "material" } });
  expect(types().map((select) => select.value)).toEqual(["material", "material", "part"]);
  expect(screen.queryByDisplayValue("busca de peça")).toBeNull();
  fireEvent.change(types()[1], { target: { value: "part" } });
  fireEvent.click(within(screen.getByRole("group", { name: "Peça 1" })).getByText("Remover peça"));
  expect(types().map((select) => select.value)).toEqual(["material", "part"]);
  expect(screen.getByDisplayValue("MDF · Madeira")).toBeTruthy();
  expect(write).not.toHaveBeenCalled();
});

test("classifica um material já cadastrado como subproduto", async () => {
  const write = await openProduct();
  fireEvent.click(button("Novo"));
  change("Tipo", "material");
  fireEvent.click(button("MDF · Madeira"));
  change("Tipo", "subproduct");
  await act(async () => {
    fireEvent.submit(checkNotNull(button("Salvar alterações").closest("form"), "formulário"));
  });
  expect(write).toHaveBeenCalledWith(
    "catalog/material/mdf",
    "PUT",
    expect.objectContaining({ name: "Madeira", isSubproduct: true }),
  );
});

test("cancelar Novo fecha o cadastro e mantém as alterações da composição", async () => {
  const write = await openProduct();
  change("Quantidade por produto", "8");
  fireEvent.click(button("Novo"));
  change("Código", "ACIDENTAL");
  fireEvent.click(button("Cancelar cadastro"));
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
  expect(screen.getByDisplayValue("8")).toBeTruthy();
  fireEvent.click(button("Novo"));
  expect(screen.getByLabelText<HTMLInputElement>("Código").value).toBe("");
  expect(write).not.toHaveBeenCalled();
});

test("cancelar a composição volta à publicação e preserva somente o rascunho salvo", async () => {
  const write = await openProduct();
  change("Quantidade por produto", "8");
  fireEvent.click(button("Cancelar edição"));
  expect(screen.getByText("Madeira · 2 PL")).toBeTruthy();
  expect(write).not.toHaveBeenCalled();
  fireEvent.click(button("Editar composição"));
  expect(screen.getByDisplayValue("2")).toBeTruthy();
  change("Quantidade por produto", "3");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [],
    materials: [{ ...savedMaterial, quantity: 3 }],
  });
  fireEvent.click(button("Adicionar item"));
  fireEvent.click(button("Cancelar edição"));
  expect(screen.getByText("Madeira · 2 PL")).toBeTruthy();
  fireEvent.click(button("Retomar rascunho"));
  expect(screen.getByDisplayValue("3")).toBeTruthy();
  expect(screen.queryByLabelText("Peça do kit")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledTimes(1);
});

test("cancelar a primeira composição permite recomeçar no mesmo produto", async () => {
  const write = await openProduct(false);
  change("Quantidade por kit", "8");
  fireEvent.click(button("Cancelar edição"));
  expect(screen.queryByLabelText("Peça do kit")).toBeNull();
  expect(screen.getByLabelText<HTMLSelectElement>("Produto pai").value).toBe("kit");
  fireEvent.click(button("Criar composição"));
  expect(screen.getByLabelText<HTMLInputElement>("Quantidade por kit").value).toBe("1");
  expect(write).not.toHaveBeenCalled();
});

test("Cadastrar peça traz o painel de cadastros até quem clicou, já no tipo peça", async () => {
  await openProduct();
  fireEvent.click(button("Adicionar item"));
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  fireEvent.click(button("Cadastrar peça"));
  const panel = document.querySelector(".catalog-panel");
  expect(scroll.mock.contexts).toEqual([panel]);
  expect(document.activeElement).toBe(screen.getByLabelText("Tipo", { exact: true }));
  expect((document.activeElement as HTMLSelectElement).value).toBe("part");
  scroll.mockRestore();
});

test("o roteiro oferece os setores-etapa da fábrica e inclui etapa nova sem enviar a ficha", async () => {
  const write = await openProduct();
  fireEvent.click(button("Adicionar item"));
  const choices = () => [...document.querySelectorAll(".route-choices label")].map((l) => l.textContent);
  expect(choices()).toEqual(["corte", "lixamento", "pintura", "montagem", "Estampa"]);
  const newStep = () => screen.getByLabelText("Nova etapa");
  fireEvent.change(newStep(), { target: { value: "  Serigrafia   manual " } });
  fireEvent.keyDown(newStep(), { key: "Enter" });
  fireEvent.change(newStep(), { target: { value: "ESTAMPA" } });
  fireEvent.click(button("Incluir etapa"));
  fireEvent.change(newStep(), { target: { value: "estampa" } });
  fireEvent.keyDown(newStep(), { key: "a" });
  fireEvent.keyDown(newStep(), { key: "Enter" });
  fireEvent.change(newStep(), { target: { value: "   " } });
  fireEvent.click(button("Incluir etapa"));
  expect(choices()).toEqual(["corte", "lixamento", "pintura", "montagem", "Estampa", "Serigrafia manual"]);
  expect(document.querySelector(".route-preview")?.textContent).toBe("EstampaSerigrafia manual");
  fireEvent.click(screen.getByRole("checkbox", { name: "Serigrafia manual" }));
  expect(choices()).toContain("Serigrafia manual");
  expect(document.querySelector(".route-preview")?.textContent).toBe("Estampa");
  expect(write).not.toHaveBeenCalled();
});

test("a etapa nova digitada numa peça do kit vira opção nas outras peças", async () => {
  await openProduct();
  fireEvent.click(button("Adicionar item"));
  fireEvent.change(screen.getByLabelText("Nova etapa"), { target: { value: "Serigrafia" } });
  fireEvent.click(button("Incluir etapa"));
  fireEvent.click(button("Adicionar item"));
  const second = within(screen.getByRole("group", { name: "Peça 2" }));
  expect(second.getByRole<HTMLInputElement>("checkbox", { name: "Serigrafia" }).checked).toBe(false);
});
