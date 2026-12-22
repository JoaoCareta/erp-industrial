import React from "react";
import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { DataTable } from "@erp/shared/ui/DataTable";
import { LiveMemory, LiveValue } from "@erp/shared/ui/LiveValue";
import { Loading } from "@erp/shared/ui/Loading";
import { arrive, depart, travel } from "@erp/shared/ui/motion";
import { arrivals } from "../packages/shared/src/ui/useRowMotion";

/** O jsdom não anima nem mede: a animação pedida e a caixa de cada elemento são as daqui. */
const animate = vi.fn();
let finish: () => void;
const box = (left: number, top: number, width = 100, height = 20) => new DOMRect(left, top, width, height);
const motion = (on: boolean) => vi.stubGlobal("matchMedia", () => ({ matches: on }));
const frames = (call = 0) => animate.mock.calls[call][0] as Keyframe[];

beforeEach(() => {
  animate.mockReset().mockImplementation(() => ({ finished: new Promise<void>((done) => (finish = done)) }));
  Element.prototype.animate = animate;
  Range.prototype.getBoundingClientRect = function () {
    const { left = "0", top = "0" } = (this.startContainer as HTMLElement).dataset;
    return box(Number(left), Number(top));
  };
  motion(true);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  Reflect.deleteProperty(Element.prototype, "animate");
  Reflect.deleteProperty(Range.prototype, "getBoundingClientRect");
});

const at = (left: number, top: number) => {
  const element = document.createElement("b");
  Object.assign(element.dataset, { left, top });
  return element;
};

test("o valor que muda guarda o anterior só para o desenho; o primeiro não anima", () => {
  const view = render(<LiveValue>3</LiveValue>);
  expect(screen.getByText("3").dataset.before).toBeUndefined();
  view.rerender(<LiveValue>4</LiveValue>);
  expect(screen.getByText("4").dataset.before).toBe("3");
  expect(view.container.textContent).toBe("4");
});

test("a tela que se desmonta e volta mostra o que mudou enquanto esteve fechada", () => {
  const seen = new Map<string, string>();
  const board = (value: string) => (
    <LiveMemory.Provider value={seen}>
      <LiveValue id="card">{value}</LiveValue>
    </LiveMemory.Provider>
  );
  render(board("300 peças")).unmount();
  render(board("240 peças"));
  expect(screen.getByText("240 peças").dataset.before).toBe("300 peças");
});

test("a espera da tabela anuncia o texto e esconde o contorno do leitor de tela", () => {
  const { container } = render(<Loading>Carregando ordens…</Loading>);
  expect(screen.getByRole("status").textContent).toBe("Carregando ordens…");
  expect(container.querySelector(".loading-rows")?.getAttribute("aria-hidden")).toBe("true");
});

test("só o registro que entrou numa tabela que continua a mesma conta como linha nova", () => {
  const before = new Set(["a", "b", "c"]);
  expect(arrivals(before, ["n", "a", "b", "c"])).toEqual(["n"]);
  // A última linha da página dá lugar à nova.
  expect(arrivals(before, ["n", "a", "b"])).toEqual(["n"]);
  expect(arrivals(before, ["x", "y", "z"])).toEqual([]);
  expect(arrivals(before, ["n", "a"])).toEqual([]);
  expect(arrivals(before, ["1", "2", "3", "4", "a", "b", "c"])).toEqual([]);
  expect(arrivals(before, ["a", "b"])).toEqual([]);
});

const table = (rows: { id: string; voided?: boolean }[]) => (
  <DataTable columns={["Código"]} rows={rows.map((row) => ({ ...row, cells: [row.id] }))} />
);
const placed = () =>
  vi.spyOn(HTMLElement.prototype, "offsetTop", "get").mockImplementation(function (this: HTMLElement) {
    return (this as HTMLTableRowElement).rowIndex * 40;
  });

