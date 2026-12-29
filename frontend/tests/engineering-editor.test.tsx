import React from "react";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import { pickSheet } from "./support/pickSheet";
import { renderWithPlant } from "./support/renderWithPlant";
import { checkNotNull } from "./support/checkNotNull";

const product = { id: "kit", value: { code: "KIT", name: "Kit", active: true } };
const material = { id: "mdf", value: { code: "MDF", name: "Madeira", active: true, unitId: "pl" } };
const unit = { id: "pl", value: { code: "PL", name: "Placa", active: true } };
const savedMaterial = { materialId: "mdf", quantity: 2, unitId: "pl" };
const house = { id: "casa", kind: "part", value: { code: "CASA", name: "Casinha", active: true } };
const roof = { id: "telhado", kind: "part", value: { code: "TEL", name: "Telhado", active: true } };
/** Os campos que o setor Pintura cadastrou (Permissões › Setores): o cartão da etapa dele os mostra. */
const paintFields = [
  { kind: "time", name: "Secagem" },
  { kind: "material", name: "Tinta azul" },
  { kind: "info", name: "Cor" },
  { kind: "number", name: "Demãos" },
];
/** Linhas do formato antigo, com o roteiro e o corte na linha da peça. */
const routed = [
  { partId: "casa", quantity: 2, steps: ["corte"], piecesPerPlate: 4, minutesPerCut: 3 },
  { partId: "telhado", quantity: 1, steps: ["corte"] },
];
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true, selector: "input, select" }), { target: { value } });

/** Abre o Kit em edição; [pieces] são as peças da V1 publicada, e [reads] completa as leituras do servidor. */
async function openProduct(published = true, pieces: object[] = [], more: Record<string, unknown> = {}) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/product": [product],
    "catalog/material": [material],
    "catalog/unit": [unit],
    "catalog/part": [house, roof],
    "route-steps": [
      { id: "pintura", name: "Pintura", parameters: paintFields },
      { id: "estampa", name: "Estampa", parameters: [] },
    ],
    "products/kit/versions": published ? [1] : [],
    "products/kit/versions/1": {
      version: 1,
      product,
      sheet: { pieces, materials: [savedMaterial] },
      parts: [house, roof].slice(0, pieces.length),
      materials: [{ material, unit }],
    },
    "products/kit/drafts/draft/preview": { materials: [], stageMinutes: {}, pending: [] },
    "products/kit/versions/1/preview": { materials: [], stageMinutes: {}, pending: [] },
    ...more,
  };
  renderWithPlant(<EngineeringPage />, {
    actions: ["engineering.edit", "engineering.publish", "costs.read"],
    api: async <T,>(path: string, method?: string, data?: unknown) => {
      if (method && method !== "GET") {
        // O teste faz o servidor recusar devolvendo o erro na escrita.
        const refused: unknown = write(path, method, JSON.parse(toJson(data)));
        if (refused instanceof Error) throw refused;
        // A publicação devolve o número da versão publicada.
        return (path.endsWith("/publication") ? 2 : { id: "draft", revision: 1 }) as T;
      }
      // A leitura que o teste quer falhar vem como Error.
      const read = reads[path];
      if (read instanceof Error) throw read;
      return (read ?? []) as T;
    },
  });
  await pickSheet("Produto", "KIT · Kit");
  if (published) fireEvent.click(button("Editar composição"));
  return write;
}

test("adiciona o item ao fim da composição mista e permite trocar seu tipo no lugar", async () => {
  const write = await openProduct();
  fireEvent.click(button("Adicionar item"));
  const types = () => screen.getAllByLabelText<HTMLSelectElement>("Tipo de item");
  expect(types().map((select) => select.value)).toEqual(["material", "part"]);
  expect(document.activeElement).toBe(types()[1]);
  change("Peça do produto", "busca de peça");
  fireEvent.click(button("Adicionar item"));
  fireEvent.change(types()[1], { target: { value: "material" } });
  expect(types().map((select) => select.value)).toEqual(["material", "material", "part"]);
  expect(screen.queryByDisplayValue("busca de peça")).toBeNull();
  fireEvent.change(types()[1], { target: { value: "part" } });
  // A linha sem item escolhido sai direto, sem perguntar.
  fireEvent.click(within(screen.getByRole("group", { name: "Peça 1" })).getByRole("button", { name: "Remover peça" }));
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
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [],
    materials: [savedMaterial],
    productSteps: [],
  });
});

