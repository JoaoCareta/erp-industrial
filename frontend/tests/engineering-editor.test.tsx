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
const house = { id: "casa", kind: "part", value: { code: "CASA", name: "Casinha", active: true } };
const roof = { id: "telhado", kind: "part", value: { code: "TEL", name: "Telhado", active: true } };
/** Linhas do formato antigo, com o roteiro e o corte na linha da peça. */
const routed = [
  { partId: "casa", quantity: 2, steps: ["corte"], piecesPerPlate: 4, minutesPerCut: 3 },
  { partId: "telhado", quantity: 1, steps: ["corte"] },
];
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });

/** Abre o Kit em edição; [pieces] são as peças da V1 publicada, e [reads] completa as leituras do servidor. */
async function openProduct(published = true, pieces: typeof routed = [], more: Record<string, unknown> = {}) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/product": [product],
    "catalog/material": [material],
    "catalog/unit": [unit],
    "catalog/part": [house, roof],
    "route-steps": ["Pintura", "Estampa"],
    "products/kit/versions": published ? [1] : [],
    "products/kit/versions/1": {
      version: 1,
      product,
      sheet: { pieces, materials: [savedMaterial] },
      parts: [house, roof].slice(0, pieces.length),
      materials: [{ material, unit }],
    },
    "products/kit/drafts/draft/preview": { materials: [], stageMinutes: {}, pending: [] },
    ...more,
  };
  renderWithPlant(<EngineeringPage />, {
    actions: ["engineering.edit", "engineering.publish", "costs.read"],
    api: async <T,>(path: string, method?: string, data?: unknown) => {
      if (method && method !== "GET") {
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

test("a composição não tem destino da produção: a ficha antiga com destino vira rascunho sem ele (composição, 6.4)", async () => {
  const old = {
    version: 1,
    product,
    sheet: { pieces: [], materials: [savedMaterial], output: { materialId: "mdf", unitId: "pl" } },
  };
  const write = await openProduct(true, [], {
    "products/kit/versions/1": { ...old, parts: [], materials: [{ material, unit }] },
  });
  expect(screen.queryByLabelText("Destino da produção")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", { pieces: [], materials: [savedMaterial] });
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
  change("Quantidade por kit", "8");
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
  change("Quantidade por kit", "8");
  fireEvent.click(button("Cancelar edição"));
  expect(screen.getByText("Madeira · 2 PL")).toBeTruthy();
  expect(write).not.toHaveBeenCalled();
  fireEvent.click(button("Editar composição"));
  expect(screen.getByDisplayValue("2")).toBeTruthy();
  change("Quantidade por kit", "3");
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

test("o roteiro da linha antiga oferece os setores-etapa da fábrica e inclui etapa nova sem enviar a ficha", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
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
  expect(document.querySelector(".route-preview")?.textContent).toBe("corteEstampaSerigrafia manual");
  fireEvent.click(screen.getByRole("checkbox", { name: "Serigrafia manual" }));
  expect(choices()).toContain("Serigrafia manual");
  expect(document.querySelector(".route-preview")?.textContent).toBe("corteEstampa");
  expect(write).not.toHaveBeenCalled();
});

test("a etapa nova digitada numa linha antiga vira opção nas outras linhas antigas", async () => {
  await openProduct(true, routed);
  const first = within(screen.getByRole("group", { name: "Peça 1" }));
  fireEvent.change(first.getByLabelText("Nova etapa"), { target: { value: "Serigrafia" } });
  fireEvent.click(first.getByRole("button", { name: "Incluir etapa" }));
  const second = within(screen.getByRole("group", { name: "Peça 2" }));
  expect(second.getByRole<HTMLInputElement>("checkbox", { name: "Serigrafia" }).checked).toBe(false);
});

test("a peça nova leva só a peça e a quantidade por kit; a linha antiga sem etapas passa a seguir a ficha da peça", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  fireEvent.click(button("Adicionar item"));
  const added = within(screen.getByRole("group", { name: "Peça 2" }));
  expect(added.queryByLabelText("Nova etapa")).toBeNull();
  expect(added.queryByText("Parâmetros de corte")).toBeNull();
  fireEvent.change(added.getByLabelText("Peça do kit"), { target: { value: "tel" } });
  fireEvent.click(added.getByRole("button", { name: "TEL · Telhado" }));
  fireEvent.change(added.getByLabelText("Quantidade por kit"), { target: { value: "3" } });
  const old = within(screen.getByRole("group", { name: "Peça 1" }));
  expect(old.getByText("Parâmetros de corte")).toBeTruthy();
  fireEvent.click(old.getByRole("checkbox", { name: "corte" }));
  expect(old.queryByLabelText("Nova etapa")).toBeNull();
  const direct = within(screen.getByRole("group", { name: "Item direto 1" }));
  expect(direct.getByLabelText<HTMLInputElement>("Item direto").value).toBe("MDF · Madeira");
  expect(direct.getByLabelText<HTMLInputElement>("Quantidade por kit").value).toBe("2");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      { partId: "casa", quantity: 2, steps: [] },
      { partId: "telhado", quantity: 3, steps: [] },
    ],
    materials: [savedMaterial],
  });
});

test("o rascunho salvo mostra os materiais e os minutos do kit calculados e o custo do kit", async () => {
  const line = (name: string, quantity: string, unitCode: string | null, unitCost: string, amount: string) => ({
    materialId: name,
    code: name,
    name,
    unitCode,
    quantity,
    unitCost,
    amount,
  });
  const cost = {
    version: null,
    inputs: [line("Chalé A Branca", "1", null, "1.34", "1.34"), line("Caixa", "1", "CX", "2.00", "2.00")],
    // O corte do Chalé sobe para as etapas do kit: a peça é cortada na OS do kit (correção 1 da Fase 4A).
    stages: [{ name: "Corte Laser", minutes: "0.1", rate: "60.00", amount: "0.10" }],
    materials: "3.34",
    labor: "0.10",
    total: "3.44",
    missing: [],
  };
  await openProduct(true, [], {
    "products/kit/drafts/draft/preview": {
      materials: [
        { materialId: "cx", code: "CX", name: "Caixa", unitCode: "CX", perKit: "1" },
        { materialId: "pbp", code: "PBP", name: "Placa branca pintada", unitCode: "PL", perKit: "0.071119" },
      ],
      stageMinutes: { "Corte Laser": "0.30303030303", Montagem: "2" },
      pending: [],
    },
    "costs/items/kit?method=average&draft=draft": { cost },
  });
  expect(screen.queryByRole("region", { name: "Materiais do kit (calculado)" })).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const materials = within(await screen.findByRole("region", { name: "Materiais do kit (calculado)" }));
  expect(materials.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "MaterialPor kit",
    "CX · Caixa1 CX",
    "PBP · Placa branca pintada0,071119 PL",
  ]);
  const minutes = within(screen.getByRole("region", { name: "Minutos por etapa (calculado)" }));
  expect(minutes.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "EtapaMinutos por kit",
    "Corte Laser0,3 min",
    "Montagem2 min",
  ]);
  const kit = within(screen.getByRole("region", { name: "Custo do kit" }));
  expect(kit.getByRole("heading", { name: "Custo do kit" })).toBeTruthy();
  expect(kit.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "ItemPor kitCusto unitárioValor",
    "Chalé A Branca1R$ 1,34R$ 1,34",
    "Caixa1 CXR$ 2,00R$ 2,00",
    "Corte Laser0,1 minR$ 60,00/hR$ 0,10",
  ]);
  const sums = ["Materiais", "Mão de obra", "Total por kit"].map(
    (name) => kit.getByText(name).nextSibling?.textContent,
  );
  expect(sums).toEqual(["R$ 3,34", "R$ 0,10", "R$ 3,44"]);
});

