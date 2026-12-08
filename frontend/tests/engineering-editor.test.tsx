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
const part = { id: "lat", value: { code: "LAT", name: "Lateral", active: true } };
const savedMaterial = { materialId: "mdf", quantity: 2, unitId: "pl" };
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });

async function openProduct(published = true, sheet: object = { pieces: [], materials: [savedMaterial] }) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/product": [product],
    "catalog/material": [material],
    "catalog/unit": [unit],
    "catalog/part": [part],
    "route-steps": [
      { id: "pintura", name: "Pintura" },
      { id: "estampa", name: "Estampa" },
    ],
    "products/kit/versions": published ? [1] : [],
    "products/kit/versions/1": {
      version: 1,
      product,
      sheet,
      parts: [part],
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
    productSteps: [],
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

const routes = () => screen.getAllByRole("list", { name: "Prévia do roteiro" });
const stepNames = (route = 0) => [...routes()[route].querySelectorAll("legend")].map((legend) => legend.textContent);
const card = (name: string) => within(screen.getByRole("group", { name }));
const piece = () => card("Peça 1");

/** Abre a ficha publicada com uma peça nova escolhida, pronta para receber etapas. */
async function openPiece() {
  const write = await openProduct();
  fireEvent.click(button("Adicionar item"));
  change("Peça do kit", "LAT");
  fireEvent.click(button("LAT · Lateral"));
  return write;
}

test("Excluir etapa tira a etapa digitada errada do roteiro e da tela", async () => {
  const write = await openProduct();
  fireEvent.click(button("Adicionar item"));
  const choices = () =>
    [...piece().getAllByRole("checkbox")].map((box) => checkNotNull(box.closest("label"), "rótulo").textContent);
  expect(choices()).toEqual(["corte", "lixamento", "pintura", "montagem", "Estampa"]);
  const newStep = () => piece().getByLabelText("Nova etapa");
  fireEvent.change(newStep(), { target: { value: "  Serigrafia   manual " } });
  fireEvent.keyDown(newStep(), { key: "Enter" });
  fireEvent.change(newStep(), { target: { value: "ESTAMPA" } });
  fireEvent.click(piece().getByRole("button", { name: "Incluir etapa" }));
  fireEvent.change(newStep(), { target: { value: "estampa" } });
  fireEvent.keyDown(newStep(), { key: "a" });
  fireEvent.keyDown(newStep(), { key: "Enter" });
  fireEvent.change(newStep(), { target: { value: "   " } });
  fireEvent.click(piece().getByRole("button", { name: "Incluir etapa" }));
  expect(choices()).toEqual(["corte", "lixamento", "pintura", "montagem", "Estampa"]);
  expect(stepNames()).toEqual(["Estampa", "Serigrafia manual"]);
  expect(card("Estampa").getByLabelText<HTMLSelectElement>("Setor").value).toBe("estampa");
  expect(card("Serigrafia manual").getByLabelText<HTMLSelectElement>("Setor").value).toBe("");
  fireEvent.click(card("Serigrafia manual").getByRole("button", { name: "Excluir etapa" }));
  expect(stepNames()).toEqual(["Estampa"]);
  expect(screen.queryByText("Serigrafia manual")).toBeNull();
  fireEvent.click(piece().getByRole("checkbox", { name: "pintura" }));
  expect(stepNames()).toEqual(["pintura", "Estampa"]);
  fireEvent.click(piece().getByRole("checkbox", { name: "Estampa" }));
  expect(stepNames()).toEqual(["pintura"]);
  expect(write).not.toHaveBeenCalled();
});

test("a etapa nova pede setor e a ficha só publica com setor", async () => {
  const write = await openPiece();
  fireEvent.click(piece().getByRole("checkbox", { name: "corte" }));
  expect(card("corte").getByRole("option", { name: "Escolha o setor" })).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(screen.getByText("Escolha o setor da etapa corte")).toBeTruthy();
  expect(write).not.toHaveBeenCalled();
  fireEvent.change(card("corte").getByLabelText("Setor"), { target: { value: "estampa" } });
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [{ partId: "lat", quantity: 1, steps: [{ name: "corte", sectorId: "estampa", parameters: [] }] }],
    materials: [savedMaterial],
    productSteps: [],
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts/draft/publication", "POST", { revision: 1 });
});

test("inclui parâmetros de tempo, material e informativo e envia no rascunho", async () => {
  const write = await openPiece();
  fireEvent.click(piece().getByRole("checkbox", { name: "pintura" }));
  const paint = () => card("pintura");
  for (let i = 0; i < 4; i++) fireEvent.click(paint().getByRole("button", { name: "Incluir parâmetro" }));
  fireEvent.click(paint().getAllByRole("button", { name: "Remover parâmetro" })[3]);
  const kinds = () => paint().getAllByLabelText("Tipo do parâmetro");
  const names = () => paint().getAllByLabelText("Nome do parâmetro");
  fireEvent.change(kinds()[1], { target: { value: "material" } });
  fireEvent.change(kinds()[2], { target: { value: "info" } });
  fireEvent.change(names()[0], { target: { value: "Secagem" } });
  fireEvent.change(names()[1], { target: { value: "  Tinta  azul " } });
  fireEvent.blur(names()[1]);
  fireEvent.change(names()[2], { target: { value: "Cor" } });
  fireEvent.change(paint().getByLabelText("Minutos por kit"), { target: { value: "2.5" } });
  fireEvent.change(paint().getByLabelText("Material da etapa"), { target: { value: "MDF" } });
  fireEvent.click(paint().getByRole("button", { name: "MDF · Madeira" }));
  fireEvent.change(paint().getByLabelText("Quantidade do material por kit"), { target: { value: "0.5" } });
  expect(paint().getByText("PL")).toBeTruthy();
  fireEvent.change(paint().getByLabelText("Valor"), { target: { value: "Azul" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      {
        partId: "lat",
        quantity: 1,
        steps: [
          {
            name: "pintura",
            sectorId: "pintura",
            parameters: [
              { kind: "time", name: "Secagem", minutes: 2.5 },
              { kind: "material", name: "Tinta azul", materialId: "mdf", unitId: "pl", quantity: 0.5 },
              { kind: "info", name: "Cor", text: "Azul" },
            ],
          },
        ],
      },
    ],
    materials: [savedMaterial],
    productSteps: [],
  });
});

test("o roteiro do produto aceita Limpeza e Embalagem depois das peças", async () => {
  const write = await openPiece();
  fireEvent.click(piece().getByRole("checkbox", { name: "pintura" }));
  const route = screen.getByRole("group", { name: "Roteiro do produto" });
  const line = screen.getByRole("group", { name: "Peça 1" });
  expect(line.compareDocumentPosition(route) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  const newStep = within(route).getByLabelText("Nova etapa");
  fireEvent.change(newStep, { target: { value: "Limpeza" } });
  fireEvent.keyDown(newStep, { key: "Enter" });
  fireEvent.change(newStep, { target: { value: "Embalagem" } });
  fireEvent.click(within(route).getByRole("button", { name: "Incluir etapa" }));
  expect(stepNames(1)).toEqual(["Limpeza", "Embalagem"]);
  fireEvent.keyDown(card("Embalagem").getByRole("button", { name: "Embalagem" }), { key: "ArrowLeft" });
  fireEvent.keyDown(card("Embalagem").getByRole("button", { name: "Embalagem" }), { key: "Enter" });
  expect(stepNames(1)).toEqual(["Embalagem", "Limpeza"]);
  fireEvent.change(card("Embalagem").getByLabelText("Setor"), { target: { value: "estampa" } });
  fireEvent.change(card("Limpeza").getByLabelText("Setor"), { target: { value: "pintura" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith(
    "products/kit/drafts",
    "POST",
    expect.objectContaining({
      productSteps: [
        { name: "Embalagem", sectorId: "estampa", parameters: [] },
        { name: "Limpeza", sectorId: "pintura", parameters: [] },
      ],
    }),
  );
});

test("o setor gravado fora da lista aparece no cartão como está no estado", async () => {
  await openProduct(true, {
    pieces: [{ partId: "lat", quantity: 1, steps: [{ name: "Solda", sectorId: "antigo" }] }],
    materials: [],
  });
  const sector = card("Solda").getByLabelText<HTMLSelectElement>("Setor");
  expect(sector.value).toBe("antigo");
  expect(card("Solda").getByRole("option", { name: "antigo (fora da lista)" })).toBeTruthy();
  fireEvent.change(sector, { target: { value: "pintura" } });
  expect(card("Solda").queryByRole("option", { name: "antigo (fora da lista)" })).toBeNull();
});