test("classifica um material já cadastrado como produto intermediário", async () => {
  const family = { id: "chapas", value: { code: "CH", name: "Chapas", active: true } };
  const write = await openProduct(true, [], { "catalog/category": [family] });
  fireEvent.click(button("Novo produto"));
  change("Tipo", "material");
  fireEvent.click(button("MDF · Madeira"));
  change("Tipo", "intermediateProduct");
  change("Família do material", "chapas");
  await act(async () => {
    fireEvent.click(button("Salvar alterações"));
  });
  expect(write).toHaveBeenCalledWith(
    "catalog/material/mdf",
    "PUT",
    expect.objectContaining({ name: "Madeira", isIntermediateProduct: true }),
  );
});

test("cancelar Novo fecha o cadastro e mantém as alterações da composição", async () => {
  const write = await openProduct();
  change("Quantidade por unidade", "8");
  fireEvent.click(button("Novo produto"));
  change("Código", "ACIDENTAL");
  fireEvent.click(button("Cancelar cadastro"));
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
  expect(screen.getByDisplayValue("8")).toBeTruthy();
  fireEvent.click(button("Novo produto"));
  expect(screen.getByLabelText<HTMLInputElement>("Código").value).toBe("");
  expect(write).not.toHaveBeenCalled();
});

test("cancelar a composição volta à publicação e preserva somente o rascunho salvo", async () => {
  const write = await openProduct();
  change("Quantidade por unidade", "8");
  fireEvent.click(button("Cancelar edição"));
  expect(screen.getByRole("row", { name: "Madeira 2 PL" })).toBeTruthy();
  expect(write).not.toHaveBeenCalled();
  fireEvent.click(button("Editar composição"));
  expect(screen.getByDisplayValue("2")).toBeTruthy();
  change("Quantidade por unidade", "3");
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
  expect(screen.getByRole("row", { name: "Madeira 2 PL" })).toBeTruthy();
  fireEvent.click(button("Retomar rascunho"));
  expect(screen.getByDisplayValue("3")).toBeTruthy();
  expect(screen.queryByLabelText("Peça do produto")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledTimes(1);
});

test("cancelar a primeira composição permite recomeçar no mesmo produto", async () => {
  const write = await openProduct(false);
  change("Quantidade por unidade", "8");
  fireEvent.click(button("Cancelar edição"));
  expect(screen.queryByLabelText("Peça do produto")).toBeNull();
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: "Produto" }).value).toBe("KIT · Kit");
  fireEvent.click(button("Criar composição"));
  expect(screen.getByLabelText<HTMLInputElement>("Quantidade por unidade").value).toBe("1");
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
});

const routes = () => screen.getAllByRole("list", { name: "Prévia do roteiro" });
const stepNames = (route = 0) => [...routes()[route].querySelectorAll("legend")].map((legend) => legend.textContent);
const card = (name: string) => within(screen.getByRole("group", { name }));
const piece = () => card("Peça 1");
/** A linha antiga, como ela volta no rascunho salvo. */
const oldLine = { partId: "casa", quantity: 2 };
/** O bloco do laser da linha antiga: 3 min a cada 2 placas de 4 peças são 3 min a cada 4 kits de 2 peças. */
const cutTime = { kind: "time", name: "Tempo de corte", minutes: 3, every: 4 };
const corte = { name: "corte", sectorId: null, parameters: [cutTime] };