/**
 * Revisão final do PR #44: logo depois da conversão as peças ainda não têm ficha publicada e o servidor recusa o custo do
 * kit. O calculado cita as peças fora da conta e o custo do kit fica fora da tela até elas serem publicadas.
 */
test("com peça sem ficha publicada, o custo do kit fica fora da tela até publicar a ficha", async () => {
  await openProduct(true, [], {
    "products/kit/drafts/draft/preview": { materials: [], stageMinutes: {}, pending: ["Casinha", "Telhado"] },
  });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const materials = within(await screen.findByRole("region", { name: "Materiais do kit (calculado)" }));
  expect(materials.getByText("Fora da conta até publicar a ficha da peça: Casinha e Telhado.")).toBeTruthy();
  expect(screen.queryByRole("region", { name: "Custo do kit" })).toBeNull();
});

test("a linha antiga reordena o roteiro arrastando e pelo teclado e deriva o tempo do corte", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  const toggle = (step: string) => fireEvent.click(screen.getByRole("checkbox", { name: step }));
  toggle("pintura");
  toggle("montagem");
  toggle("montagem");
  const paint = button("pintura"),
    cut = button("corte");
  fireEvent.dragStart(paint, { dataTransfer: { setData: vi.fn() } });
  fireEvent.dragOver(cut);
  fireEvent.drop(cut);
  fireEvent.dragEnd(paint);
  expect(document.querySelector(".route-preview")?.textContent).toBe("pinturacorte");
  fireEvent.keyDown(paint, { key: "ArrowRight" });
  fireEvent.keyDown(cut, { key: "ArrowLeft" });
  expect(document.querySelector(".route-preview")?.textContent).toBe("cortepintura");
  for (const label of ["Espessura (mm)", "Peças por placa", "Minutos por corte"]) change(label, "2");
  expect(screen.getByLabelText<HTMLInputElement>("Minutos por kit em corte").readOnly).toBe(true);
  change("Minutos por kit em pintura", "3");
  change("Espessura (mm)", "");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      {
        partId: "casa",
        quantity: 2,
        steps: ["corte", "pintura"],
        piecesPerPlate: 2,
        minutesPerCut: 2,
        stageMinutes: { pintura: 3 },
      },
    ],
    materials: [savedMaterial],
  });
});