test("a linha nova acende e as outras deslizam para abrir espaço", () => {
  placed();
  const view = render(table([{ id: "a" }, { id: "b" }]));
  expect(animate).not.toHaveBeenCalled();
  view.rerender(table([{ id: "n" }, { id: "a" }, { id: "b" }]));
  expect(animate).toHaveBeenCalledTimes(3);
  expect(frames()[0]).toHaveProperty("backgroundColor");
  expect(frames(1)[0]).toEqual({ transform: "translateY(-40px)" });
});

test("com movimento reduzido a linha nova só acende, e a estornada também", () => {
  motion(false);
  placed();
  const view = render(table([{ id: "a" }]));
  view.rerender(table([{ id: "n" }, { id: "a" }]));
  expect(animate).toHaveBeenCalledTimes(1);
  view.rerender(table([{ id: "n", voided: true }, { id: "a" }]));
  expect(animate).toHaveBeenCalledTimes(2);
  view.rerender(table([{ id: "n", voided: true }, { id: "a" }]));
  expect(animate).toHaveBeenCalledTimes(2);
});

test("o número sai de onde foi clicado e chega ao lugar dele na tela seguinte, uma vez só", () => {
  depart("os-1", at(10, 200));
  arrive("os-2", at(0, 0));
  arrive("os-1", null);
  expect(animate).not.toHaveBeenCalled();
  arrive("os-1", at(50, 40));
  expect(frames()[0].transform).toBe("translate(-40px, 160px) scale(1)");
  arrive("os-1", at(50, 40));
  expect(animate).toHaveBeenCalledTimes(1);
});

test("a tela que demora a abrir e o movimento reduzido mostram o número no lugar, sem viagem", () => {
  const now = vi.spyOn(performance, "now").mockReturnValue(0);
  depart("os-1", at(10, 200));
  now.mockReturnValue(5000);
  arrive("os-1", at(50, 40));
  motion(false);
  depart("os-1", at(10, 200));
  arrive("os-1", at(50, 40));
  expect(animate).not.toHaveBeenCalled();
});

test("o cartão viaja por uma cópia fora da leitura, que some ao chegar", async () => {
  const card = document.body.appendChild(document.createElement("button"));
  card.textContent = "OS-0001";
  const place = vi.spyOn(card, "getBoundingClientRect").mockReturnValue(box(400, 100));
  travel(card, box(100, 160));
  const copy = document.querySelector(".travelling");
  expect(copy?.getAttribute("aria-hidden")).toBe("true");
  expect(frames(1)[0]).toEqual({ transform: "translate(-300px, 60px)" });
  await act(async () => finish());
  expect(document.querySelector(".travelling")).toBeNull();
  // Fora da vista (a etapa que o celular não mostra) ou com movimento reduzido, não há viagem.
  place.mockReturnValue(box(0, 0, 0, 0));
  travel(card, box(100, 160));
  motion(false);
  travel(card, box(100, 160));
  expect(document.querySelector(".travelling")).toBeNull();
  card.remove();
});

test("a janela cresce a partir do botão que a abriu e abre parada com movimento reduzido", () => {
  const open = vi.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.showModal = open;
  const dialog = (
    <ConfirmDialog title="Excluir?" confirm="Excluir" cancel="Cancelar" onConfirm={vi.fn()} close={vi.fn()}>
      Some de vez.
    </ConfirmDialog>
  );
  const button = document.body.appendChild(document.createElement("button"));
  vi.spyOn(button, "getBoundingClientRect").mockReturnValue(box(200, 300));
  button.focus();
  render(dialog).unmount();
  expect(frames()[0].transformOrigin).toBe("250px 310px");
  button.remove();
  render(dialog).unmount();
  expect(frames(1)[0].transformOrigin).toBe("0px 0px");
  motion(false);
  render(dialog);
  expect(open).toHaveBeenCalledTimes(3);
  expect(animate).toHaveBeenCalledTimes(2);
});
