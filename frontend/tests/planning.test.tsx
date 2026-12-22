import React from "react";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { PlanningPage } from "../packages/planning/src";
import { ApiError } from "../packages/shared/src/api/http";
import { checkNotNull } from "./support/checkNotNull";
import { fortnightView } from "./support/fortnight";
import { renderWithPlant } from "./support/renderWithPlant";

const material = { id: "mdf", name: "Placa" };

async function field(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
}

function submit(label: string) {
  fireEvent.submit(checkNotNull(screen.getByRole("button", { name: label }).closest("form"), "formulário"));
}

function planning(read: (path: string) => unknown) {
  return vi.fn(async (path: string) => {
    if (path === "planning/products") return [{ productId: "toy", name: "Kit", version: 1 }];
    if (path === "stock/materials") return [material];
    if (path === "planning/fortnight") return fortnightView();
    return read(path);
  });
}

test("a reposição recusada mostra o motivo do servidor junto do formulário, e o Planejamento fica de pé", async () => {
  const api = planning(() => {
    throw new ApiError(400, "Confira o período, a base e o limite da reposição");
  });
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  await field("Material", "mdf");
  await field("De", "2026-12-06");
  await field("Até", "2026-12-01");
  submit("Simular reposição");
  expect((await screen.findByRole("alert")).textContent).toBe("Confira o período, a base e o limite da reposição");
  expect(screen.getByLabelText<HTMLInputElement>("De").value).toBe("2026-12-06");
  expect(screen.getByRole("heading", { name: "Tendência e sugestão da quinzena" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
});

/** Terceiro dia, Q2-02: o período que o servidor recusa marca as duas datas, e a marca sai quando uma data muda. */
test("o período recusado marca as duas datas; mudar uma data tira a recusa e a marca, e a nova simulação segue", async () => {
  const api = planning((path) => {
    if (path.includes("from=2026-12-06")) throw new ApiError(400, "A data final vem antes da inicial.");
    return { consumed: "1", physical: "5", available: "4", unit: "C-L", reorder: false };
  });
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  const date = (label: string) => screen.getByLabelText<HTMLInputElement>(label, { exact: true });
  await field("Material", "mdf");
  await field("De", "2026-12-06");
  await field("Até", "2026-12-01");
  submit("Simular reposição");
  expect((await screen.findByRole("alert")).textContent).toBe("A data final vem antes da inicial.");
  // O motivo sai sob as datas, no bloco delas, e as duas apontam para ele.
  const reason = screen.getByRole("alert");
  expect(reason.parentElement?.contains(date("De"))).toBe(true);
  expect(reason.parentElement?.contains(screen.getByLabelText("Material"))).toBe(false);
  for (const label of ["De", "Até"]) {
    expect(date(label).getAttribute("aria-invalid")).toBe("true");
    expect(date(label).getAttribute("aria-describedby")).toBe(reason.id);
  }
  await field("De", "2026-11-30");
  expect(screen.queryByRole("alert")).toBeNull();
  expect(date("De").getAttribute("aria-invalid")).toBeNull();
  expect(date("Até").getAttribute("aria-invalid")).toBeNull();
  submit("Simular reposição");
  expect(await screen.findByText(/Consumo no período: 1 C-L/)).toBeTruthy();
  expect(date("De").getAttribute("aria-invalid")).toBeNull();
});

test("a falha de rede da reposição continua com Tentar novamente e não marca as datas", async () => {
  const api = planning(() => {
    throw new Error("Sem rede");
  });
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  await field("Material", "mdf");
  submit("Simular reposição");
  expect(await screen.findByRole("button", { name: "Tentar novamente" })).toBeTruthy();
  await field("Até", "2026-12-02");
  expect(screen.getByRole("button", { name: "Tentar novamente" })).toBeTruthy();
  expect(screen.getByLabelText("De", { exact: true }).getAttribute("aria-invalid")).toBeNull();
});

test("a ficha aberta por um link que não existe mostra o motivo do servidor, e o Planejamento fica de pé", async () => {
  const api = planning((path) => {
    if (path.includes("capacity")) throw new ApiError(404, "Ficha publicada ausente");
    return [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 99 }} />, { api, actions: ["stock.read"] });
  expect((await screen.findByRole("alert")).textContent).toBe("Ficha publicada ausente");
  expect(screen.getByLabelText("Ficha publicada")).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Reposição de matéria-prima" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
});

test("a ficha pedida pelo Painel vem antes da quinzena, com o foco no título, e nada rola quando a quinzena chega", async () => {
  let arrive: (view: unknown) => void = () => {};
  const fortnight = new Promise((resolve) => {
    arrive = resolve;
  });
  const read = planning((path) => (path.endsWith("/orders") ? [] : { kits: 5, parts: [] }));
  const api = vi.fn((path: string) => (path === "planning/fortnight" ? fortnight : read(path)));
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api, actions: ["stock.read"] });
  const title = screen.getByRole("heading", { name: "Montagem por ficha" });
  await screen.findByText(/Capacidade de montagem: 5/);
  expect(document.activeElement).toBe(title);
  expect(scroll.mock.contexts).toEqual([title]);
  await act(async () => arrive(fortnightView()));
  const region = await screen.findByRole("region", { name: "Tendência e sugestão da quinzena" });
  expect(title.compareDocumentPosition(region) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(document.activeElement).toBe(title);
  expect(scroll).toHaveBeenCalledTimes(1);
  scroll.mockRestore();
});

test("o resultado da reposição mostra as quantidades com vírgula e a unidade do material", async () => {
  const api = planning(() => ({ consumed: "0.39", physical: "1.61", available: "1.57", unit: "C-L", reorder: true }));
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  await field("Material", "mdf");
  submit("Simular reposição");
  // A2-32: sem limite digitado, a tela diz que o limite é o consumo do período.
  expect(
    await screen.findByText(
      "Consumo no período: 0,39 C-L · Físico: 1,61 C-L · Disponível: 1,57 C-L · Limite: consumo do período",
    ),
  ).toBeTruthy();
  await field("Limite na unidade do material", "4,55");
  submit("Simular reposição");
  expect(await screen.findByText("Repor: faltam 2,94 C-L.")).toBeTruthy();
});

test("Kits para simular vai até o teto de 1.000.000 kits e diz o limite em kits", async () => {
  const api = planning((path) => {
    if (path.endsWith("/capacity"))
      return {
        kits: 5,
        parts: [{ partId: "c", name: "Casinha", perKit: 2, ready: 10, reserved: 0, free: 10, kits: 5 }],
      };
    if (path.endsWith("/orders")) return [{ orderId: "os", orderNumber: 13, remaining: 10, separations: [] }];
    return [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api });
  await field("OS da montagem", "os");
  const kits = screen.getByLabelText<HTMLInputElement>("Unidades para simular");
  expect(kits.max).toBe("1000000");
  // A2-32: o zero também diz a faixa, não só o balão do navegador.
  await field("Unidades para simular", "0");
  expect(screen.getByRole("alert").textContent).toBe("Informe de 1 a 1.000.000 unidades.");
  // Terceiro dia, Q2-05: com a frase na tela, o campo vem marcado e a bolha do navegador não abre por cima.
  expect(kits.getAttribute("aria-invalid")).toBe("true");
  expect(fireEvent(kits, new Event("invalid", { cancelable: true }))).toBe(false);
  // Terceiro dia, R2-01: o fracionado também diz a faixa, em vez da bolha do navegador.
  await field("Unidades para simular", "2.5");
  expect(screen.getByRole("alert").textContent).toBe("Informe de 1 a 1.000.000 unidades.");
  expect(kits.getAttribute("aria-invalid")).toBe("true");
  await field("Unidades para simular", "1000001");
  expect(kits.validity.rangeOverflow).toBe(true);
  expect(kits.getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByRole("alert").textContent).toBe("Informe de 1 a 1.000.000 unidades.");
  await field("Unidades para simular", "1000000");
  expect(kits.validity.valid).toBe(true);
  expect(kits.getAttribute("aria-invalid")).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
});

test("o componente com saldo negativo traz o aviso no detalhe da montagem", async () => {
  const api = planning((path) => {
    if (path.endsWith("/capacity"))
      return {
        kits: 0,
        parts: [
          { partId: "p", name: "Parede", perKit: 4, ready: -1, reserved: 0, free: -1, kits: 0 },
          { partId: "t", name: "Telhado", perKit: 2, ready: 4, reserved: 0, free: 4, kits: 2 },
        ],
      };
    return [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api });
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Saldo negativo em Parede. Confira as conferências, as separações e as perdas.",
  );
});

/** ADR 0020: a versão que a Engenharia excluiu fica no seletor, marcada, enquanto uma OS liberada a usa. */
test("a versão excluída ainda em OS liberada aparece marcada no seletor", async () => {
  const api = vi.fn(async (path: string) => {
    if (path !== "planning/products") return [];
    const product = { productId: "toy", code: "KIT", name: "Kit" };
    return [
      { ...product, version: 2, removed: true },
      { ...product, version: 1, removed: false },
    ];
  });
  renderWithPlant(<PlanningPage />, { api });
  expect(await screen.findByRole("option", { name: "Kit · V2 (excluída)" })).toBeTruthy();
  expect(screen.getByRole("option", { name: "Kit · V1" })).toBeTruthy();
});

/** Kit de produtos (ADR 0028): os componentes são produtos acabados, contados em unidades. */
test("a capacidade do kit de produtos conta os produtos em unidades", async () => {
  const api = planning((path) => {
    if (path.endsWith("/capacity"))
      return {
        kits: 2,
        bundle: true,
        parts: [{ partId: "s", name: "Shuriken", perKit: 2, ready: 7, reserved: 0, free: 5, kits: 2 }],
      };
    if (path.endsWith("/orders")) return [{ orderId: "os", orderNumber: 13, remaining: 10, separations: [], held: {} }];
    return [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api });
  await field("OS da montagem", "os");
  expect(screen.getByText("Físico 7 · 2 por unidade")).toBeTruthy();
  await field("Unidades para simular", "4");
  submit("Simular separação");
  expect(await screen.findByText("Faltam 3 unidades de Shuriken.")).toBeTruthy();
});

test("na separação confirmada do kit de produtos, só a nova junta os produtos", async () => {
  const separation = (id: string) => ({ id, quantity: 2, consumed: 0, cancelled: false, lost: 0 });
  let confirmed = false;
  const api = planning((path) => {
    if (path.includes("/separations/")) confirmed = true;
    if (path.endsWith("/capacity"))
      return {
        kits: 2,
        bundle: true,
        parts: [{ partId: "s", name: "Shuriken", perKit: 2, ready: 7, reserved: 0, free: 5, kits: 2 }],
      };
    const separations = [separation("velha"), ...(confirmed ? [separation("nova")] : [])];
    return path.endsWith("/orders") ? [{ orderId: "os", orderNumber: 13, remaining: 8, separations, held: {} }] : [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api, actions: ["planning.write"] });
  await field("OS da montagem", "os");
  await screen.findByRole("button", { name: "Cancelar separação" });
  const joining = () => [...document.querySelectorAll<HTMLElement>(".kit-mark")].map((mark) => mark.dataset.joining);
  expect(joining()).toEqual([undefined]);
  await field("Unidades para simular", "2");
  submit("Simular separação");
  submit("Confirmar separação");
  await waitFor(() => expect(joining()).toEqual([undefined, "true"]));
});

test("cancelar a separação do kit de produtos diz que os produtos voltam ao disponível", async () => {
  const separation = { id: "sep", quantity: 2, consumed: 0, cancelled: false, lost: 0 };
  const api = planning((path) => {
    if (path.endsWith("/capacity"))
      return {
        kits: 2,
        bundle: true,
        parts: [{ partId: "s", name: "Shuriken", perKit: 2, ready: 7, reserved: 0, free: 5, kits: 2 }],
      };
    if (path.endsWith("/orders"))
      return [{ orderId: "os", orderNumber: 13, remaining: 8, separations: [separation], held: {} }];
    return [];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api, actions: ["planning.write"] });
  await field("OS da montagem", "os");
  const cancel = await screen.findByRole("button", { name: "Cancelar separação" });
  fireEvent.submit(checkNotNull(cancel.closest("form"), "formulário"));
  expect(screen.getByRole("button", { name: "Liberar saldo", hidden: true }).className).toBe("danger");
  expect(
    await screen.findByText("Os produtos de 2 unidades ainda não conferidas voltam ao disponível de acabados."),
  ).toBeTruthy();
});

/** Auditoria de UI, item 8: todas as recusas de uma vez, cada uma sob o seu campo, com o foco no primeiro. */
test("a reposição incompleta diz o que falta sob cada campo e não consulta", async () => {
  const api = planning(() => ({ consumed: "1", physical: "5", available: "4", unit: "PL", reorder: false }));
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  await screen.findByRole("option", { name: "Placa" });
  await field("De", "");
  submit("Simular reposição");
  const choice = screen.getByLabelText("Material");
  const refusal = screen.getByText("Escolha o material.");
  expect(choice.getAttribute("aria-describedby")).toBe(refusal.id);
  expect(document.activeElement).toBe(choice);
  expect(screen.getByText("Informe a data inicial.")).toBeTruthy();
  expect(api.mock.calls.some(([path]) => path.startsWith("planning/replenishment"))).toBe(false);
  await field("Material", "mdf");
  expect(screen.queryByText("Escolha o material.")).toBeNull();
  await field("De", "2026-12-01");
  submit("Simular reposição");
  expect(await screen.findByText("Saldo suficiente: não precisa repor.")).toBeTruthy();
});

test("cada lista que falha diz qual parte não veio; as fichas em leitura não parecem uma lista vazia", async () => {
  let release: (value: unknown) => void = () => {};
  const api = vi.fn((path: string) => {
    if (path === "planning/products") return new Promise((resolve) => (release = resolve));
    if (path === "planning/fortnight") return Promise.resolve(fortnightView());
    return Promise.reject(new Error("Sem rede"));
  });
  renderWithPlant(<PlanningPage />, { api, actions: ["stock.read"] });
  expect(await screen.findByText("Não foi possível carregar a lista de materiais.")).toBeTruthy();
  const first = () => screen.getByLabelText<HTMLSelectElement>("Ficha publicada").options[0].textContent;
  expect(first()).toBe("Consultando as fichas…");
  await act(async () => release([]));
  expect(first()).toBe("Nenhuma ficha publicada");
});

test("a simulação de separação sem número diz a faixa sob o campo", async () => {
  const api = planning((path) => {
    if (path.endsWith("/capacity"))
      return { kits: 2, parts: [{ partId: "s", name: "Roda", perKit: 2, ready: 4, reserved: 0, free: 4, kits: 2 }] };
    return [{ orderId: "os", orderNumber: 13, remaining: 8, separations: [], held: {} }];
  });
  renderWithPlant(<PlanningPage sheet={{ productId: "toy", version: 1 }} />, { api, actions: ["planning.write"] });
  await field("OS da montagem", "os");
  const units = screen.getByLabelText<HTMLInputElement>("Unidades para simular");
  expect(units.getAttribute("aria-invalid")).toBeNull();
  fireEvent.invalid(units);
  expect(screen.getByRole("alert").className).toBe("field-error");
  expect(units.getAttribute("aria-describedby")).toBe(screen.getByRole("alert").id);
  await field("Unidades para simular", "1");
  expect(screen.queryByRole("alert")).toBeNull();
});