test("o roteiro da linha antiga oferece os setores-etapa e as digitadas; Excluir etapa tira a digitada da tela", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  const choices = () =>
    [...piece().getAllByRole("checkbox")].map((box) => checkNotNull(box.closest("label"), "rótulo").textContent);
  // Só os setores-etapa, com o nome do setor: as etapas padrão em minúsculas saíram da escolha.
  expect(choices()).toEqual(["Pintura", "Estampa"]);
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
  expect(stepNames()).toEqual(["Corte", "Estampa", "Serigrafia manual"]);
  expect(card("Estampa").getByLabelText<HTMLSelectElement>("Setor").value).toBe("estampa");
  expect(card("Serigrafia manual").getByLabelText<HTMLSelectElement>("Setor").value).toBe("");
  fireEvent.click(card("Serigrafia manual").getByRole("button", { name: "Excluir etapa" }));
  expect(stepNames()).toEqual(["Corte", "Estampa"]);
  expect(screen.queryByText("Serigrafia manual")).toBeNull();
  fireEvent.click(piece().getByRole("checkbox", { name: "Pintura" }));
  expect(stepNames()).toEqual(["Corte", "Pintura", "Estampa"]);
  fireEvent.click(piece().getByRole("checkbox", { name: "Estampa" }));
  expect(stepNames()).toEqual(["Corte", "Pintura"]);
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
  fireEvent.change(added.getByLabelText("Peça do produto"), { target: { value: "tel" } });
  fireEvent.click(added.getByRole("button", { name: "TEL · Telhado" }));
  // A escolha não remonta a busca: o foco fica no campo, com o texto do item.
  expect(document.activeElement).toBe(added.getByDisplayValue("TEL · Telhado"));
  fireEvent.change(added.getByLabelText("Quantidade por unidade"), { target: { value: "3" } });
  const old = within(screen.getByRole("group", { name: "Peça 1" }));
  expect(old.getByLabelText("Nova etapa")).toBeTruthy();
  fireEvent.click(card("Corte").getByRole("button", { name: "Excluir etapa" }));
  // A etapa antiga leva o tempo de corte: a janela pergunta antes.
  fireEvent.click(button("Manter etapa"));
  expect(old.getByLabelText("Nova etapa")).toBeTruthy();
  fireEvent.click(card("Corte").getByRole("button", { name: "Excluir etapa" }));
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: /^Excluir/ }));
  expect(old.queryByLabelText("Nova etapa")).toBeNull();
  const direct = within(screen.getByRole("group", { name: "Item direto 1" }));
  expect(direct.getByLabelText<HTMLInputElement>("Item direto").value).toBe("MDF · Madeira");
  expect(direct.getByLabelText<HTMLInputElement>("Quantidade por unidade").value).toBe("2");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      { partId: "casa", quantity: 2, steps: [] },
      { partId: "telhado", quantity: 3, steps: [] },
    ],
    materials: [savedMaterial],
    productSteps: [],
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
    products: "0.00",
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
  expect(screen.queryByRole("region", { name: "Materiais do produto (calculado)" })).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const materials = within(await screen.findByRole("region", { name: "Materiais do produto (calculado)" }));
  expect(materials.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "MaterialPor unidade",
    "CX · Caixa1 CX",
    "PBP · Placa branca pintada0,071119 PL",
  ]);
  const minutes = within(screen.getByRole("region", { name: "Minutos por etapa (calculado)" }));
  expect(minutes.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "EtapaMinutos por unidade",
    "Corte Laser0,3 min",
    "Montagem2 min",
  ]);
  const kit = within(screen.getByRole("region", { name: "Custo do produto" }));
  expect(kit.getByRole("heading", { name: "Custo do produto" })).toBeTruthy();
  expect(kit.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "ItemPor unidadeCusto unitárioValor",
    "Chalé A Branca1R$\u00a01,34R$\u00a01,34",
    "Caixa1 CXR$\u00a02,00R$\u00a02,00",
    "Corte Laser0,1 minR$\u00a060,00/hR$\u00a00,10",
  ]);
  const sums = ["Materiais", "Mão de obra", "Total por unidade"].map(
    (name) => kit.getByText(name).nextSibling?.textContent,
  );
  expect(sums).toEqual(["R$\u00a03,34", "R$\u00a00,10", "R$\u00a03,44"]);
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
  const materials = within(await screen.findByRole("region", { name: "Materiais do produto (calculado)" }));
  expect(materials.getByText("Fora da conta até publicar a ficha da peça: Casinha e Telhado.")).toBeTruthy();
  expect(screen.queryByRole("region", { name: "Custo do produto" })).toBeNull();
});

test("os cartões do roteiro, empilhados, sobem e descem pelas setas ↑ e ↓, e a dica diz quais setas", async () => {
  await openProduct(true, routed.slice(0, 1));
  fireEvent.click(piece().getByRole("checkbox", { name: "Pintura" }));
  const paint = button("Pintura");
  expect(paint.title).toBe("Arraste ou use as setas ↑ e ↓ do teclado para mudar a ordem");
  fireEvent.keyDown(paint, { key: "ArrowUp" });
  expect(stepNames()).toEqual(["Pintura", "Corte"]);
  fireEvent.keyDown(paint, { key: "ArrowDown" });
  expect(stepNames()).toEqual(["Corte", "Pintura"]);
  fireEvent.keyDown(paint, { key: "ArrowDown" });
  fireEvent.keyDown(paint, { key: "Enter" });
  expect(stepNames()).toEqual(["Corte", "Pintura"]);
});

test("a linha antiga reordena o roteiro arrastando e pelo teclado e grava o corte como tempo da etapa", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  const toggle = (step: string) => fireEvent.click(piece().getByRole("checkbox", { name: step }));
  toggle("Pintura");
  toggle("Estampa");
  toggle("Estampa");
  const paint = button("Pintura"),
    cut = button("Corte");
  fireEvent.dragStart(paint, { dataTransfer: { setData: vi.fn() } });
  fireEvent.dragOver(cut);
  fireEvent.drop(cut);
  fireEvent.dragEnd(paint);
  expect(stepNames()).toEqual(["Pintura", "Corte"]);
  fireEvent.keyDown(paint, { key: "ArrowRight" });
  fireEvent.keyDown(cut, { key: "ArrowLeft" });
  expect(stepNames()).toEqual(["Corte", "Pintura"]);
  expect(card("Corte").getByText("Tempo de corte · Tempo · 3 min a cada 4 unidades")).toBeTruthy();
  expect(
    piece().getByText(
      "Ao mudar a quantidade por unidade, o tempo “a cada” se refaz; os outros tempos são por unidade: confira-os.",
    ),
  ).toBeTruthy();
  fireEvent.change(card("Pintura").getByLabelText("Secagem (min)"), { target: { value: "3" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const secagem = { kind: "time", name: "Secagem", minutes: 3 };
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      {
        ...oldLine,
        steps: [corte, { name: "Pintura", sectorId: "pintura", parameters: [secagem] }],
      },
    ],
    materials: [savedMaterial],
    productSteps: [],
  });
});

test("mudar a quantidade por kit da linha antiga refaz o ciclo com as mesmas peças, sem acumular o que se digita", async () => {
  await openProduct(true, routed.slice(0, 1));
  const cycleAt = (quantity: string) => {
    fireEvent.change(piece().getByLabelText("Quantidade por unidade"), { target: { value: quantity } });
    return card("Corte").getByText(/^Tempo de corte · Tempo/).textContent;
  };
  expect(cycleAt("")).toBe("Tempo de corte · Tempo · 3 min a cada 4 unidades");
  expect(cycleAt("4")).toBe("Tempo de corte · Tempo · 3 min a cada 2 unidades");
  // 8 peças por ciclo não dividem por 3: os minutos é que se multiplicam.
  expect(cycleAt("3")).toBe("Tempo de corte · Tempo · 9 min a cada 8 unidades");
  expect(cycleAt("2")).toBe("Tempo de corte · Tempo · 3 min a cada 4 unidades");
  // Mexer no roteiro vale dali em diante: o ciclo de 3 por kit, já digitado, é o ponto de partida.
  cycleAt("4");
  fireEvent.click(piece().getByRole("checkbox", { name: "Pintura" }));
  expect(cycleAt("1")).toBe("Tempo de corte · Tempo · 3 min a cada 8 unidades");
});

/**
 * Dia na fábrica, R2-01: publicar com etapa sem setor marca o "Setor" dela, põe o foco nele e diz o pedido no próprio cartão,
 * e não no topo da página; nada é enviado. Escolhido o setor, a marca sai e a ficha publica.
 */
test("a etapa sem setor pede setor e a ficha só publica com setor", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  expect(card("Corte").getByRole("option", { name: "Escolha o setor" })).toBeTruthy();
  const sector = () => card("Corte").getByLabelText("Setor");
  expect(sector().getAttribute("aria-invalid")).toBe("false");
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  // Terceiro dia, T2-01: o pedido termina com ponto final, como toda recusa.
  expect(card("Corte").getByRole("alert").textContent).toBe("Escolha o setor da etapa Corte.");
  expect(screen.getAllByText("Escolha o setor da etapa Corte.")).toHaveLength(1);
  expect(sector().getAttribute("aria-invalid")).toBe("true");
  expect(document.activeElement).toBe(sector());
  expect(write).not.toHaveBeenCalled();
  fireEvent.change(card("Corte").getByLabelText("Setor"), { target: { value: "estampa" } });
  expect(card("Corte").queryByRole("alert")).toBeNull();
  expect(
    card("Corte").getByText("O setor Estampa não tem parâmetros. Cadastre em Permissões › Equipes e setores."),
  ).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [{ ...oldLine, steps: [{ ...corte, sectorId: "estampa" }] }],
    materials: [savedMaterial],
    productSteps: [],
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts/draft/publication", "POST", { revision: 1 });
});

/** Dia na fábrica, R2-01: a recusa do servidor ao publicar fica ao lado dos botões, com o visual de erro, e não no topo. */
test("a recusa ao publicar a ficha aparece ao lado dos botões", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  fireEvent.change(card("Corte").getByLabelText("Setor"), { target: { value: "estampa" } });
  const message = "Publique a ficha da peça Telhado antes de publicar o produto";
  write.mockImplementation((path: string) => (path.endsWith("/publication") ? new Error(message) : undefined));
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  const refusal = screen.getByText(message);
  expect(screen.getAllByText(message)).toHaveLength(1);
  expect(refusal.closest("form")).toBe(button("Publicar ficha").closest("form"));
  expect(refusal.closest("p")?.className).toBe("field-refusal");
});

test("o cartão mostra os campos do setor da etapa e envia só os preenchidos no rascunho", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
  fireEvent.click(piece().getByRole("checkbox", { name: "Pintura" }));
  const paint = () => card("Pintura");
  expect(paint().getByText("Parâmetros de Pintura")).toBeTruthy();
  expect(paint().queryByRole("button", { name: "Incluir parâmetro" })).toBeNull();
  fireEvent.change(paint().getByLabelText("Secagem (min)"), { target: { value: "2.5" } });
  const chooseInk = () => {
    fireEvent.change(paint().getByLabelText("Tinta azul"), { target: { value: "MDF" } });
    fireEvent.click(paint().getByRole("button", { name: "MDF · Madeira" }));
  };
  chooseInk();
  expect(paint().getByText("PL")).toBeTruthy();
  // Apagar o material escolhido, sem quantidade, tira o campo da etapa; o campo é opcional.
  fireEvent.change(paint().getByLabelText("Tinta azul"), { target: { value: " " } });
  expect(paint().queryByText("PL")).toBeNull();
  chooseInk();
  fireEvent.change(paint().getByLabelText("Quantidade de Tinta azul por unidade"), { target: { value: "0.5" } });
  expect(paint().getByText("PL")).toBeTruthy();
  fireEvent.change(paint().getByLabelText("Cor"), { target: { value: "Verde" } });
  fireEvent.change(paint().getByLabelText("Cor"), { target: { value: "" } });
  fireEvent.blur(paint().getByLabelText("Cor"));
  expect((paint().getByLabelText("Cor") as HTMLInputElement).value).toBe("");
  fireEvent.change(paint().getByLabelText("Cor"), { target: { value: "  Azul  claro " } });
  fireEvent.blur(paint().getByLabelText("Cor"));
  fireEvent.change(paint().getByLabelText("Demãos"), { target: { value: "2" } });
  fireEvent.change(paint().getByLabelText("Demãos"), { target: { value: "" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      {
        ...oldLine,
        steps: [
          corte,
          {
            name: "Pintura",
            sectorId: "pintura",
            parameters: [
              { kind: "time", name: "Secagem", minutes: 2.5 },
              { kind: "material", name: "Tinta azul", materialId: "mdf", unitId: "pl", quantity: 0.5 },
              { kind: "info", name: "Cor", text: "Azul claro" },
            ],
          },
        ],
      },
    ],
    materials: [savedMaterial],
    productSteps: [],
  });
});

test("o corte antigo entra nos campos que o setor tem e o parâmetro que ele não tem fica em Fora do setor", async () => {
  const old = [
    { kind: "info", name: "Velho", text: "5,00" },
    { kind: "number", name: "Furos", value: 3 },
    { kind: "time", name: "Espera", minutes: 1.5 },
    { kind: "time", name: "Forno", minutes: 30, every: 200 },
    { kind: "material", name: "Cola", materialId: "mdf", unitId: "pl", quantity: 0.0037 },
    { kind: "material", name: "Fita", materialId: "sumiu", quantity: 1 },
  ];
  const sectors = [
    { id: "pintura", name: "Pintura", parameters: paintFields },
    { id: "laser", name: "Laser", parameters: [{ kind: "time", name: "Tempo de corte" }] },
  ];
  const write = await openProduct(
    true,
    [{ ...routed[0], steps: ["corte", { name: "Chapa", sectorId: "laser", parameters: old }] }],
    { "route-steps": sectors },
  );
  expect(card("Corte").getByText("Escolha o setor para ver os parâmetros da etapa.")).toBeTruthy();
  const plate = () => card("Chapa");
  expect(plate().getByText("Parâmetros de Laser")).toBeTruthy();
  for (const text of [
    "Velho · Informativo · 5,00",
    "Furos · Número · 3",
    "Espera · Tempo · 1,5 min por unidade",
    "Forno · Tempo · 30 min a cada 200 unidades",
    "Cola · Material · Madeira · 0,0037 PL por unidade",
    "Fita · Material · material · 1 por unidade",
  ])
    expect(plate().getByText(text)).toBeTruthy();
  expect(plate().getByText(/O setor Laser não tem estes parâmetros/)).toBeTruthy();
  for (const { name } of old) {
    fireEvent.click(plate().getByRole("button", { name: "Remover " + name }));
    fireEvent.click(within(screen.getByRole("dialog", { name: "Remover " + name + "?" })).getByText("Remover"));
  }
  expect(plate().queryByText("Fora do setor")).toBeNull();
  const sector = (value: string) => fireEvent.change(card("Corte").getByLabelText("Setor"), { target: { value } });
  sector("laser");
  expect(card("Corte").getByLabelText<HTMLInputElement>("Tempo de corte (min)").value).toBe("3");
  expect(card("Corte").getByLabelText<HTMLInputElement>("Tempo de corte a cada (unidades)").value).toBe("4");
  expect(card("Corte").queryByText("Fora do setor")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts", "POST", {
    pieces: [
      {
        ...oldLine,
        steps: [
          { ...corte, sectorId: "laser" },
          { name: "Chapa", sectorId: "laser", parameters: [] },
        ],
      },
    ],
    materials: [savedMaterial],
    productSteps: [],
  });
});

test("o roteiro do produto aceita Limpeza e Embalagem depois das peças", async () => {
  const write = await openProduct(true, routed.slice(0, 1));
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
  await openProduct(true, [{ partId: "casa", quantity: 1, steps: [{ name: "Solda", sectorId: "antigo" }] }]);
  const sector = card("Solda").getByLabelText<HTMLSelectElement>("Setor");
  expect(sector.value).toBe("antigo");
  expect(card("Solda").getByRole("option", { name: "antigo (fora da lista)" })).toBeTruthy();
  fireEvent.change(sector, { target: { value: "pintura" } });
  expect(card("Solda").queryByRole("option", { name: "antigo (fora da lista)" })).toBeNull();
});

test("a quantidade por kit da peça é inteira: esvazia, não põe zero à esquerda e nunca troca o que se digitou", async () => {
  const write = await openProduct(true, [{ partId: "casa", quantity: 2, steps: [] }]);
  const quantity = () => piece().getByLabelText<HTMLInputElement>("Quantidade por unidade");
  const type = (value: string) => fireEvent.change(quantity(), { target: { value } });
  type("");
  expect(quantity().value).toBe("");
  type("3");
  expect(quantity().value).toBe("3");
  for (const typed of ["12.345", "1.5", "2,5", "0"]) {
    type(typed);
    expect(quantity().value).toBe(typed);
    expect(quantity().getAttribute("aria-invalid")).toBe("true");
    expect(piece().getByRole("alert").textContent).toBe("Informe um número inteiro de 1 a 100.000.");
  }
  // O que passa do navegador para na tela: nada vai ao servidor com um número diferente do digitado.
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).not.toHaveBeenCalled();
  type("12");
  expect(quantity().getAttribute("aria-invalid")).toBe("false");
  expect(piece().queryByRole("alert")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith(
    "products/kit/drafts",
    "POST",
    expect.objectContaining({ pieces: [{ partId: "casa", quantity: 12, steps: [] }] }),
  );
});

test("a quantidade por kit da peça tem o teto do servidor: acima de 100.000 fica marcada, com o teto no aviso, e nada sai", async () => {
  const write = await openProduct(true, [{ partId: "casa", quantity: 2, steps: [] }]);
  const quantity = () => piece().getByLabelText<HTMLInputElement>("Quantidade por unidade");
  for (const typed of ["99999999999999999999", "2147483648", "100001"]) {
    fireEvent.change(quantity(), { target: { value: typed } });
    expect(quantity().value).toBe(typed);
    expect(quantity().getAttribute("aria-invalid")).toBe("true");
    expect(piece().getByRole("alert").textContent).toBe("Informe um número inteiro de 1 a 100.000.");
    await act(async () => {
      fireEvent.click(button("Salvar rascunho"));
    });
    expect(write).not.toHaveBeenCalled();
  }
  fireEvent.change(quantity(), { target: { value: "100000" } });
  expect(quantity().getAttribute("aria-invalid")).toBe("false");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith(
    "products/kit/drafts",
    "POST",
    expect.objectContaining({ pieces: [{ partId: "casa", quantity: 100000, steps: [] }] }),
  );
});

test("salvar o rascunho e publicar a ficha confirmam na tela, e a confirmação some ao voltar a editar", async () => {
  await openProduct();
  change("Quantidade por unidade", "3");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(screen.getByText("Rascunho salvo.")).toBeTruthy();
  // O botão clicado fica desabilitado no envio: o foco vai para a confirmação, e não para o início da página.
  expect(document.activeElement?.textContent).toBe("Rascunho salvo.");
  change("Quantidade por unidade", "4");
  expect(screen.queryByText("Rascunho salvo.")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(screen.getByText("Ficha publicada: V2.")).toBeTruthy();
  expect(document.activeElement?.textContent).toBe("Ficha publicada: V2.");
  fireEvent.click(button("Editar composição"));
  expect(screen.queryByText("Ficha publicada: V2.")).toBeNull();
});

test("a versão publicada mostra os materiais do kit que vêm das fichas das peças e o custo do kit", async () => {
  const cost = {
    version: 1,
    inputs: [],
    stages: [],
    products: "0.00",
    materials: "3.00",
    labor: "0.00",
    total: "3.00",
    missing: [],
  };
  const plate = { materialId: "pbp", code: "PBP", name: "Placa branca pintada", unitCode: "PL", perKit: "0.75" };
  await openProduct(true, [], {
    "products/kit/versions/1/preview": { materials: [plate], stageMinutes: { "Corte Laser": "0.3" }, pending: [] },
    "costs/items/kit?method=average": { cost },
  });
  fireEvent.click(button("Cancelar edição"));
  const materials = within(await screen.findByRole("region", { name: "Materiais do produto (calculado)" }));
  expect(materials.getAllByRole("row").map((row) => row.textContent)).toEqual([
    "MaterialPor unidade",
    "PBP · Placa branca pintada0,75 PL",
  ]);
  const kit = within(await screen.findByRole("region", { name: "Custo do produto" }));
  expect(kit.getByText("Total por unidade").nextSibling?.textContent).toBe("R$ 3,00");
});

test("o calculado do produto que não chega avisa que não foi possível calcular", async () => {
  await openProduct(true, [], { "products/kit/versions/1/preview": new Error("sem resposta") });
  fireEvent.click(button("Cancelar edição"));
  expect(await screen.findByText("Não foi possível calcular o produto.")).toBeTruthy();
});

/** Auditoria de UI, itens 6 e 75: remover a linha preenchida pergunta antes e diz o efeito. */
test("a linha preenchida só sai da composição depois de confirmar", async () => {
  await openProduct();
  const direct = () => screen.queryByRole("group", { name: "Item direto 1" });
  fireEvent.click(button("Remover item direto"));
  const dialog = screen.getByRole("dialog", { name: "Remover item direto?" });
  expect(dialog.textContent).toContain(
    "Item direto 1 sai desta ficha em edição, com a quantidade e as etapas informadas nela. A versão publicada não muda.",
  );
  fireEvent.click(button("Manter item direto"));
  expect(direct()).toBeTruthy();
  fireEvent.click(button("Remover item direto"));
  fireEvent.click(within(screen.getByRole("dialog")).getByText("Remover"));
  expect(direct()).toBeNull();
});

test("cadastrar a peça que falta fecha o painel na composição, que continua como estava", async () => {
  const write = await openProduct();
  change("Quantidade por unidade", "8");
  fireEvent.click(button("Adicionar item"));
  write.mockReturnValue(undefined);
  fireEvent.click(button("Cadastrar peça"));
  expect(screen.queryByRole("tab", { name: "Produto" })).toBeNull();
  change("Código", "PORTA");
  change("Descrição", "Porta");
  await act(async () => {
    fireEvent.click(button("Salvar cadastro"));
  });
  expect(write).toHaveBeenCalledExactlyOnceWith("catalog/part", "POST", expect.objectContaining({ code: "PORTA" }));
  expect(screen.getByText("Cadastro salvo: PORTA · Porta")).toBeTruthy();
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
  expect(screen.getByDisplayValue("8")).toBeTruthy();
  expect(screen.getByLabelText("Peça do produto")).toBeTruthy();
});

test.each([
  ["12.50", /Custo total por unidade: R\$\s12,50/],
  [null, /Custo total por unidade: Indeterminado/],
])("o alto da ficha publicada traz o nome, a versão e o custo total (%s)", async (total, text) => {
  const cost = { version: 1, inputs: [], stages: [], products: "0.00", materials: "0.00", labor: "0.00", missing: [] };
  await openProduct(true, [], { "costs/items/kit?method=average": { cost: { ...cost, total } } });
  fireEvent.click(button("Cancelar edição"));
  const heading = screen.getByRole("heading", { name: "Kit · V1" });
  await waitFor(() => expect(heading.parentElement?.textContent).toMatch(text));
  expect(within(checkNotNull(heading.closest("header"), "alto da ficha")).getByRole("button").textContent).toBe(
    "Editar composição",
  );
});

test("as fichas são abas: trocar de aba abre a escolha do outro tipo, e as setas andam entre elas", async () => {
  await openProduct();
  const tab = (name: string) => screen.getByRole("tab", { name });
  expect(tab("Produto").getAttribute("aria-selected")).toBe("true");
  tab("Produto").focus();
  fireEvent.keyDown(tab("Produto"), { key: "ArrowRight" });
  expect(document.activeElement).toBe(tab("Kit"));
  expect(screen.getByRole("tabpanel", { name: "Kit" })).toBeTruthy();
  fireEvent.click(tab("Peça"));
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: "Peça" }).value).toBe("");
  expect(screen.queryByRole("combobox", { name: "Produto" })).toBeNull();
  fireEvent.click(tab("Produto"));
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: "Produto" }).value).toBe("");
});

test("a escolha da ficha busca por código ou nome, e apagar o texto não fecha a ficha em edição", async () => {
  await openProduct();
  const search = () => screen.getByRole<HTMLInputElement>("combobox", { name: "Produto" });
  for (const text of ["KIT", "kit", "it · K"]) {
    fireEvent.change(search(), { target: { value: text } });
    expect(button("KIT · Kit")).toBeTruthy();
  }
  fireEvent.change(search(), { target: { value: "carrinho" } });
  expect(screen.getByText("Nenhum item encontrado")).toBeTruthy();
  fireEvent.change(search(), { target: { value: "" } });
  expect(button("Salvar rascunho")).toBeTruthy();
  // O foco dentro da busca não desfaz o que se digita; fora dela, volta o item da ficha aberta.
  fireEvent.blur(search(), { relatedTarget: button("KIT · Kit") });
  expect(search().value).toBe("");
  fireEvent.blur(search());
  expect(search().value).toBe("KIT · Kit");
});

test("quem só consulta escolhe a ficha e não vê o botão de cadastrar outro", async () => {
  renderWithPlant(<EngineeringPage />, { api: async <T,>() => [] as T });
  expect(await screen.findByRole("combobox", { name: "Produto" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Novo produto" })).toBeNull();
});
